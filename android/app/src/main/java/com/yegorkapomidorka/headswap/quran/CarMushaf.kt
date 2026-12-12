package com.yegorkapomidorka.headswap.quran

import com.yegorkapomidorka.headswap.prayer.NowPlaying
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.R
import com.yegorkapomidorka.headswap.prayer.HifzPrefs
import com.yegorkapomidorka.headswap.prayer.PrayerPlayer
import kotlin.math.abs

/**
 * HOG: мусхаф на экране машины (только на стоянке; решает AaBridgeCore по скорости от ГУ).
 *
 * Одна страница на весь экран крупно: экран машины широкий и низкий, вся страница из 15 строк в нём - мелкий
 * шрифт, поэтому видно [VISIBLE_LINES] строк, и окно само едет за звучащим аятом (строка аята - второй сверху).
 * Жест вверх/вниз двигает окно, вбок - листает страницу. Снизу кнопки: السابقة / تشغيل-إيقاف / السرعة / التالية / خروج.
 * Касание аята - слушать с его страницы. Кадр рисуется в Bitmap только при изменении, энкодер каждый раз берёт готовый.
 */
object CarMushaf {
    private val BG = Color.rgb(0x14, 0x17, 0x1C)
    private val BTN = Color.rgb(0x2A, 0x2F, 0x37)
    private val GOLD_DIM = Color.rgb(0x6B, 0x55, 0x2A)
    private val GOLD = Color.rgb(0xD9, 0xB1, 0x5C)
    private val INK = Color.rgb(0xF1, 0xE9, 0xD8)
    private val DIM = Color.rgb(0x8A, 0x85, 0x7B)

    /** Строк страницы в окне: на экране 1280x688 шрифт около 50 px вместо 24 px у всей страницы. */
    const val VISIBLE_LINES = 7
    /** 06 R4: сколько видна подпись «مخصّص للراكب». */
    private const val LABEL_MS = 5_000L
    /** Строк в полной странице мусхафа аль-Мадина. */
    private const val FULL_LINES = 15

    @Volatile private var app: Context? = null
    @Volatile private var data: MadaniData.Data? = null
    @Volatile private var painter: MushafPainter? = null
    /** Показать на экране машины (BridgeService -> AaBridgeCore.enterMushaf): null - показан, иначе причина отказа. */
    @Volatile var onEnter: (() -> String?)? = null
    /** Выход из мусхафа на экране (BridgeService -> AaBridgeCore.exitMushaf). */
    @Volatile var onExit: (() -> Unit)? = null

    /** Страница на экране. */
    @Volatile var page = 1
        private set
    /** Первая видимая строка окна (0 - верх страницы). */
    @Volatile private var top = 0
    @Volatile private var userTurnAt = 0L
    @Volatile private var userScrollAt = 0L
    @Volatile private var seenAyah = -2

    private var cache: Bitmap? = null
    private var cacheKey = ""
    private val bg = Paint().apply { color = BG }
    private val btn = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    fun init(ctx: Context) {
        app = ctx.applicationContext
        // HOG (06 R12, R13б): сообщения моста о мусхафе пополам - тостом на телефоне, по-арабски
        com.yegorkapomidorka.headswap.aa.MushafController.noticeSink = { code -> notice(code) }
        com.yegorkapomidorka.headswap.aa.MushafController.labelSink = { labelUntil = System.currentTimeMillis() + LABEL_MS }
        com.yegorkapomidorka.headswap.aa.MushafController.motionSink = { m -> onMotion(m) }
        if (data != null) return
        Thread({
            try {
                val c = ctx.applicationContext
                painter = MushafPainter(c.resources.getFont(R.font.uthmanic_hafs))
                data = MadaniData.load(c)
            } catch (e: Exception) {
                AppLog.e("مصحف в машине: данные не загружены", e)
            }
        }, "car-mushaf-data").start()
    }

    /** Открыть страницу [p] (0 - звучащая или текущая страница плана). */
    fun prepare(p: Int) {
        page = p.takeIf { it in 1..QuranPages.PAGES } ?: PrayerPlayer.hifzNowPage.takeIf { it > 0 }
            ?: app?.let { HifzPrefs(it).page } ?: 1
        top = 0
        userTurnAt = 0L
        userScrollAt = 0L
    }

