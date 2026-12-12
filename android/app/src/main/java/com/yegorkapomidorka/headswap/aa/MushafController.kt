package com.yegorkapomidorka.headswap.aa

import com.yegorkapomidorka.headswap.aa.AaBridgeCore.Companion.KEYCODE_AA_NAVIGATION
import com.yegorkapomidorka.headswap.aa.AaBridgeCore.Companion.MUSHAF_PENDING_MS
import com.yegorkapomidorka.headswap.aa.AaBridgeCore.Companion.MUSHAF_RESUME_MS
import com.yegorkapomidorka.headswap.aa.AaBridgeCore.Companion.PHONE_MOVE_KMH
import com.yegorkapomidorka.headswap.aa.AaBridgeCore.Companion.PHONE_PARK_KMH
import com.yegorkapomidorka.headswap.aa.AaBridgeCore.Companion.SPEED_FRESH_MS
import com.yegorkapomidorka.headswap.aa.AaBridgeCore.Companion.mapPeekMayReturn

/**
 * Что [MushafController] берёт у ядра моста. Реализует [AaBridgeCore]; вызовы из tick/enter/exit - под монитором ядра, onTouch и onCarSpeed/onPhoneSpeed - вне его (счётчики сводки там приблизительные).
 */
internal interface MushafHost {
    fun log(msg: String, ui: Boolean)
    fun now(): Long
    val carlifeStarted: Boolean
    /** Транскодер жив (перекодирование идёт). */
    val transcoding: Boolean
    val transcodeEnabled: Boolean
    val desktopSurface: Boolean
    val videoMode: VideoGeometry
    var lastUserInputMs: Long
    /** setSplit на живом транскодере; false - транскодера нет или без GL. */
    fun setSplit(overlay: SplitOverlay?): Boolean
    /** UpdateUiConfig: интерфейс AA в полосу (null - поля как в SDR). */
    fun sendSplitMargins(l: SplitLayout?)
    /** Высота нижней панели AA в кадре ГУ. */
    fun splitBarPx(l: SplitLayout): Int
    fun sendKey(keycode: Int)
    /** Мусхаф на весь экран: заглушка со сценой, кадры AA не идут. */
    fun showFullScene(scene: (android.graphics.Canvas, Int, Int) -> Unit)
    /** Вернуть AA на весь экран после мусхафа на весь экран: убрать сцену, попросить IDR. */
    fun hideFullScene()
    /** В пробросе можно включить перекодирование на время мусхафа пополам (рубильник, геометрия, ГУ; ADR 0042). */
    val liveSplitPossible: Boolean get() = false
    /** Включить перекодирование ради мусхафа пополам. true - транскодер поднят. */
    fun startSplitTranscode(): Boolean = false
    /** Перекодирование было включено ради мусхафа: вернуть проброс. */
    fun endSplitTranscode(why: String) {}
    /** Новый транскодер без GL снял пополам: сообщение и один повтор, как при ошибке (06 R12). */
    fun splitDroppedNoGl() {}
}

/**
 * HOG: мусхаф на экране машины (обзор 06 R10, первая ступень разделения AaBridge): показ пополам и на весь экран,
 * раскрытие карты из полосы, автоматический возврат, источники скорости и GPS телефона. Поведение перенесено из
 * [AaBridgeCore] без изменений (характеристика - MushafPathTest). Своего монитора нет: всё под монитором ядра.
 */
internal class MushafController(private val h: MushafHost) {
    /** Скорость от ГУ (CAR_VELOCITY), км/ч; -1 - не приходила в этой сессии. */
    @Volatile var carSpeedKmh = -1
        private set
    @Volatile private var carSpeedAt = NEVER
    /** Скорость по GPS телефона ([PhoneSpeed]), км/ч; -1 - нет. */
    @Volatile var phoneSpeedKmh = -1f
        private set
    @Volatile private var phoneSpeedAt = NEVER

