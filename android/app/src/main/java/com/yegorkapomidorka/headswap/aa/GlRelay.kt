package com.yegorkapomidorka.headswap.aa

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Surface -> OpenGL -> Surface: декодер AA рисует в SurfaceTexture, GL-нить копирует кадр на Surface входа
 * энкодера (копия на GPU, без ByteBuffer) и сама перерисовывает последний кадр, если новых нет idleRedrawMs.
 * Нужна потому, что встроенный KEY_REPEAT_PREVIOUS_FRAME_AFTER в Android повторяет кадр всего ~10 раз
 * (kRepeatLastFrameCount) и умолкает: на статичном экране AA через секунду ГУ остался бы без кадров.
 */
class GlRelay(
    private val outSurface: Surface,
    private val width: Int,
    private val height: Int,
    private val idleRedrawMs: Long = 100,
    private val log: (String) -> Unit = {},
    /** Размер исходного кадра AA (по умолчанию как выход) и вырезаемый из него прямоугольник. */
    private val srcWidth: Int = width,
    private val srcHeight: Int = height,
    private val crop: VideoCrop = VideoCrop.NONE,
    /** Целевая частота выхода: гейт не отдаёт кадр в энкодер чаще (0 = без ограничения). */
    targetFps: Int = 0,
    limitHighFps: Boolean = false,
) {
    private val gate = FrameGate(targetFps, limitHighFps)
    // HOG CarLink 02 R11 (V5): GL-нить видео с приоритетом DISPLAY, как нити кодеков транскодера
    private val thread = HandlerThread("aa-gl-relay", android.os.Process.THREAD_PRIORITY_DISPLAY)
    private lateinit var handler: Handler
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var texId = 0
    private var program = 0
    private var st: SurfaceTexture? = null
    private var aPos = 0
    private var aTex = 0
    private var uMatrix = 0
    private val tm = FloatArray(16)
    private val quad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        // x, y, u, v; кроп = центральный прямоугольник вместо всей текстуры (uSTMatrix применяется шейдером поверх)
        put(floatArrayOf(
            -1f, -1f, crop.u0, crop.v0, 1f, -1f, crop.u1, crop.v0,
            -1f, 1f, crop.u0, crop.v1, 1f, 1f, crop.u1, crop.v1,
        ))
        position(0)
    }
    @Volatile private var haveFrame = false

    // HOG: экран пополам (SplitLayout): AA полосой, мусхаф крупно. Поля - только GL-нить, кроме [split]
    @Volatile private var split: SplitOverlay? = null
    private var texProgram = 0
    private var tPos = 0
    private var tTex = 0
    private var tSampler = 0
    private var overlayTex = 0
    private var overlayW = 0
    private var overlayH = 0
    private var overlayVersion = Long.MIN_VALUE
    private var overlayPollNs = 0L
    /** Страница рисуется на своей нити (Canvas с текстом - десятки мс), GL-нить только грузит готовую. */
    private val overlayWorker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "aa-split-render") }
    /** Рендер страницы идёт: следующий не просим, Bitmap не трогаем до загрузки. Только GL-нить. */
    private var overlayBusy = false
    private val stripQuad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val texQuad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        // Bitmap: строка 0 сверху и у GL это t=0; низ экрана (y=-1) берёт t=1
        put(floatArrayOf(-1f, -1f, 0f, 1f, 1f, -1f, 1f, 1f, -1f, 1f, 0f, 0f, 1f, 1f, 1f, 0f))
        position(0)
    }

    // переход заглушка -> AA (зум-растворение), только GL-нить
    private var introProgram = 0
    private var iPos = 0
    private var iTex = 0
    private var iMatrix = 0
    private var iT = 0
    private var iBanner = 0
    private var iVideo = 0
    private var bannerTex = 0
    private var introArmed = false
    /** Время первого кадра перехода (0 = ещё не нарисован). */
    private var introStartNs = 0L

    /** Последний кадр в текстуре гейт пропустил и он ещё не показан: tick отдаст его, как только гейт откроется. Только GL-нить. */
    private var skipped = false
    private var lastFreshNs = 0L
    @Volatile private var released = false
    private var lastDrawNs = 0L
    @Volatile private var initError: Throwable? = null

    /**
     * HOG (ADR 0074): сторож чёрного кадра рабочего стола; зовётся на GL-нити при смене состояния (true - кадр
     * целиком чёрный [BlackFrameWatch.BLACK_MS], false - снова виден). null - не проверяем (путь AA).
     */
    @Volatile var blackWatch: ((Boolean) -> Unit)? = null
    private val blackState = BlackFrameWatch()
    private var blackCheckNs = 0L
    private var blackRow: ByteBuffer? = null

    /** Сюда декодер выводит кадры. */
    lateinit var inputSurface: Surface
        private set

    val fresh = AtomicLong()
    val redraws = AtomicLong()

    /** Сколько свежих кадров AA гейт не пустил в энкодер сразу (показаны позже перерисовкой или заменены следующим). */
    val gated = AtomicLong()

    val targetFps: Int get() = gate.targetFps

    /** Целевая частота на лету, без пересоздания кодека. Любая нить. */
    fun setTargetFps(fps: Int) {
        gate.targetFps = fps
    }

    fun start() {
        thread.start()
        handler = Handler(thread.looper)
        val latch = CountDownLatch(1)
        handler.post {
            try {
                init()
            } catch (t: Throwable) {
                initError = t
            }
            latch.countDown()
        }
        // при отказе освобождаем EGL и нить: окно EGL держит Surface энкодера, и запасной путь (декодер прямо в энкодер) к нему не подключится
        if (!latch.await(5, TimeUnit.SECONDS)) {
            stop()
            throw IllegalStateException("GL-нить не поднялась")
        }
        initError?.let {
            stop()
            throw IllegalStateException("инициализация GL: ${it.message}", it)
        }
        handler.postDelayed(tick, 20)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (released) return
            if (haveFrame && introArmed) {
                // переход: рисуем каждый период гейта, иначе на статичном AA анимация шла бы по 10 кадров в секунду
                if (drawGated()) redraws.incrementAndGet()
            } else if (haveFrame) {
                val now = SystemClock.elapsedRealtimeNanos()
                // перерисовка: статика (нет новых кадров idleRedrawMs) или последний кадр, который задержал гейт и за период новых не пришло
                // (пока поток идёт, задержанный кадр заменяется свежим и tick его не трогает: частота выхода остаётся ровной)
                val idle = now - lastDrawNs >= idleRedrawMs * 1_000_000
                val lateSkipped = skipped && now - lastFreshNs >= gate.periodNs()
                if ((idle || lateSkipped) && drawGated()) redraws.incrementAndGet()
            }
            handler.postDelayed(this, 20)
        }
    }

    /**
     * Переход с кадра заглушки в AA: первый кадр после вызова = заглушка целиком, дальше за INTRO_MS она
     * увеличивается и тает, а AA под ней «отъезжает» с лёгкого зума на место. Bitmap после загрузки в GL освобождается.
     */
    fun startIntro(banner: Bitmap) {
        if (released) return
        handler.post {
            try {
                if (!released) uploadIntro(banner)
            } catch (t: Throwable) {
                introArmed = false
                log("GlRelay.startIntro: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                banner.recycle()
            }
        }
    }

    private fun uploadIntro(banner: Bitmap) {
        if (introProgram == 0) {
            introProgram = buildProgram(INTRO_VERTEX, INTRO_FRAGMENT)
            iPos = GLES20.glGetAttribLocation(introProgram, "aPosition")
            iTex = GLES20.glGetAttribLocation(introProgram, "aTextureCoord")
            iMatrix = GLES20.glGetUniformLocation(introProgram, "uSTMatrix")
            iT = GLES20.glGetUniformLocation(introProgram, "uT")
            iBanner = GLES20.glGetUniformLocation(introProgram, "sBanner")
            iVideo = GLES20.glGetUniformLocation(introProgram, "sTexture")
            val t = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            bannerTex = t[0]
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bannerTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, banner, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        introArmed = true
        introStartNs = 0
        log("GlRelay: переход заглушка -> AA взведён (${banner.width}x${banner.height})")
    }

    /**
     * HOG: включить ([overlay] не null) или выключить экран пополам. Любая нить; применится со следующего кадра,
     * без пересоздания кодека. Переход заглушка -> AA, если он идёт, сначала доигрывается.
     */
    fun setSplit(overlay: SplitOverlay?) {
        if (released) return
        handler.post {
            try {
                if (overlay != null) prepareSplit(overlay.layout)
                split = overlay
                overlayVersion = Long.MIN_VALUE
                overlayPollNs = 0L
                if (haveFrame && drawGated()) redraws.incrementAndGet()
                log("GlRelay: экран пополам ${if (overlay != null) "включён (${overlay.layout})" else "выключен"}")
            } catch (t: Throwable) {
                split = null
                log("GlRelay.setSplit: ${t.javaClass.simpleName}: ${t.message}")
            }
        }
    }

    private fun prepareSplit(l: SplitLayout) {
        if (texProgram == 0) {
            texProgram = buildProgram(TEX_VERTEX, TEX_FRAGMENT)
            tPos = GLES20.glGetAttribLocation(texProgram, "aPosition")
            tTex = GLES20.glGetAttribLocation(texProgram, "aTextureCoord")
            tSampler = GLES20.glGetUniformLocation(texProgram, "sImage")
            val t = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            overlayTex = t[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTex)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }
        val u = l.aaWindowU(crop)
        stripQuad.clear()
        stripQuad.put(floatArrayOf(
            -1f, -1f, u[0], crop.v0, 1f, -1f, u[1], crop.v0,
            -1f, 1f, u[0], crop.v1, 1f, 1f, u[1], crop.v1,
        ))
        stripQuad.position(0)
        overlayW = 0
        overlayH = 0
    }

    /**
     * Картинка основной части: не чаще [OVERLAY_POLL_MS] просим рабочую нить перерисовать её (если изменилась), а
     * готовую грузим в текстуру уже на GL-нити. Пока рендер идёт, новый не просим: Bitmap мусхафа один.
     */
    private fun updateOverlay(s: SplitOverlay, now: Long) {
        if (overlayBusy) return
        if (overlayVersion != Long.MIN_VALUE && now - overlayPollNs < OVERLAY_POLL_MS * 1_000_000) return
        overlayPollNs = now
        overlayBusy = true
        val m = s.layout.main
        try {
            overlayWorker.execute {
                val b = try { s.frame(m.w, m.h) } catch (t: Throwable) {
                    log("GlRelay: мусхаф не нарисован: ${t.javaClass.simpleName}: ${t.message}")
                    null
                }
                val v = s.version()
                handler.post {
                    overlayBusy = false
                    if (released || split !== s || b == null) return@post
                    try {
                        if (uploadOverlay(b, v) && haveFrame && drawGated()) redraws.incrementAndGet()
                    } catch (t: Throwable) {
                        log("GlRelay.uploadOverlay: ${t.javaClass.simpleName}: ${t.message}")
                    }
                }
            }
        } catch (t: Throwable) {
            overlayBusy = false
        }
    }

    /** true - загружена новая картинка. Только GL-нить. */
    private fun uploadOverlay(b: Bitmap, v: Long): Boolean {
        if (v == overlayVersion && overlayW != 0) return false
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTex)
        if (b.width != overlayW || b.height != overlayH) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
            overlayW = b.width
            overlayH = b.height
        } else {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, b)
        }
        overlayVersion = v
        return true
    }

    private fun drawQuad(q: FloatBuffer, pos: Int, tex: Int) {
        q.position(0)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 16, q)
        GLES20.glEnableVertexAttribArray(pos)
        q.position(2)
        GLES20.glVertexAttribPointer(tex, 2, GLES20.GL_FLOAT, false, 16, q)
        GLES20.glEnableVertexAttribArray(tex)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    /** Кадр пополам: окно AA в полосу (как есть, без масштаба), страница - в основную часть. Обе части каждый раз целиком. */
    private fun drawSplit(s: SplitOverlay) {
        try {
            updateOverlay(s, SystemClock.elapsedRealtimeNanos())
        } catch (t: Throwable) {
            log("GlRelay.updateOverlay: ${t.javaClass.simpleName}: ${t.message}")
        }
        val l = s.layout
        val vs = l.viewport(l.strip)
        GLES20.glViewport(vs[0], vs[1], vs[2], vs[3])
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(uMatrix, 1, false, tm, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        drawQuad(stripQuad, aPos, aTex)
        val vm = l.viewport(l.main)
        GLES20.glViewport(vm[0], vm[1], vm[2], vm[3])
        if (overlayW == 0) {
            GLES20.glClearColor(0.08f, 0.09f, 0.11f, 1f)
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
            GLES20.glScissor(vm[0], vm[1], vm[2], vm[3])
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        } else {
            GLES20.glUseProgram(texProgram)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTex)
            GLES20.glUniform1i(tSampler, 0)
            drawQuad(texQuad, tPos, tTex)
        }
        lastDrawNs = SystemClock.elapsedRealtimeNanos()
        EGLExt.eglPresentationTimeANDROID(display, eglSurface, System.nanoTime())
        EGL14.eglSwapBuffers(display, eglSurface)
    }

    /** Новая AA-сессия: старый кадр больше не повторять до первого нового. */
    fun clear() {
        haveFrame = false
    }

    /** Кадр в энкодер только если гейт пускает; иначе он остаётся в текстуре (updateTexImage уже сделан) до следующей перерисовки. */
    private fun drawGated(fresh: Boolean = false): Boolean {
        if (!gate.shouldEmit(SystemClock.elapsedRealtimeNanos())) {
            skipped = true
            if (fresh) gated.incrementAndGet()      // повторные отказы tick-а одного кадра не считаем
            return false
        }
        skipped = false
        draw()
        return true
    }

    fun stop() {
        if (released) return
        released = true
        val latch = CountDownLatch(1)
        handler.post {
            try {
                handler.removeCallbacks(tick)
                st?.release()
                // init() мог упасть до inputSurface: без проверки исключение пропустило бы освобождение EGL ниже
                if (::inputSurface.isInitialized) inputSurface.release()
                if (display != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface)
                    if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                    EGL14.eglTerminate(display)
                }
            } catch (t: Throwable) {
                log("GlRelay.stop: ${t.message}")
            }
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
        overlayWorker.shutdownNow()
        thread.quitSafely()
    }

    private fun init() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        check(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "eglInitialize" }
        val cfgAttrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE,
        )
        val cfgs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        check(EGL14.eglChooseConfig(display, cfgAttrs, 0, cfgs, 0, 1, n, 0) && n[0] > 0) { "eglChooseConfig" }
        context = EGL14.eglCreateContext(display, cfgs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
        eglSurface = EGL14.eglCreateWindowSurface(display, cfgs[0], outSurface, intArrayOf(EGL14.EGL_NONE), 0)
        check(eglSurface != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface" }
        check(EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) { "eglMakeCurrent" }

        program = buildProgram(VERTEX, FRAGMENT)
        aPos = GLES20.glGetAttribLocation(program, "aPosition")
        aTex = GLES20.glGetAttribLocation(program, "aTextureCoord")
        uMatrix = GLES20.glGetUniformLocation(program, "uSTMatrix")
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        texId = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val s = SurfaceTexture(texId)
        s.setDefaultBufferSize(srcWidth, srcHeight)
        s.setOnFrameAvailableListener({ onFrame() }, handler)
        st = s
        inputSurface = Surface(s)
        android.opengl.Matrix.setIdentityM(tm, 0)
    }

    private fun onFrame() {
        if (released) return
        try {
            st?.updateTexImage()
            st?.getTransformMatrix(tm)
            haveFrame = true
            fresh.incrementAndGet()
            lastFreshNs = SystemClock.elapsedRealtimeNanos()
            drawGated(fresh = true)
        } catch (t: Throwable) {
            log("GlRelay.onFrame: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun draw() {
        val sp = split
        if (sp != null && !introArmed) {
            drawSplit(sp)
            return
        }
        GLES20.glViewport(0, 0, width, height)
        var pos = aPos
        var texAttr = aTex
        if (introArmed) {
            val now = SystemClock.elapsedRealtimeNanos()
            if (introStartNs == 0L) introStartNs = now
            val t = (now - introStartNs) / (INTRO_MS * 1_000_000f)
            if (t >= 1f) {
                introArmed = false
                log("GlRelay: переход заглушка -> AA завершён")
            } else {
                GLES20.glUseProgram(introProgram)
                GLES20.glUniform1f(iT, t)
                GLES20.glUniform1i(iVideo, 0)
                GLES20.glUniform1i(iBanner, 1)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bannerTex)
                GLES20.glUniformMatrix4fv(iMatrix, 1, false, tm, 0)
                pos = iPos
                texAttr = iTex
            }
        }
        if (!introArmed) {
            GLES20.glUseProgram(program)
            GLES20.glUniformMatrix4fv(uMatrix, 1, false, tm, 0)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        quad.position(0)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(pos)
        quad.position(2)
        GLES20.glVertexAttribPointer(texAttr, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(texAttr)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        lastDrawNs = SystemClock.elapsedRealtimeNanos()
        if (!introArmed) checkBlack(lastDrawNs)
        // timestamp кадра для энкодера: монотонное время, как у surface-источников
        EGLExt.eglPresentationTimeANDROID(display, eglSurface, System.nanoTime())
        EGL14.eglSwapBuffers(display, eglSurface)
    }

    /** Несколько строк только что нарисованного кадра, не чаще [BlackFrameWatch.CHECK_MS]. Только GL-нить. */
    private fun checkBlack(now: Long) {
        val cb = blackWatch ?: return
        if (now - blackCheckNs < BlackFrameWatch.CHECK_MS * 1_000_000) return
        blackCheckNs = now
        try {
            val row = blackRow ?: ByteBuffer.allocateDirect(width * 4).order(ByteOrder.nativeOrder()).also { blackRow = it }
            var black = true
            for (f in BlackFrameWatch.ROWS) {
                row.position(0)
                GLES20.glReadPixels(0, (height * f).toInt().coerceIn(0, height - 1), width, 1,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, row)
                if (!BlackFrameWatch.rowBlack(row, width)) { black = false; break }
            }
            blackState.sample(now / 1_000_000, black)?.let(cb)
        } catch (t: Throwable) {
            blackWatch = null
            log("GlRelay.checkBlack: ${t.javaClass.simpleName}: ${t.message}; сторож чёрного кадра выключен")
        }
    }

    private fun buildProgram(vs: String, fs: String): Int {
        fun compile(type: Int, src: String): Int {
            val sh = GLES20.glCreateShader(type)
            GLES20.glShaderSource(sh, src)
            GLES20.glCompileShader(sh)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "шейдер: ${GLES20.glGetShaderInfoLog(sh)}" }
            return sh
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, compile(GLES20.GL_VERTEX_SHADER, vs))
        GLES20.glAttachShader(p, compile(GLES20.GL_FRAGMENT_SHADER, fs))
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "линковка: ${GLES20.glGetProgramInfoLog(p)}" }
        return p
    }

    companion object {
        private const val EGL_RECORDABLE_ANDROID = 0x3142

        /** Длительность перехода заглушка -> AA. Дольше - на низком CBR-битрейте растворение рассыпается на блоки. */
        private const val INTRO_MS = 700L

        /** Как часто спрашивать мусхаф, не изменилась ли страница (подсветка аята, позиция). */
        private const val OVERLAY_POLL_MS = 250L

        private const val TEX_VERTEX = """
            attribute vec4 aPosition;
            attribute vec2 aTextureCoord;
            varying vec2 vTextureCoord;
            void main() {
                gl_Position = aPosition;
                vTextureCoord = aTextureCoord;
            }
        """
        private const val TEX_FRAGMENT = """
            precision mediump float;
            varying vec2 vTextureCoord;
            uniform sampler2D sImage;
            void main() {
                gl_FragColor = texture2D(sImage, vTextureCoord);
            }
        """

        // uT 0..1, e = ease-out cubic. AA: зум 1.08 -> 1 (кроп-координаты сжимаются к центру до uSTMatrix).
        // Заглушка: зум 1 -> 1.35 и прозрачность 1 -> 0 (чуть быстрее зума, чтобы к концу не висела дымкой).
        // uT общий для обоих шейдеров: точность обязана совпадать (GLSL ES), в вершинном по умолчанию highp, во
        // фрагментном mediump - Mali (Exynos 9611) на этом падает при линковке, Adreno прощает. Явный mediump в обоих.
        private const val INTRO_VERTEX = """
            uniform mat4 uSTMatrix;
            uniform mediump float uT;
            attribute vec4 aPosition;
            attribute vec4 aTextureCoord;
            varying vec2 vTextureCoord;
            varying vec2 vScreen;
            void main() {
                gl_Position = aPosition;
                float e = 1.0 - pow(1.0 - uT, 3.0);
                float z = mix(1.08, 1.0, e);
                vec2 c = vec2(0.5, 0.5);
                vec4 tc = vec4(c + (aTextureCoord.xy - c) / z, 0.0, 1.0);
                vTextureCoord = (uSTMatrix * tc).xy;
                vScreen = vec2(aPosition.x * 0.5 + 0.5, 0.5 - aPosition.y * 0.5);
            }
        """
        private const val INTRO_FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTextureCoord;
            varying vec2 vScreen;
            uniform samplerExternalOES sTexture;
            uniform sampler2D sBanner;
            uniform float uT;
            void main() {
                vec4 aa = texture2D(sTexture, vTextureCoord);
                float e = 1.0 - pow(1.0 - uT, 3.0);
                float s = mix(1.0, 1.35, e);
                vec4 b = texture2D(sBanner, (vScreen - 0.5) / s + 0.5);
                float a = 1.0 - smoothstep(0.0, 0.85, uT);
                gl_FragColor = vec4(mix(aa.rgb, b.rgb, a), 1.0);
            }
        """
        private const val VERTEX = """
            uniform mat4 uSTMatrix;
            attribute vec4 aPosition;
            attribute vec4 aTextureCoord;
            varying vec2 vTextureCoord;
            void main() {
                gl_Position = aPosition;
                vTextureCoord = (uSTMatrix * aTextureCoord).xy;
            }
        """
        private const val FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTextureCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTextureCoord);
            }
        """
    }
}

/**
 * HOG: что рисовать в основной части экрана пополам. [frame] - картинка размера основной части (зовётся на GL-нити,
 * может её перерисовать), [version] - растёт при каждой перерисовке: в текстуру грузим только новую.
 */
class SplitOverlay(
    val layout: SplitLayout,
    val frame: (w: Int, h: Int) -> Bitmap?,
    val version: () -> Long,
)