    /** Открыть мусхаф на экране машины со страницы [page] (0 - звучащая / текущая плана). null - открыт, иначе причина. */
    fun open(page: Int = 0): String? {
        val enter = onEnter ?: return "carlife"
        prepare(page)
        return enter()
    }

    // ---------------- 06 R4 и R5: подпись «للراكب» и меньше касаний на ходу ----------------

    /** До какого времени видна подпись «مخصّص للراكب» (первый показ в сессии, 5 с, неподвижная). */
    @Volatile private var labelUntil = 0L
    /** На ходу (или скорость неизвестна): работают только تشغيل/إيقاف и خروج, страница идёт за чтецом. */
    @Volatile var restricted = false
        private set

    private fun onMotion(moving: Boolean) {
        restricted = moving
        if (moving) {                       // страница снова за чтецом: листание пассажира на стоянке забываем
            userTurnAt = 0L
            userScrollAt = 0L
        }
        AppLog.i("مصحف в машине: ${if (moving) "на ходу - только تشغيل/إيقاف и خروج" else "стоянка - все касания"}")
    }

    /** 06 R4: тревога «مخصّص للراكب» на телефоне уже была (один раз; своё хранилище, не QuranPrefs). */
    fun driveWarnSeen(ctx: Context): Boolean =
        ctx.getSharedPreferences("car_mushaf", Context.MODE_PRIVATE).getBoolean("drive_warn_seen", false)

    fun markDriveWarnSeen(ctx: Context) {
        ctx.getSharedPreferences("car_mushaf", Context.MODE_PRIVATE).edit().putBoolean("drive_warn_seen", true).apply()
    }

    /** На ходу работают только кнопки 1 (تشغيل/إيقاف) и 4 (خروج). Чистая. */
    fun buttonAllowed(i: Int, moving: Boolean): Boolean = !moving || i == 1 || i == 4

    /**
     * План заучивания запущен: показать его страницу на экране машины, если мост жив. Отказ (едет, нет связи) - молча,
     * кроме прямого проброса в режиме пассажира: там подсказка включить перекодирование (06 R13б).
     */
    fun showFor(p: Int) {
        if (onEnter == null) return
        com.yegorkapomidorka.headswap.aa.MushafController.autoOpen = true
        val why = try { open(p) } finally { com.yegorkapomidorka.headswap.aa.MushafController.autoOpen = false }
        AppLog.i("مصحف в машине: сам при запуске плана - ${why ?: "показан"}", true)
        if (why == "passthrough") notice(why)
    }

    /** Текст причины отказа или сообщения моста (код) - строка из strings_mushaf; null - не показываем. */
    fun noticeRes(code: String): Int? = when (code) {
        "passthrough" -> R.string.mf_car_passthrough
        "split-thermal" -> R.string.mf_split_thermal
        "split-error" -> R.string.mf_split_error
        "split-back" -> R.string.mf_split_back
        else -> null
    }