    /** На экране машины мусхаф вместо AA (или пополам с ним). */
    @Volatile var on = false
        private set
    /** Мусхаф убран из-за движения или раскрытия карты (не «خروج»): вернуть его сам на стоянке. */
    @Volatile private var resume = false
    @Volatile private var parkedSince = NEVER
    @Volatile private var pendingSince = NEVER
    @Volatile private var gpsOn = false
    /** Последняя точка движения: ГУ > 0 или GPS >= PHONE_PARK_KMH (06 R6: стоянка «непрерывная»). */
    @Volatile private var lastMovingAt = NEVER
    /** Сводка поездки: «ограниченное касание» сейчас (06 R5), подпись «للراكب» уже была в этой сессии (06 R4). */
    @Volatile private var restricted = false
    @Volatile private var labelShown = false
    private val minute = TripMinute()

    @Volatile var whileDriving: () -> Boolean = { false }
    @Volatile var gpsNeeded: (Boolean) -> Unit = {}
    @Volatile var scene: ((android.graphics.Canvas, Int, Int) -> Unit)? = null
    @Volatile var touch: ((Int, Int, Int, Int, Int) -> Unit)? = null
    @Volatile var frame: ((Int, Int) -> android.graphics.Bitmap?)? = null
    @Volatile var version: () -> Long = { 0L }
    @Volatile var splitAllowed: () -> Boolean = { false }

    /** Пополам с AA (перекодирование, GlRelay). */
    @Volatile var split = false
        private set
    @Volatile private var layout: SplitLayout? = null
    private val router = SplitTouchRouter()
    /** Карта раскрыта касанием из полосы. */
    @Volatile private var mapPeek = false
    /** Жест, раскрывший карту, ещё идёт - до UP/CANCEL его не передаём. */
    @Volatile private var peekSwallow = false

    /** Новая сессия CarLife (attach). */
    fun reset() {
        on = false
        // ревью: старый транскодер может пережить attach и снова пойти в дело - раздел с него снять
        if (split) h.setSplit(null)
        split = false
        router.reset()
        resume = false
        mapPeek = false
        peekSwallow = false
        parkedSince = NEVER
        pendingSince = NEVER
        carSpeedKmh = -1
        carSpeedAt = NEVER
        lastMovingAt = NEVER
        labelShown = false
        restricted = false
        minute.reset()
    }

    fun updateGps(now: Long) {
        val pending = pendingSince != NEVER && now - pendingSince < MUSHAF_PENDING_MS
        if (!pending) pendingSince = NEVER
        // 06 R5 (выбор §9 п. 2): GPS нужен, пока мусхаф показан (и пополам - для ограничения касаний на ходу), ждёт
        // возврата (раскрытая карта - только после реальной стоянки) или его просили открыть. Точки остаются на телефоне
        val need = on || resume || pending
        if (need == gpsOn) return
        gpsOn = need
        h.log("BRIDGE GPS телефона ${if (need) "включён (мусхаф)" else "выключен (не нужен)"}", true)
        gpsNeeded(need)
    }

    /** true - надо убрать мусхаф (машина поехала): ядро зовёт [exit] под своим монитором. */
    fun onCarSpeed(kmh: Int): Boolean {
        val prev = carSpeedKmh
        carSpeedKmh = kmh
        carSpeedAt = h.now()
        if (kmh > 0) lastMovingAt = carSpeedAt
        if (prev < 0) h.log("BRIDGE скорость от ГУ: $kmh км/ч (первое значение)", true)
        else if ((prev == 0) != (kmh == 0)) h.log("BRIDGE скорость от ГУ: $kmh км/ч", true)
        return on && kmh > 0 && !drivingOk(split)
    }

    /** true - надо убрать мусхаф (GPS телефона показал движение, ГУ молчит). */
    fun onPhoneSpeed(kmh: Float): Boolean {
        phoneSpeedKmh = kmh
        phoneSpeedAt = h.now()
        if (kmh >= PHONE_PARK_KMH) lastMovingAt = phoneSpeedAt
        if (on && split && kmh >= PHONE_MOVE_KMH) minute.fastInSplit++
        return on && !drivingOk(split) && !carFresh(phoneSpeedAt) && kmh >= PHONE_MOVE_KMH
    }

    fun carFresh(now: Long) = carSpeedKmh >= 0 && now - carSpeedAt <= SPEED_FRESH_MS
    fun phoneFresh(now: Long) = phoneSpeedKmh >= 0 && now - phoneSpeedAt <= SPEED_FRESH_MS

