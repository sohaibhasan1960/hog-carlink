package com.yegorkapomidorka.headswap.aa

/** Источник нагрева телефона (на устройстве - PhoneThermal поверх PowerManager; в JVM-тестах - заглушка). */
interface ThermalSource {
    /** PowerManager.THERMAL_STATUS_* (0 = NONE). */
    fun status(): Int

    /** Прогноз getThermalHeadroom на 10 с (1.0 = SEVERE), NaN = недоступен. */
    fun headroom(): Float

    /**
     * HOG CarLink: идёт телефонный звонок (AudioManager.mode IN_CALL / IN_COMMUNICATION, без разрешений). Голос звонка идёт
     * по Bluetooth SCO на тех же 2,4 ГГц, что и видео в машину: Wi-Fi на время звонка проседает, поэтому видео разгружается как при HOT.
     */
    fun inCall(): Boolean = false

    /**
     * HOG CarLink: температура батареи, °C (липкий ACTION_BATTERY_CHANGED); NaN - неизвестна. С 02 R7 - вход разгрузки
     * ([ThermalThrottle.batteryLevel]: 40 °C WARM, 42 °C HOT), а не только журнал.
     */
    fun batteryTempC(): Float = Float.NaN

    /** HOG CarLink 02 R10: диапазон и сила сигнала Wi-Fi для минутной строки (без SSID); null - нет/неизвестно. */
    fun wifiLink(): WifiLink? = null

    /**
     * HOG CarLink 02 §8 (замер прежде правки): память процесса и телефона для минутной строки; null - неизвестно.
     * [withPss] - снять и PSS процесса (дорого: чтение smaps), иначе pssKb = 0.
     */
    fun memory(withPss: Boolean): MemorySample? = null

    object NONE : ThermalSource {
        override fun status() = 0
        override fun headroom() = Float.NaN
    }
}

/** Wi-Fi клиента телефона: частота, МГц (диапазон по ней), RSSI, дБм. Имени сети здесь нет и быть не должно. */
data class WifiLink(val mhz: Int, val rssi: Int) {
    val band: String get() = when {
        mhz in 2400..2500 -> "2.4"
        mhz in 4900..5900 -> "5"
        mhz in 5925..7125 -> "6"
        else -> "?"
    }
}

/** Память: PSS процесса (КБ, 0 - не снимали в эту минуту), свободно у системы (МБ), lowMemory, последний уровень trim. */
data class MemorySample(val pssKb: Long, val availMb: Long, val low: Boolean, val trimLevel: Int)

/** HOG CarLink 02 R8: почему видео разгружено. Имена - из контракта сводки поездки (ADR 0040: `cause=thermal|call|load`). */
enum class ThrottleCause(val key: String) {
    THERMAL("thermal"),
    CALL("call"),
    LOAD("load"),
}

/**
 * Законченный эпизод разгрузки одной причины: [level] - самая сильная ступень за эпизод, [ms] - время, когда разгрузка
 * действительно применялась (перекодирование; в passthrough fps и битрейт не регулируются - там время не считается).
 */
data class ThrottleEpisode(val cause: ThrottleCause, val level: ThermalLevel, val ms: Long)

/**
 * Ступень разгрузки перекодирования по нагреву телефона. [fpsCap] - потолок частоты энкодера (null = без ограничения),
 * [bitrateFraction] - доля потолка битрейта режима.
 */
enum class ThermalLevel(val fpsCap: Int?, val bitrateFraction: Double) {
    NORMAL(null, 1.0),
    WARM(20, 0.75),
    HOT(15, 0.5),
}

/**
 * Разгрузка перекодирования по нагреву (жалобы: телефон перегревается в поездке). Вход - статус PowerManager
 * (getCurrentThermalStatus: 0 NONE .. 6 SHUTDOWN) и прогноз getThermalHeadroom (1.0 = SEVERE, NaN = неизвестно).
 * MODERATE или прогноз >= [WARM_HEADROOM] - [ThermalLevel.WARM], SEVERE и выше - [ThermalLevel.HOT].
 * Вниз (сильнее разгрузка) - сразу; обратно - по одной ступени и только если ниже уже [RELAX_MS] подряд,
 * чтобы частота не прыгала туда-сюда на границе статуса. Чистая логика: время приходит параметром. [update] - с одной нити.
 */