    private fun notice(code: String) {
        val c = app ?: return
        val res = noticeRes(code) ?: return
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(c, res, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    // ---------------- кадр ----------------

    /** Растёт при каждой перерисовке страницы (экран пополам грузит в GL только новую). */
    @Volatile var version = 0L
        private set

    /** Нить рендера энкодера: кадр мусхафа в (w, h). */
    @Synchronized
    fun draw(c: Canvas, w: Int, h: Int) {
        c.drawBitmap(frame(w, h), 0f, 0f, null)
    }

    /** HOG: готовая картинка мусхафа (w, h), перерисовка только при изменении. Bitmap общий - не менять и не освобождать. */
    @Synchronized
    fun frame(w: Int, h: Int): Bitmap {
        // HOG: один снимок на кадр - страница, аят и позиция из одного состояния плеера
        val n = PrayerPlayer.now
        shown = n
        val lit = follow(n)
        // «إيقاف» только на звучащей странице (или во время суры); на другой странице кнопка - «تشغيل» с неё
        val playing = here(n) && !n.paused
        val sec = n.posMs / 1000
        val label = System.currentTimeMillis() < labelUntil
        val key = "$w×$h:$page:$top:$lit:$playing:$sec:${n.durMs / 1000}:${data != null}:$label:$restricted:" +
            "${app?.let { com.yegorkapomidorka.headswap.prayer.QuranPrefs(it).speed }}"
        var b = cache
        if (b == null || b.width != w || b.height != h) {
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            cache = b
            cacheKey = ""
        }
        if (key != cacheKey) {
            render(Canvas(b), w, h, lit, playing, label)
            cacheKey = key
            version++
        }
        return b
    }

    /** Звучащий аят на этой странице (код для подсветки) или 0; страница и окно - за чтецом, пока водитель не трогал. */
    private fun follow(n: NowPlaying): Int {
        val s = n.surah
        if (s > 0 && n.active) return followSurah(s, n)
        val now = n.page
        if (now <= 0) return 0
        val a = n.ayah
        // листнул сам - страница остаётся его, пока не нажмёт تشغيل (раньше следующий аят возвращал к чтецу)
        if (a != seenAyah) {
            seenAyah = a
            userScrollAt = 0L
        }
        if (userTurnAt == 0L && page != now) {
            page = now
            top = 0
        }
        if (page != now) return 0
        val lit = MushafActivity.litCode(n.ayah, n.next)
        if (userScrollAt == 0L) lineOf(lit)?.let { top = clampTop(it - 2) }
        return lit
    }

    /** Звучит ли то, что на экране: страница плана или сура, которой принадлежит страница. */
    private fun here(n: NowPlaying = PrayerPlayer.now): Boolean {
        if (!n.active) return false
        val s = n.surah
        if (s > 0) return page in surahPages(s).first.let { it.first()..it.last() }
        return n.page == page
    }

    /**
     * Сура целиком (один файл чтеца): где мы в ней, известно только по доле прослушанного. Страницы суры
     * делят время по длине её текста на каждой странице - так страница и строки идут за чтецом приблизительно.
     */
    private fun followSurah(s: Int, n: NowPlaying): Int {
        val (pages, ends) = surahPages(s)
        val slot = MushafFollow.slot(ends, n.posMs, n.durMs)
        if (slot == null) {
            if (userTurnAt == 0L) page = QuranPages.pageOf(s, 1)
            return 0
        }
        val (i, inPage) = slot
        if (userTurnAt == 0L && page != pages[i]) {
            page = pages[i]
            top = 0
        }
        if (page == pages[i] && userScrollAt == 0L) top = clampTop(((lineCount() - VISIBLE_LINES) * inPage).toInt())
        return 0
    }

    private var surahCache: Pair<Int, Pair<IntArray, DoubleArray>>? = null

    /** Снимок плеера, по которому рисуется текущий кадр. */
    @Volatile private var shown: NowPlaying = NowPlaying.NONE

    /** Страницы суры и доля текста суры к концу каждой (для [followSurah]). */
    private fun surahPages(s: Int): Pair<IntArray, DoubleArray> {
        surahCache?.let { if (it.first == s) return it.second }
        val first = QuranPages.pageOf(s, 1)
        val last = QuranPages.pageOf(s, QuranPages.ayahCount(s))
        val pages = (first..last).toList().toIntArray()
        val d = data
        val pt = painter
        val weights = pages.map { pg ->
            val p = if (d != null && pt != null) d.page(pg, pt.markDigitsReversed) else null
            p?.lines?.sumOf { l -> if (l is MadaniLayout.Words) l.tokens.filter { it.code / 1000 == s }.sumOf { it.text.length } else 0 }
                ?.coerceAtLeast(1) ?: 1
        }
        val r = pages to MushafFollow.ends(weights.toIntArray())
        if (d != null && pt != null) surahCache = s to r
        return r
    }

    /** Строка (0..) страницы, где аят [lit] (или басмала -сура), или null. */
    private fun lineOf(lit: Int): Int? {
        if (lit == 0) return null
        val d = data ?: return null
        val pt = painter ?: return null
        val p = d.page(page, pt.markDigitsReversed) ?: return null
        for (l in p.lines) {
            val hit = when (l) {
                is MadaniLayout.Words -> l.tokens.any { it.code == lit }
                is MadaniLayout.Basmala -> lit == -l.surah
                else -> false
            }
            if (hit) return l.number - 1
        }
        return null
    }

    private fun lineCount(): Int {
        val d = data ?: return FULL_LINES
        val pt = painter ?: return FULL_LINES
        return d.page(page, pt.markDigitsReversed)?.lineCount ?: FULL_LINES
    }

    /** Окно листается только у полных страниц (15 строк); короткие (аль-Фатиха, начало аль-Бакары) видны целиком. */
    private fun clampTop(t: Int): Int {
        val n = lineCount()
        if (n < FULL_LINES) return 0
        return t.coerceIn(0, maxOf(0, n - VISIBLE_LINES))
    }

    private class Layout(val view: RectF, val bar: RectF, val progress: RectF, val buttons: List<RectF>)

    /**
     * Снизу полоса прослушивания (касание - перемотка) и ряд кнопок: السابقة, большая круглая تشغيل/إيقاف, السرعة,
     * التالية, خروج - справа налево. Кнопка игры - круг вдвое заметнее остальных.
     */
    private fun layout(w: Int, h: Int): Layout {
        val barH = h * 0.19f
        val gap = w * 0.015f
        val view = RectF(gap, gap, w - gap, h - barH - gap)
        val bar = RectF(0f, h - barH, w.toFloat(), h.toFloat())
        val progress = RectF(w * 0.06f, bar.top, w * 0.94f, bar.top + barH * 0.28f)
        val row = RectF(0f, progress.bottom, w.toFloat(), bar.bottom - barH * 0.06f)
        val bw = (w - 6 * gap) / 5f
        val buttons = (0 until 5).map { i ->
            val r = w - gap - i * (bw + gap)
            if (i == 1) {
                val d = row.height()
                val cx = r - bw / 2f
                RectF(cx - d / 2f, row.top, cx + d / 2f, row.bottom)
            } else RectF(r - bw, row.top + row.height() * 0.12f, r, row.bottom - row.height() * 0.12f)
        }
        return Layout(view, bar, progress, buttons)
    }

    /** Прямоугольник всей страницы так, чтобы в [view] попали строки top..top+VISIBLE_LINES. */
    private fun pageRect(view: RectF, lines: Int): RectF {
        if (lines < FULL_LINES) return RectF(view)
        val pitch = view.height() / VISIBLE_LINES
        val y = view.top - top * pitch
        return RectF(view.left, y, view.right, y + pitch * lines)
    }

    private fun render(c: Canvas, w: Int, h: Int, lit: Int, playing: Boolean, passengerLabel: Boolean = false) {
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)
        val l = layout(w, h)
        val d = data
        val pt = painter
        val ctx = app
        if (d == null || pt == null || ctx == null) {
            small.color = DIM
            small.textSize = h * 0.05f
            c.drawText("…", w / 2f, h / 2f, small)
            return
        }
        val p = d.page(page, pt.markDigitsReversed)
        if (p != null) {
            c.save()
            c.clipRect(l.view)
            pt.draw(c, p, pageRect(l.view, p.lineCount), lit)
            c.restore()
        }
        val speed = Quran.speedLabel(com.yegorkapomidorka.headswap.prayer.QuranPrefs(ctx).speed)
        val names = listOf(ctx.getString(R.string.mf_prev), "", speed, ctx.getString(R.string.mf_next), ctx.getString(R.string.mf_exit))
        drawProgress(c, l.progress, h)
        label.textSize = l.bar.height() * 0.2f
        for ((i, r) in l.buttons.withIndex()) {
            if (i == 1) {
                btn.color = GOLD
                c.drawOval(r, btn)
                drawPlayIcon(c, r, playing)
                continue
            }
            val enabled = buttonAllowed(i, restricted) && when (i) {
                0 -> page > 1
                3 -> page < QuranPages.PAGES
                else -> true
            }
            btn.color = if (i == 1) GOLD_DIM else BTN
            c.drawRoundRect(r, r.height() * 0.25f, r.height() * 0.25f, btn)
            label.color = if (enabled) INK else DIM
            val fm = label.fontMetrics
            c.drawText(names[i], r.centerX(), r.centerY() - (fm.ascent + fm.descent) / 2f, label)
        }
        if (passengerLabel) drawPassengerLabel(c, l.view, h, ctx.getString(R.string.mf_passenger_label))
    }

    /** 06 R4: плашка «مخصّص للراكب» сверху по центру страницы, крупно и неподвижно (без анимации). */
    private fun drawPassengerLabel(c: Canvas, view: RectF, h: Int, text: String) {
        label.textSize = h * 0.06f
        val tw = label.measureText(text)
        val ph = h * 0.1f
        val r = RectF(view.centerX() - tw / 2f - ph * 0.6f, view.top + ph * 0.2f, view.centerX() + tw / 2f + ph * 0.6f, view.top + ph * 1.2f)
        btn.color = BTN
        c.drawRoundRect(r, ph * 0.3f, ph * 0.3f, btn)
        label.color = GOLD
        val fm = label.fontMetrics
        c.drawText(text, r.centerX(), r.centerY() - (fm.ascent + fm.descent) / 2f, label)
    }

    /** Полоса: прослушано (золото) из всей длины; справа прошло, слева осталось, в середине номер страницы. */
    private fun drawProgress(c: Canvas, r: RectF, h: Int) {
        // тот же снимок, что у кадра (draw), - полоса и страница не расходятся
        val n = shown
        val dur = n.durMs
        val pos = n.posMs.coerceIn(0L, maxOf(dur, 0L))
        val y = r.centerY()
        val th = h * 0.008f
        btn.color = BTN
        c.drawRoundRect(RectF(r.left, y - th, r.right, y + th), th, th, btn)
        if (dur > 0) {
            // справа налево, как читается арабский: прошедшее растёт от правого края
            val x = r.right - r.width() * pos / dur
            btn.color = GOLD
            c.drawRoundRect(RectF(x, y - th, r.right, y + th), th, th, btn)
            c.drawCircle(x, y, th * 2.2f, btn)
        }
        small.color = DIM
        small.textSize = h * 0.03f
        val ty = y - th * 2.5f
        if (dur > 0) {
            c.drawText(clock(pos), r.right - h * 0.04f, ty, small)
            c.drawText("-" + clock(dur - pos), r.left + h * 0.04f, ty, small)
        }
        c.drawText(MushafText.arabicDigits(page), r.centerX(), ty, small)
    }

    private fun clock(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60)
    }