    /**
     * Стоянка: свежая скорость от ГУ = 0, а если ГУ не шлёт - свежая скорость GPS телефона меньше [PHONE_PARK_KMH]
     * (на светофоре тоже). Ни того, ни другого - не знаем, мусхаф не показываем.
     */
    fun parked(now: Long): Boolean = when {
        carFresh(now) -> carSpeedKmh == 0
        phoneFresh(now) -> phoneSpeedKmh < PHONE_PARK_KMH
        else -> false
    }

    /** Мусхаф сейчас можно показать пополам с AA (перекодирование, GL-реле, разрешено владельцем). */
    fun canSplitNow() = h.transcoding && !h.desktopSurface && frame != null && splitAllowed()

    /**
     * HOG: режим пассажира (мусхаф и при движении) - только пополам, когда карта AA видна рядом. На весь экран
     * (проброс, ADR 0018) мусхаф закрыл бы навигатор на ходу - там всегда нужна стоянка (ADR 0039).
     */
    fun drivingOk(split: Boolean) = split && whileDriving()

    /** Показать мусхаф. null - показан, иначе причина отказа: carlife / transcode / nospeed / moving. */
    fun enter(openNav: Boolean): String? {
        if (on) return null
        val sc = scene
        var canSplit = canSplitNow()
        val now = h.now()
        // HOG (06 R13б, ADR 0042): в пробросе мусхаф пополам включает перекодирование на время показа - только если
        // показ не будет отвергнут (пассажир или стоянка), иначе видео переключилось бы дважды ради отказа
        if (!canSplit && h.carlifeStarted && sc != null && frame != null && splitAllowed() && h.liveSplitPossible &&
            (whileDriving() || parked(now)) && h.startSplitTranscode()) canSplit = canSplitNow()
        val why0 = when {
            !h.carlifeStarted || sc == null -> "carlife"
            !canSplit && (h.transcoding || h.transcodeEnabled || h.desktopSurface) -> "transcode"
            drivingOk(canSplit) -> null           // владелец разрешил и в движении (пассажир), карта видна рядом
            !carFresh(now) && !phoneFresh(now) -> "nospeed"
            !parked(now) -> "moving"
            else -> null
        }
        // режим пассажира в пробросе: пополам нельзя, а на весь экран на ходу нельзя (ADR 0039) - своя причина,
        // чтобы показать «فعّل الترميز ليبقى المصحف بجانب الخريطة», а не «только на стоянке»
        val why = if (why0 == "moving" && whileDriving() && splitAllowed() && frame != null && !h.transcoding &&
            !h.transcodeEnabled && !h.desktopSurface) "passthrough" else why0
        if (why != null) {
            trip("mushaf", "ev" to "refuse", "why" to why)
            h.log("BRIDGE мусхаф на экране: отказ ($why, скорость ГУ $carSpeedKmh, GPS $phoneSpeedKmh км/ч)", true)
            // скорости нет - включаем GPS и откроем сами, как только он покажет стоянку
            if (why == "nospeed" && pendingSince == NEVER) {
                pendingSince = h.now()
                updateGps(pendingSince)
            }
            return why
        }
        pendingSince = NEVER
        if (canSplit) {
            if (!applySplit()) {
                h.log("BRIDGE мусхаф пополам: GL-реле нет, отказ", true)
                h.endSplitTranscode("GL-реле нет")
                return "transcode"
            }
            on = true
            split = true
            resume = false
            mapPeek = false
            parkedSince = NEVER
            router.reset()
            // HOG (просьба владельца 2026-12-12): в полосе сразу карта - кнопка NAVIGATION открывает навигатор AA
            if (openNav) {
                h.sendKey(KEYCODE_AA_NAVIGATION)
                h.log("BRIDGE мусхаф пополам: открываю навигатор в полосе (NAVIGATION)", true)
            }
            h.log("BRIDGE мусхаф на экране пополам: ${layout}, AA в полосе (ГУ $carSpeedKmh, GPS $phoneSpeedKmh км/ч)", true)
            opened("split", now)
            return null
        }
        on = true
        resume = false
        parkedSince = NEVER
        h.showFullScene(sc!!)
        h.log("BRIDGE мусхаф на экране: AA скрыт, касания - мусхафу (стоянка: ГУ $carSpeedKmh, GPS $phoneSpeedKmh км/ч)", true)
        opened("full", now)
        return null
    }