class ThermalThrottle(
    private val relaxMs: Long = RELAX_MS,
    /** 02 R8: эпизод разгрузки закончился (сменилась причина или ступень вернулась к NORMAL). Нить [update]. */
    private val onEpisode: (ThrottleEpisode) -> Unit = {},
) {
    /** Читается с любой нити ([capFps] из обработки FRAME_RATE_CHANGE и создания транскодера). */
    @Volatile var level = ThermalLevel.NORMAL
        private set

    /** Самая сильная ступень за сессию и время на ней/выше NORMAL - для резюме. */
    var maxLevel = ThermalLevel.NORMAL
        private set
    var throttledMs = 0L
        private set

    /** 02 R8: время на ступени выше NORMAL по причине (включая passthrough, где разгружать нечего) и применённое. */
    private val causeMs = LongArray(ThrottleCause.values().size)
    private val appliedCauseMs = LongArray(ThrottleCause.values().size)
    fun throttledMs(cause: ThrottleCause): Long = causeMs[cause.ordinal]
    fun appliedMs(cause: ThrottleCause): Long = appliedCauseMs[cause.ordinal]

    /** Причина текущей ступени (null на NORMAL). Хвост остывания (relaxMs на ступень) остаётся за причиной, что подняла ступень. */
    var cause: ThrottleCause? = null
        private set

    /** 02 R7: ступень по батарее с гистерезисом 1 °C (состояние между замерами). */
    var batteryLevel = ThermalLevel.NORMAL
        private set

    private var episodeCause: ThrottleCause? = null
    private var episodeLevel = ThermalLevel.NORMAL
    private var episodeMs = 0L
    private var lowerSinceMs = NEVER
    private var lastMs = NEVER
    private var lastApplied = true

    /**
     * Ступень по одному замеру, без гистерезиса. [inCall] - звонок: сразу HOT (15 fps, половина битрейта).
     * [overloaded] - телефон не успевает (декодер AA теряет кадры): не ниже WARM (20 fps, 0,75 битрейта).
     */
    fun levelFor(
        status: Int, headroom: Float, inCall: Boolean = false, overloaded: Boolean = false,
        battery: ThermalLevel = ThermalLevel.NORMAL,
    ): ThermalLevel = maxOf(
        heatLevel(status, headroom, battery),
        when {
            inCall -> ThermalLevel.HOT
            overloaded -> ThermalLevel.WARM
            else -> ThermalLevel.NORMAL
        },
    )

    /** Нагрев сам по себе: статус PowerManager, прогноз headroom и ступень батареи (02 R7). */
    fun heatLevel(status: Int, headroom: Float, battery: ThermalLevel = ThermalLevel.NORMAL): ThermalLevel = maxOf(
        battery,
        when {
            status >= STATUS_SEVERE -> ThermalLevel.HOT
            !headroom.isNaN() && headroom >= HOT_HEADROOM -> ThermalLevel.HOT     // ADPF: прогноз 1.0 = SEVERE; часть телефонов статус не поднимает
            status == STATUS_MODERATE -> ThermalLevel.WARM
            !headroom.isNaN() && headroom >= WARM_HEADROOM -> ThermalLevel.WARM
            else -> ThermalLevel.NORMAL
        },
    )

    /**
     * Очередной замер. Возвращает новую ступень, если она сменилась, иначе null.
     * [batteryC] - температура батареи (NaN - неизвестна, ступень батареи сбрасывается). [applied] - разгрузка
     * действительно действует (перекодирование); от него зависит только учёт времени эпизодов (02 R8).
     */
    @Synchronized
    fun update(
        nowMs: Long, status: Int, headroom: Float, inCall: Boolean = false, overloaded: Boolean = false,
        batteryC: Float = Float.NaN, applied: Boolean = true,
    ): ThermalLevel? {
        if (lastMs != NEVER && level != ThermalLevel.NORMAL) {
            val dt = maxOf(nowMs - lastMs, 0L)
            throttledMs += dt
            cause?.let { c ->
                causeMs[c.ordinal] += dt
                if (lastApplied) {
                    appliedCauseMs[c.ordinal] += dt
                    episodeMs += dt
                }
            }
        }
        lastMs = nowMs
        lastApplied = applied
        batteryLevel = batteryLevelFor(batteryC, batteryLevel)
        val heat = heatLevel(status, headroom, batteryLevel)
        val want = levelFor(status, headroom, inCall, overloaded, batteryLevel)
        val changed = step(nowMs, want)
        trackCause(heat, inCall, overloaded)
        return changed
    }

    private fun step(nowMs: Long, want: ThermalLevel): ThermalLevel? {
        if (want > level) {
            level = want
            lowerSinceMs = NEVER
            if (want > maxLevel) maxLevel = want
            return want
        }
        if (want == level) {
            lowerSinceMs = NEVER
            return null
        }
        if (lowerSinceMs == NEVER) lowerSinceMs = nowMs
        if (nowMs - lowerSinceMs < relaxMs) return null
        level = ThermalLevel.values()[level.ordinal - 1]
        lowerSinceMs = if (want < level) nowMs else NEVER      // до want ещё ступень: снова ждать relaxMs
        return level
    }

    /**
     * 02 R8: причина текущей ступени. Нагрев, если он один держит эту ступень (летом важен именно он: при звонке в жару
     * время уходит в thermal); иначе звонок (HOT) или перегрузка (WARM); иначе (хвост остывания после конца звонка
     * или перегрузки, relaxMs на ступень) - причина, что подняла ступень. Так 12-11 (два звонка, 465 с разгрузки при
     * 224 с звонков) читается как call целиком, а не как нагрев. Смена причины или NORMAL закрывает эпизод.
     */
    private fun trackCause(heat: ThermalLevel, inCall: Boolean, overloaded: Boolean) {
        val now: ThrottleCause? = when {
            level == ThermalLevel.NORMAL -> null
            heat >= level -> ThrottleCause.THERMAL
            inCall && level == ThermalLevel.HOT -> ThrottleCause.CALL
            overloaded && level == ThermalLevel.WARM -> ThrottleCause.LOAD
            inCall -> ThrottleCause.CALL
            overloaded -> ThrottleCause.LOAD
            else -> cause ?: ThrottleCause.THERMAL
        }
        if (now != episodeCause) {
            closeEpisode()
            episodeCause = now
            episodeLevel = level
        } else if (level > episodeLevel) {
            episodeLevel = level
        }
        cause = now
    }

    /** Закрыть открытый эпизод (конец сессии CarLife). Эпизод без применённого времени не сообщается. */
    @Synchronized
    fun closeEpisode() {
        val c = episodeCause
        if (c != null && episodeMs > 0) onEpisode(ThrottleEpisode(c, episodeLevel, episodeMs))
        episodeCause = null
        episodeLevel = ThermalLevel.NORMAL
        episodeMs = 0
    }

    /** Частота с учётом нагрева: не выше потолка ступени. */
    fun capFps(fps: Int): Int = level.fpsCap?.let { minOf(fps, it) } ?: fps

    /** Потолок битрейта с учётом нагрева. */
    fun capBitrate(ceilingBps: Int): Int = (ceilingBps * level.bitrateFraction).toInt()

    companion object {
        /** Значения PowerManager.THERMAL_STATUS_*. */
        const val STATUS_MODERATE = 2
        const val STATUS_SEVERE = 3
        const val STATUS_CRITICAL = 4

        /** HOG: CRITICAL и выше - не разгружать ступенями, а выключить перекодирование (ADPF: дальше телефон сам режет частоты). */
        fun mustPassthrough(status: Int): Boolean = status >= STATUS_CRITICAL

        /**
         * HOG CarLink 02 R7 (ADR 0055): батарея >= 42 °C - HOT, >= 40 °C - WARM; ступень снимается, только когда остынет
         * на 1 °C ниже порога (HOT держится до < 41, WARM до < 39), чтобы не прыгать на границе (батарея меняется по 0,1 °C).
         * Цель проекта «< 42 °C» (HANDOFF); пороги не из документации, а «из опыта», проверить летней поездкой.
         */
        const val BATTERY_WARM_C = 40f
        const val BATTERY_HOT_C = 42f
        const val BATTERY_HYSTERESIS_C = 1f

        fun batteryLevelFor(c: Float, prev: ThermalLevel): ThermalLevel = when {
            c.isNaN() -> ThermalLevel.NORMAL
            c >= BATTERY_HOT_C || (prev == ThermalLevel.HOT && c >= BATTERY_HOT_C - BATTERY_HYSTERESIS_C) -> ThermalLevel.HOT
            c >= BATTERY_WARM_C || (prev >= ThermalLevel.WARM && c >= BATTERY_WARM_C - BATTERY_HYSTERESIS_C) -> ThermalLevel.WARM
            else -> ThermalLevel.NORMAL
        }

        /** Прогноз на 10 с: столько от порога SEVERE - уже разгружаемся, не дожидаясь MODERATE. */
        const val WARM_HEADROOM = 0.85f
        const val HOT_HEADROOM = 1.0f
        const val RELAX_MS = 60_000L
        private const val NEVER = Long.MIN_VALUE
    }
}