    /** Значок в круге: треугольник «играть» или две полосы «пауза». */
    private fun drawPlayIcon(c: Canvas, r: RectF, playing: Boolean) {
        val s = r.width() * 0.22f
        val cx = r.centerX()
        val cy = r.centerY()
        btn.color = BG
        if (playing) {
            val bw = s * 0.42f
            c.drawRoundRect(RectF(cx - s * 0.75f, cy - s, cx - s * 0.75f + bw, cy + s), bw * 0.3f, bw * 0.3f, btn)
            c.drawRoundRect(RectF(cx + s * 0.75f - bw, cy - s, cx + s * 0.75f, cy + s), bw * 0.3f, bw * 0.3f, btn)
        } else {
            val path = android.graphics.Path()
            path.moveTo(cx - s * 0.65f, cy - s)
            path.lineTo(cx + s, cy)
            path.lineTo(cx - s * 0.65f, cy + s)
            path.close()
            c.drawPath(path, btn)
        }
    }

    // ---------------- касания ----------------

    private var downX = 0
    private var downY = 0

    /** Касание ГУ (0 down, 1 up, 2 move) в координатах кадра (w, h). Нить моста. */
    @Synchronized
    fun onTouch(action: Int, x: Int, y: Int, w: Int, h: Int) {
        when (action) {
            0 -> {
                downX = x
                downY = y
            }
            1 -> {
                val dx = x - downX
                val dy = y - downY
                if (restricted) {                       // 06 R5: на ходу ни листания, ни прокрутки
                    tap(x.toFloat(), y.toFloat(), w, h)
                    return
                }
                if (abs(dx) > w * 0.12f && abs(dx) > abs(dy)) {
                    turn(if (dx > 0) +1 else -1)        // палец вправо - следующая страница, как в мусхафе
                    return
                }
                if (abs(dy) > h * 0.12f && abs(dy) > abs(dx)) {
                    scroll(if (dy < 0) +VISIBLE_LINES - 2 else -(VISIBLE_LINES - 2))   // палец вверх - ниже по странице
                    return
                }
                tap(x.toFloat(), y.toFloat(), w, h)
            }
        }
    }