    private fun opened(mode: String, now: Long) {
        trip("mushaf", "ev" to "open", "mode" to mode, "auto" to if (autoOpen) 1 else 0)
        if (!labelShown) {                       // 06 R4: «مخصّص للراكب» при первом показе в сессии
            labelShown = true
            labelSink?.invoke()
        }
        updateRestricted(now, force = true)
        updateGps(h.now())
    }

    /**
     * 06 R5: касания на ходу ограничены (только تشغيل/إيقاف и خروج, страница идёт за чтецом). На ходу = ГУ > 0,
     * GPS >= PHONE_MOVE_KMH или нет свежей скорости; стоим = ГУ 0 или GPS < PHONE_PARK_KMH; между порогами - как было.
     */
    private fun updateRestricted(now: Long, force: Boolean = false) {
        val r = when {
            carFresh(now) -> carSpeedKmh > 0
            phoneFresh(now) -> if (phoneSpeedKmh >= PHONE_MOVE_KMH) true else if (phoneSpeedKmh < PHONE_PARK_KMH) false else restricted
            else -> true
        }
        if (r == restricted && !force) return
        restricted = r
        motionSink?.invoke(r)
    }

    /** Вернуть AA на экран. [resumeLater] - вернуть мусхаф сам на стоянке (не «خروج»). */
    fun exit(why: String, resumeLater: Boolean) {
        if (!resumeLater) {                    // «خروج» водителя: сам не возвращаем
            resume = false
            mapPeek = false
        }
        if (!on) return
        on = false
        resume = resumeLater
        trip("mushaf", "ev" to "close", "why" to when {
            !resumeLater -> "button"
            why.startsWith("касание карты") -> "peek"
            why.startsWith("не стоянка") && !carFresh(h.now()) && !phoneFresh(h.now()) -> "stale"
            else -> "moving"
        })
        parkedSince = NEVER
        if (split) {
            split = false
            router.reset()
            h.setSplit(null)
            h.sendSplitMargins(null)
            h.log("BRIDGE мусхаф пополам убран ($why): AA на весь экран", true)
            updateGps(h.now())
            return
        }
        h.hideFullScene()
        h.log("BRIDGE мусхаф убран с экрана ($why): жду IDR от AA", true)
        updateGps(h.now())
    }

    /** Включить экран пополам на текущем транскодере. */
    fun applySplit(): Boolean {
        if (!h.transcoding) return false
        val f = frame ?: return false
        val g = h.videoMode
        val l = layout?.takeIf { it.outW == g.outW && it.outH == g.outH } ?: SplitLayout.mapRight(g.outW, g.outH)
        layout = l
        val ok = h.setSplit(SplitOverlay(l, f, version))
        if (ok) h.sendSplitMargins(l)
        return ok
    }

    /** Транскодер ушёл насовсем (ошибка, перегрев): мусхаф пополам снять, AA на весь экран. true - сняли. */
    fun dropSplit(why: String): Boolean {
        if (!split) return false
        split = false
        on = false
        resume = false
        router.reset()
        h.sendSplitMargins(null)
        h.log("BRIDGE мусхаф пополам снят ($why): AA на весь экран", true)
        updateGps(h.now())
        return true
    }

    /** Мусхаф показан или ждёт возврата (не «خروج»). */
    val wantsScreen: Boolean get() = on || resume
    /** Карта раскрыта из полосы и ждёт стоянки. */
    val peeking: Boolean get() = mapPeek && resume

    /** Новый транскодер: пополам на него, иначе снять. */
    fun onNewTranscoder() {
        if (split && !applySplit() && dropSplit("новый транскодер без GL")) h.splitDroppedNoGl()
    }

    /** Кадр AA не показывать (мусхаф на весь экран). */
    val hidesAa: Boolean get() = on && !split

