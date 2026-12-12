package com.yegorkapomidorka.headswap.aa

import com.yegorkapomidorka.headswap.Handshake
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalThrottleTest {
    private val nan = Float.NaN

    @Test
    fun coolPhoneIsNotThrottled() {
        val t = ThermalThrottle()
        assertNull(t.update(0, 0, nan))
        assertNull(t.update(1000, 1, 0.5f))     // LIGHT и запас по прогнозу: без разгрузки
        assertEquals(ThermalLevel.NORMAL, t.level)
        assertEquals(30, t.capFps(30))
        assertEquals(4_000_000, t.capBitrate(4_000_000))
    }

    @Test
    fun moderateAndSevereStepDownImmediately() {
        val t = ThermalThrottle()
        assertEquals(ThermalLevel.WARM, t.update(0, ThermalThrottle.STATUS_MODERATE, nan))
        assertEquals(20, t.capFps(30))
        assertEquals(15, t.capFps(15))          // ниже потолка - как есть
        assertEquals(3_000_000, t.capBitrate(4_000_000))
        assertEquals(ThermalLevel.HOT, t.update(1000, ThermalThrottle.STATUS_SEVERE, nan))
        assertEquals(15, t.capFps(30))
        assertEquals(2_000_000, t.capBitrate(4_000_000))
        assertEquals(ThermalLevel.HOT, t.levelFor(6, nan))
    }

    @Test
    fun phoneCallIsHotAndRelaxesAfterIt() {
        val t = ThermalThrottle(relaxMs = 1000)
        assertNull(t.update(0, 0, nan, inCall = false))
        assertEquals(ThermalLevel.HOT, t.update(1000, 0, nan, inCall = true))
        assertEquals(15, t.capFps(30))
        assertEquals(2_000_000, t.capBitrate(4_000_000))
        assertNull(t.update(2000, 0, nan, inCall = true))
        assertNull(t.update(3000, 0, nan, inCall = false))      // звонок кончился: вверх только после relaxMs
        assertEquals(ThermalLevel.WARM, t.update(4000, 0, nan, inCall = false))
        assertEquals(ThermalLevel.NORMAL, t.update(5000, 0, nan, inCall = false))
        assertEquals(ThermalLevel.HOT, t.levelFor(0, nan, inCall = true))
        assertEquals(ThermalLevel.NORMAL, t.levelFor(0, nan))
    }

    @Test
    fun overloadIsWarmButCallAndSevereWin() {
        val t = ThermalThrottle(relaxMs = 1000)
        assertEquals(ThermalLevel.WARM, t.update(0, 0, nan, overloaded = true))
        assertEquals(20, t.capFps(30))
        assertEquals(ThermalLevel.HOT, t.update(1000, 0, nan, inCall = true, overloaded = true))
        assertEquals(ThermalLevel.HOT, t.levelFor(ThermalThrottle.STATUS_SEVERE, nan, overloaded = true))
        assertEquals(ThermalLevel.WARM, t.levelFor(0, nan, overloaded = true))
    }

    @Test
    fun headroomForecastThrottlesBeforeModerate() {
        val t = ThermalThrottle()
        assertEquals(ThermalLevel.WARM, t.update(0, 1, 0.9f))
    }

    @Test
    fun relaxesOneStepAfterQuietPeriod() {
        val t = ThermalThrottle(relaxMs = 60_000)
        t.update(0, ThermalThrottle.STATUS_SEVERE, nan)
        assertNull(t.update(1_000, 0, nan))
        assertNull(t.update(60_000, 0, nan))
        assertEquals(ThermalLevel.WARM, t.update(61_000, 0, nan))
        // до NORMAL снова ждать полный период
        assertNull(t.update(100_000, 0, nan))
        assertEquals(ThermalLevel.NORMAL, t.update(121_000, 0, nan))
        assertEquals(ThermalLevel.HOT, t.maxLevel)
    }

    @Test
    fun bounceResetsRelaxTimer() {
        val t = ThermalThrottle(relaxMs = 60_000)
        t.update(0, ThermalThrottle.STATUS_MODERATE, nan)
        t.update(1_000, 0, nan)
        t.update(30_000, ThermalThrottle.STATUS_MODERATE, nan)     // снова тёплый: отсчёт заново
        assertNull(t.update(31_000, 0, nan))
        assertNull(t.update(90_000, 0, nan))
        assertEquals(ThermalLevel.NORMAL, t.update(91_000, 0, nan))
    }

    @Test
    fun countsThrottledTime() {
        val t = ThermalThrottle()
        t.update(0, 0, nan)
        t.update(1_000, ThermalThrottle.STATUS_MODERATE, nan)
        t.update(6_000, ThermalThrottle.STATUS_MODERATE, nan)
        assertEquals(5_000, t.throttledMs)
    }

    @Test
    fun bitratePolicyThermalCapCutsAndReleases() {
        val p = BitratePolicy(4_000_000)
        assertTrue(p.setThermalCap(2_000_000))
        assertEquals(2_000_000, p.current)
        // спокойная очередь: выше теплового потолка не поднимается
        var now = 0L
        repeat(60) {
            p.update(now, 0.0, 500_000.0)
            now += 1000
        }
        assertEquals(2_000_000, p.current)
        // остыл: потолок снят, подъём обычными ступенями до потолка режима
        assertFalse(p.setThermalCap(Int.MAX_VALUE))
        repeat(120) {
            p.update(now, 0.0, 500_000.0)
            now += 1000
        }
        assertEquals(4_000_000, p.current)
    }

    @Test
    fun pioneerCeilingHoldsWithThermalCap() {
        // Pioneer RM56E8B (h277): потолок 800 кбит/с (= пол) под флагом ГУ, режим просит 4 Мбит/с; нагрев берётся от уже сниженного потолка
        val ceiling = AaBridgeCore.PIONEER_RM56_CEILING_BPS
        val p = BitratePolicy(4_000_000)
        val t = ThermalThrottle()
        assertTrue(p.lowerCeiling(ceiling))
        assertEquals(ceiling, p.current)
        // спокойная очередь: выше потолка ГУ не поднимается
        var now = 0L
        repeat(120) {
            p.update(now, 0.0, 2_000_000.0)
            now += 1000
            assertTrue(p.current <= ceiling)
        }
        assertEquals(ceiling, p.current)
        // нагрев HOT (×0.5 от потолка ГУ, не ниже пола) режет сильнее, остывание возвращает к потолку ГУ, но не выше
        t.update(0, ThermalThrottle.STATUS_SEVERE, nan)
        p.setThermalCap(t.capBitrate(p.ceilingBps))      // потолок ГУ уже равен полу: резать некуда, current не меняется
        assertEquals(BitratePolicy.FLOOR_BPS, p.current)
        p.setThermalCap(Int.MAX_VALUE)
        repeat(300) {
            p.update(now, 0.0, 2_000_000.0)
            now += 1000
            assertTrue(p.current <= ceiling)
        }
        assertEquals(ceiling, p.current)
        // потолок ГУ приходит позже теплового (флаг после замера нагрева): итог всё равно min
        val q = BitratePolicy(4_000_000)
        q.setThermalCap(3_000_000)
        assertTrue(q.lowerCeiling(ceiling))
        assertEquals(ceiling, q.current)
        repeat(120) {
            q.update(now, 0.0, 2_000_000.0)
            now += 1000
        }
        assertEquals(ceiling, q.current)
    }

    @Test
    fun pioneerFpsCapCombinesWithThermalViaMin() {
        val cap = AaBridgeCore.PIONEER_RM56_MAX_FPS
        val t = ThermalThrottle()
        assertEquals(10, t.capFps(Handshake.capFps(30, cap)))
        t.update(0, ThermalThrottle.STATUS_MODERATE, nan)      // WARM: 20, потолок ГУ 10 остаётся
        assertEquals(10, t.capFps(Handshake.capFps(30, cap)))
        assertEquals(8, t.capFps(Handshake.capFps(8, cap)))
        t.update(1_000, ThermalThrottle.STATUS_SEVERE, nan)    // HOT: 15, потолок ГУ 10
        assertEquals(10, t.capFps(Handshake.capFps(30, cap)))
        assertEquals(15, t.capFps(30))
    }

    @Test
    fun bitratePolicyThermalCapNotBelowFloor() {
        val p = BitratePolicy(4_000_000)
        p.setThermalCap(100_000)
        assertEquals(BitratePolicy.FLOOR_BPS, p.current)
    }

    @Test
    fun forecastAtSevereIsHotEvenWhenStatusStaysLow() {
        val t = ThermalThrottle()
        assertEquals(ThermalLevel.WARM, t.levelFor(0, 0.9f))
        assertEquals(ThermalLevel.HOT, t.levelFor(0, 1.0f))
        assertEquals(ThermalLevel.NORMAL, t.levelFor(0, Float.NaN))
    }

    @Test
    fun criticalAndAboveForcePassthrough() {
        assertEquals(false, ThermalThrottle.mustPassthrough(3))
        assertEquals(true, ThermalThrottle.mustPassthrough(4))
        assertEquals(true, ThermalThrottle.mustPassthrough(6))
    }
    // ---------------- 02 R7: батарея ----------------

    @Test
    fun batteryGuardWarmAt40HotAt42WithOneDegreeHysteresis() {
        var b = ThermalLevel.NORMAL
        fun at(c: Float): ThermalLevel { b = ThermalThrottle.batteryLevelFor(c, b); return b }
        assertEquals(ThermalLevel.NORMAL, at(39.9f))
        assertEquals(ThermalLevel.WARM, at(40.0f))
        assertEquals(ThermalLevel.WARM, at(39.0f))     // гистерезис: WARM держится до < 39
        assertEquals(ThermalLevel.NORMAL, at(38.9f))
        assertEquals(ThermalLevel.WARM, at(41.9f))
        assertEquals(ThermalLevel.HOT, at(42.0f))
        assertEquals(ThermalLevel.HOT, at(41.0f))      // HOT держится до < 41
        assertEquals(ThermalLevel.WARM, at(40.9f))
        assertEquals(ThermalLevel.NORMAL, at(Float.NaN))
    }

    @Test
    fun batteryTemperatureThrottlesAsThermal() {
        val t = ThermalThrottle(relaxMs = 1000)
        assertNull(t.update(0, 0, nan, batteryC = 38f))           // 12-11: 38 °C - без разгрузки
        assertEquals(ThermalLevel.WARM, t.update(1000, 0, nan, batteryC = 40.2f))
        assertEquals(ThrottleCause.THERMAL, t.cause)
        assertEquals(ThermalLevel.HOT, t.update(2000, 0, nan, batteryC = 42.1f))
        assertNull(t.update(3000, 0, nan, batteryC = 41.5f))       // ниже 42, но выше 41: HOT
        assertEquals(ThermalLevel.HOT, t.batteryLevel)
    }

    // ---------------- 02 R8: причина разгрузки ----------------

    private class Episodes {
        val list = ArrayList<ThrottleEpisode>()
        val sink: (ThrottleEpisode) -> Unit = { list.add(it) }
    }

    /** Поездка 12-11: два звонка (198 с и 26 с), нагрев ниже порогов. Вся разгрузка, хвосты остывания тоже, - call. */
    @Test
    fun trip1211CallsAreCallNotThermal() {
        val e = Episodes()
        val t = ThermalThrottle(onEpisode = e.sink)
        var now = 0L
        fun run(sec: Int, call: Boolean) = repeat(sec) {
            t.update(now, 1, 0.83f, inCall = call, batteryC = 38f)
            now += 1000
        }
        run(60, false)
        run(198, true)
        run(300, false)
        run(26, true)
        run(300, false)
        assertEquals(ThermalLevel.NORMAL, t.level)
        assertEquals(0, t.throttledMs(ThrottleCause.THERMAL))
        assertEquals(0, t.throttledMs(ThrottleCause.LOAD))
        // звонок + хвост 60 с HOT->WARM + 60 с WARM->NORMAL на каждый: 318 + 146 = 464 с (лог: «разгрузка 465 с»)
        assertEquals(464_000, t.throttledMs(ThrottleCause.CALL))
        assertEquals(t.throttledMs, t.throttledMs(ThrottleCause.CALL))
        assertEquals(listOf(ThrottleCause.CALL, ThrottleCause.CALL), e.list.map { it.cause })
        assertEquals(listOf(318_000L, 146_000L), e.list.map { it.ms })
        assertEquals(ThermalLevel.HOT, e.list[0].level)
    }

    @Test
    fun heatDuringCallGoesToThermal() {
        val e = Episodes()
        val t = ThermalThrottle(relaxMs = 10_000, onEpisode = e.sink)
        t.update(0, 0, nan, inCall = true)
        assertEquals(ThrottleCause.CALL, t.cause)
        t.update(5_000, ThermalThrottle.STATUS_SEVERE, nan, inCall = true)   // жара держит HOT сама: thermal
        assertEquals(ThrottleCause.THERMAL, t.cause)
        assertEquals(1, e.list.size)
        assertEquals(ThrottleEpisode(ThrottleCause.CALL, ThermalLevel.HOT, 5_000), e.list[0])
        t.update(8_000, ThermalThrottle.STATUS_SEVERE, nan)
        assertEquals(3_000, t.throttledMs(ThrottleCause.THERMAL))
    }

    @Test
    fun overloadIsLoadAndPassthroughTimeIsNotApplied() {
        val e = Episodes()
        val t = ThermalThrottle(relaxMs = 1_000, onEpisode = e.sink)
        t.update(0, 0, nan, overloaded = true, applied = false)
        assertEquals(ThrottleCause.LOAD, t.cause)
        t.update(4_000, 0, nan, overloaded = true, applied = true)       // 4 с в passthrough: не применялось
        t.update(6_000, 0, nan, overloaded = false, applied = true)      // 2 с применено; дальше хвост
        t.update(7_000, 0, nan, applied = true)
        assertEquals(ThermalLevel.NORMAL, t.level)
        assertEquals(7_000, t.throttledMs(ThrottleCause.LOAD))
        assertEquals(3_000, t.appliedMs(ThrottleCause.LOAD))
        assertEquals(listOf(ThrottleEpisode(ThrottleCause.LOAD, ThermalLevel.WARM, 3_000)), e.list)
    }

    @Test
    fun episodeWithoutAppliedTimeIsNotReportedAndOpenEpisodeClosesAtSessionEnd() {
        val e = Episodes()
        val t = ThermalThrottle(onEpisode = e.sink)
        t.update(0, 0, nan, inCall = true, applied = false)
        t.update(5_000, 0, nan, inCall = true, applied = false)
        t.closeEpisode()
        assertTrue(e.list.isEmpty())
        t.update(6_000, 0, nan, inCall = true, applied = true)
        t.update(9_000, 0, nan, inCall = true, applied = true)
        t.closeEpisode()
        assertEquals(listOf(ThrottleEpisode(ThrottleCause.CALL, ThermalLevel.HOT, 3_000)), e.list)
    }
}