    private fun tap(x: Float, y: Float, w: Int, h: Int) {
        val l = layout(w, h)
        if (restricted) {                           // 06 R5: на ходу только تشغيل/إيقاف и خروج
            for ((i, r) in l.buttons.withIndex()) if (r.contains(x, y) && buttonAllowed(i, true)) {
                if (i == 1) playPause() else onExit?.invoke()
                return
            }
            return
        }
        // полоса прослушивания: касание - перемотка туда (справа налево)
        val dur = PrayerPlayer.durNowMs
        if (dur > 0 && here() && RectF(l.progress).apply { inset(0f, -h * 0.02f) }.contains(x, y)) {
            val f = ((l.progress.right - x) / l.progress.width()).coerceIn(0f, 1f)
            app?.let { PrayerPlayer.control(it, PrayerPlayer.ACTION_Q_SEEK, (dur * f).toLong()) }
            return
        }
        for ((i, r) in l.buttons.withIndex()) if (r.contains(x, y)) {
            when (i) {
                0 -> turn(-1)
                1 -> playPause()
                2 -> {
                    val ctx = app ?: return
                    val q = com.yegorkapomidorka.headswap.prayer.QuranPrefs(ctx)
                    q.speed = Quran.nextSpeed(q.speed)
                    if (PrayerPlayer.quranActive) PrayerPlayer.control(ctx, PrayerPlayer.ACTION_Q_SPEED_SET)
                }
                3 -> turn(+1)
                4 -> onExit?.invoke()
            }
            return
        }
        val d = data ?: return
        val pt = painter ?: return
        if (!l.view.contains(x, y)) return
        val p = d.page(page, pt.markDigitsReversed) ?: return
        if (pt.ayahAt(p, pageRect(l.view, p.lineCount), x, y) != 0) listen(page)
    }