    /**
     * Касание ГУ. null - забрано мусхафом (или проглочено), иначе координаты для AA (x, y, px, py).
     * [exitUnderLock] - выход под монитором ядра (касания идут без него).
     */
    fun onTouch(action: Int, x: Int, y: Int, px: Int, py: Int, exitUnderLock: (String) -> Unit): IntArray? {
        if (peekSwallow) {                  // остаток жеста, раскрывшего карту, AA не отдаём
            val a = action and 0xFF
            if (a == 1 || a == 3) peekSwallow = false
            return null
        }
        val sl = layout
        if (split && sl != null) {          // пополам - жест AA или мусхафу, решается на DOWN
            h.lastUserInputMs = h.now()
            val hit0 = router.route(sl, action, x, y)
            if (action and 0xFF == 0 && hit0 is SplitLayout.Hit.Aa && hit0.y < sl.outH - h.splitBarPx(sl)) {
                // AA не отдаёт касания карте навигатора в полосе (поля UpdateUiConfig; стенд ID6_HD 2026-12-12:
                // панель AA в полосе отвечает, карта Google - нет). Касание карты раскрывает AA на весь экран,
                // мусхаф вернётся сам после MAP_PEEK_IDLE_MS без касаний.
                router.reset()
                peekSwallow = true
                exitUnderLock("касание карты в полосе: карта на весь экран")
                mapPeek = true
                trip("mushaf", "ev" to "peek")
                h.sendKey(KEYCODE_AA_NAVIGATION)   // без неё AA на весь экран открывает свою главную, а не карту
                return null
            }
            when (val hit = hit0) {
                null -> return null
                is SplitLayout.Hit.Mushaf -> {
                    // второй палец мусхафу не нужен (роутер выбрасывает остаток такого жеста)
                    val a = action and 0xFF
                    if (a == 5 || a == 6) return null
                    touch?.invoke(a, hit.x, hit.y, sl.main.w, sl.main.h)
                    return null
                }
                is SplitLayout.Hit.Aa -> {
                    var p2x = px
                    var p2y = py
                    if (px != 0 || py != 0) sl.toAa(px, py).let { p2x = it.x; p2y = it.y }
                    return intArrayOf(hit.x, hit.y, p2x, p2y)
                }
            }
        } else if (on) {                    // на экране мусхаф - касания ему, не AA
            h.lastUserInputMs = h.now()
            touch?.invoke(action and 0xFF, x, y, h.videoMode.outW, h.videoMode.outH)
            return null
        }
        return intArrayOf(x, y, px, py)
    }

    /**
     * Часть tick ядра (раз в 0,5 с, под монитором). [TICK_GO] - ядро продолжает свой tick; [TICK_FULL] - мусхаф на
     * весь экран: ожидание IDR сбросить и выйти; [TICK_STOP] - мусхаф вернулся на весь экран: просто выйти.
     */
    fun tick(now: Long): Int {
        account(now)
        if (on) updateRestricted(now)
        // мусхаф просили открыть без скорости - GPS дал точку: открыть, если стоим (едем - ждём дальше)
        if (pendingSince != NEVER && !on && (carFresh(now) || phoneFresh(now))) {
            if (parked(now)) enter(openNav = true)
        }
        updateGps(now)
        if (on) {
            val wasSplit = split
            if (!drivingOk(split) && !parked(now)) exit("не стоянка: ГУ $carSpeedKmh, GPS $phoneSpeedKmh км/ч", resumeLater = true)
            // пополам кадры AA идут: ключевой кадр при потере просим как обычно
            if (!wasSplit) return TICK_FULL
        }
        // мусхаф убирали из-за движения - машина снова стоит MUSHAF_RESUME_MS: вернуть его на экран
        if (resume) {
            // карта, раскрытая из полосы: только реальная стоянка (и в режиме пассажира) - в движении экран сам не меняем
            val stopped = parked(now) || (!mapPeek && drivingOk(canSplitNow()))
            // 06 R6: стоянка непрерывная - точка движения между тиками тоже обнуляет отсчёт
            if (parkedSince != NEVER && lastMovingAt >= parkedSince) parkedSince = NEVER
            if (!stopped) parkedSince = NEVER
            else if (parkedSince == NEVER) parkedSince = now
            else if (mapPeek && !mapPeekMayReturn(parkedSince, h.lastUserInputMs, now)) Unit
            // 15 с непрерывной стоянки и для возврата на весь экран (решение менеджера по ревью G1, п. 5); короткие
            // MUSHAF_RESUME_MS - только пассажиру пополам, где карта всё равно видна
            else if (now - parkedSince >= if (!mapPeek && drivingOk(canSplitNow())) MUSHAF_RESUME_MS else AaBridgeCore.MAP_PEEK_PARK_MS) {
                // источник «стоим» (ГУ или GPS телефона) и скорости - для разбора поездки
                val src = "источник ${if (carFresh(now)) "ГУ" else if (phoneFresh(now)) "GPS" else "нет"}, ГУ $carSpeedKmh, GPS ${"%.1f".format(phoneSpeedKmh)} км/ч"
                if (mapPeek) h.log("BRIDGE карта: стоянка ${(now - parkedSince) / 1000} с, без касаний ${(now - h.lastUserInputMs) / 1000} с ($src) - возвращаю мусхаф пополам", true)
                else h.log("BRIDGE мусхаф: машина стоит ${(now - parkedSince) / 1000} с ($src) - возвращаю на экран", true)
                val peek = mapPeek
                trip("mushaf", "ev" to "return", "src" to if (carFresh(now)) "car" else if (phoneFresh(now)) "gps" else "none")
                mapPeek = false
                if (enter(openNav = !peek) != null) resume = false
                if (on && !split) return TICK_STOP
            }
        }
        return TICK_GO
    }