/**
 * HOG CarLink 02 R8 (ADR 0055): эпизоды CRITICAL. Эпизод - пока статус не ниже CRITICAL; [onEpisode] (мс) при спуске ниже
 * или в [close]. Мс считаются только пока CRITICAL действительно ограничивает - перекодирование выключено нагревом
 * (`limiting`); в passthrough выключать нечего, эпизод приходит с 0 мс (только счёт CRITICAL). Одна нить ([update]/[close]
 * синхронизированы для закрытия сессии с другой нити).
 */
class CriticalTracker(private val onEpisode: (Long) -> Unit) {
    var count = 0
        private set
    private var open = false
    private var ms = 0L
    private var lastMs = Long.MIN_VALUE
    private var lastLimiting = false

    @Synchronized
    fun update(nowMs: Long, critical: Boolean, limiting: Boolean) {
        if (open && lastLimiting && lastMs != Long.MIN_VALUE) ms += maxOf(nowMs - lastMs, 0L)
        lastMs = nowMs
        lastLimiting = limiting
        if (critical && !open) {
            open = true
            count++
            ms = 0
        } else if (!critical && open) {
            emit()
        }
    }

    @Synchronized
    fun close(nowMs: Long) {
        if (!open) return
        if (lastLimiting && lastMs != Long.MIN_VALUE) ms += maxOf(nowMs - lastMs, 0L)
        emit()
    }

    private fun emit() {
        open = false
        onEpisode(ms)
        ms = 0
    }
}