    /** На экране звучащая страница: пауза / дальше. Другая страница (листнул) или тишина - читать страницу на экране. */
    private fun playPause() {
        val ctx = app ?: return
        val here = here()
        when {
            here && !PrayerPlayer.quranPausedNow -> PrayerPlayer.control(ctx, PrayerPlayer.ACTION_Q_PAUSE)
            here -> PrayerPlayer.control(ctx, PrayerPlayer.ACTION_Q_RESUME)
            else -> listen(page)
        }
    }

    private fun turn(d: Int) {
        val p = (page + d).coerceIn(1, QuranPages.PAGES)
        if (p == page) return
        page = p
        top = 0
        userTurnAt = System.currentTimeMillis()
        userScrollAt = 0L
    }

    private fun scroll(d: Int) {
        val t = clampTop(top + d)
        if (t == top) return
        top = t
        userScrollAt = System.currentTimeMillis()
    }

    /**
     * HOG: касание аята или «تشغيل» на листнутой странице - только прослушать её. План заучивания сдвигается лишь
     * своими кнопками (ревью 2026-12-03, п.35: пассажир листал мусхаф, и план водителя уезжал без предупреждения).
     */
    private fun listen(p: Int) {
        val ctx = app ?: return
        PrayerPlayer.hifz(ctx, p, plan = p == HifzPrefs(ctx).page)
        userTurnAt = 0L
        userScrollAt = 0L
    }
}