    /** Время за минуту для `WL trip mushaf-min` (ADR 0040): приращения, не итоги. */
    private class TripMinute {
        var since = NEVER
        var last = NEVER
        var splitMs = 0L
        var fullMs = 0L
        var peekMs = 0L
        var nospeedMs = 0L
        var gpsAgeMaxMs = 0L
        var fastInSplit = 0
        fun reset() {
            since = NEVER; last = NEVER; splitMs = 0; fullMs = 0; peekMs = 0; nospeedMs = 0; gpsAgeMaxMs = 0; fastInSplit = 0
        }
        val empty get() = splitMs == 0L && fullMs == 0L && peekMs == 0L && nospeedMs == 0L && fastInSplit == 0
    }

    private fun account(now: Long) {
        val m = minute
        if (m.since == NEVER) m.since = now
        val dt = if (m.last == NEVER) 0L else (now - m.last).coerceIn(0L, 5_000L)
        m.last = now
        val peek = mapPeek && resume
        if (on && split) m.splitMs += dt else if (on) m.fullMs += dt
        if (peek) m.peekMs += dt
        if ((on || peek) && !carFresh(now) && !phoneFresh(now)) m.nospeedMs += dt
        if ((on || peek) && phoneSpeedKmh >= 0) m.gpsAgeMaxMs = maxOf(m.gpsAgeMaxMs, now - phoneSpeedAt)
        if (now - m.since < 60_000L) return
        if (!m.empty) trip("mushaf-min", "splitMs" to m.splitMs, "fullMs" to m.fullMs, "peekMs" to m.peekMs,
            "nospeedMs" to m.nospeedMs, "gpsAgeMaxMs" to m.gpsAgeMaxMs, "fastInSplit" to m.fastInSplit)
        m.reset()
        m.since = now
        m.last = now
    }

    private fun trip(event: String, vararg kv: Pair<String, Any?>) {
        try { com.yegorkapomidorka.headswap.link.diag.WLog.ev("trip", event, *kv) } catch (_: Exception) { }
    }

    companion object {
        private const val NEVER = Long.MIN_VALUE / 4
        /** 06 R4: подпись «مخصّص للراكب» на 5 с (CarMushaf). */
        @Volatile var labelSink: (() -> Unit)? = null
        /** 06 R5: касания на ходу ограничены (true) или нет; CarMushaf. */
        @Volatile var motionSink: ((Boolean) -> Unit)? = null
        /** Сводка: следующий показ - сам при запуске плана или суры (CarMushaf.showFor), а не кнопкой. */
        @Volatile var autoOpen = false
        const val TICK_GO = 0
        const val TICK_FULL = 1
        const val TICK_STOP = 2
        /** Куда идут сообщения о мусхафе (AaBridgeCore.mushafNotice): ставит CarMushaf.init. */
        @Volatile var noticeSink: ((String) -> Unit)? = null
    }
}
