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

    /** HOG CarLink: температура батареи, °C (липкий ACTION_BATTERY_CHANGED); NaN - неизвестна. Только для журнала. */
    fun batteryTempC(): Float = Float.NaN

    object NONE : ThermalSource {
        override fun status() = 0
        override fun headroom() = Float.NaN
    }
}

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
class ThermalThrottle(private val relaxMs: Long = RELAX_MS) {
    /** Читается с любой нити ([capFps] из обработки FRAME_RATE_CHANGE и создания транскодера). */
    @Volatile var level = ThermalLevel.NORMAL
        private set

    /** Самая сильная ступень за сессию и время на ней/выше NORMAL - для резюме. */
    var maxLevel = ThermalLevel.NORMAL
        private set
    var throttledMs = 0L
        private set

    private var lowerSinceMs = NEVER
    private var lastMs = NEVER

    /**
     * Ступень по одному замеру, без гистерезиса. [inCall] - звонок: сразу HOT (15 fps, половина битрейта).
     * [overloaded] - телефон не успевает (декодер AA теряет кадры): не ниже WARM (20 fps, 0,75 битрейта).
     */
    fun levelFor(status: Int, headroom: Float, inCall: Boolean = false, overloaded: Boolean = false): ThermalLevel = when {
        inCall -> ThermalLevel.HOT
        status >= STATUS_SEVERE -> ThermalLevel.HOT
        !headroom.isNaN() && headroom >= HOT_HEADROOM -> ThermalLevel.HOT     // ADPF: прогноз 1.0 = SEVERE; часть телефонов статус не поднимает
        overloaded -> ThermalLevel.WARM
        status == STATUS_MODERATE -> ThermalLevel.WARM
        !headroom.isNaN() && headroom >= WARM_HEADROOM -> ThermalLevel.WARM
        else -> ThermalLevel.NORMAL
    }

    /** Очередной замер. Возвращает новую ступень, если она сменилась, иначе null. */
    fun update(nowMs: Long, status: Int, headroom: Float, inCall: Boolean = false, overloaded: Boolean = false): ThermalLevel? {
        if (lastMs != NEVER && level != ThermalLevel.NORMAL) throttledMs += maxOf(nowMs - lastMs, 0L)
        lastMs = nowMs
        val want = levelFor(status, headroom, inCall, overloaded)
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

        /** Прогноз на 10 с: столько от порога SEVERE - уже разгружаемся, не дожидаясь MODERATE. */
        const val WARM_HEADROOM = 0.85f
        const val HOT_HEADROOM = 1.0f
        const val RELAX_MS = 60_000L
        private const val NEVER = Long.MIN_VALUE
    }
}
