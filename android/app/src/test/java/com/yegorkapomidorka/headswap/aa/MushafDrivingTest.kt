package com.yegorkapomidorka.headswap.aa

import com.yegorkapomidorka.headswap.link.diag.WLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** HOG: 06 R4 (подпись «للراكب»), R5 (меньше касаний на ходу, GPS пополам), R6 (15 с непрерывной стоянки), R2 (строки сводки). */
class MushafDrivingTest {
    private var now = 1_000_000L
    private val wl = CopyOnWriteArrayList<String>()
    private val motion = CopyOnWriteArrayList<Boolean>()
    private var labels = 0
    private val gps = CopyOnWriteArrayList<Boolean>()

    @Before fun hooks() {
        WLog.sink = { wl.add(it) }
        WLog.clock = { 0L }
        MushafController.labelSink = { labels++ }
        MushafController.motionSink = { motion.add(it) }
    }

    @After fun unhook() {
        WLog.sink = {}
        MushafController.labelSink = null
        MushafController.motionSink = null
    }

    private fun core(link: SplitLink = SplitLink()): AaBridgeCore {
        val c = AaBridgeCore({ _, _ -> }, { now })
        c.transcodeEnabled = true
        c.attach(link)
        c.peer = FakePeer()
        c.mushafScene = { _, _, _ -> }
        c.mushafFrame = { _, _ -> null }
        c.mushafSplitAllowed = { true }
        c.mushafWhileDriving = { true }
        c.gpsNeeded = { gps.add(it) }
        c.onCarlifeStart()
        return c
    }

    private fun tickFor(c: AaBridgeCore, ms: Long, kmh: Float?) {
        var left = ms
        while (left > 0) {
            val step = minOf(500L, left)
            now += step
            left -= step
            if (kmh != null) c.onPhoneSpeed(kmh)
            c.tick()
        }
    }

    private fun peek(c: AaBridgeCore) {
        c.onCarlifeTouch(0, 1000, 200)
        c.onCarlifeTouch(1, 1000, 200)
    }

    @Test
    fun peekReturnNeedsFifteenSecondsWithoutAnyMovingPoint() {
        val c = core()
        c.onPhoneSpeed(0f)
        c.enterMushaf()
        peek(c)
        tickFor(c, 16_000, 0f)
        assertTrue(c.mushafOn)                                  // 15 с стоянки и без касаний - вернулся
        peek(c)
        tickFor(c, 10_000, 0f)
        c.onPhoneSpeed(5f)                                      // точка >= 4 км/ч между тиками
        c.onPhoneSpeed(0f)
        tickFor(c, 10_000, 0f)
        assertFalse(c.mushafOn)                                 // отсчёт начат заново
        tickFor(c, 6_000, 0f)
        assertTrue(c.mushafOn)
    }

    @Test
    fun peekDoesNotReturnAfterFiveSecondsAnyMore() {
        val c = core()
        c.onPhoneSpeed(0f)
        c.enterMushaf()
        peek(c)
        tickFor(c, 14_000, 0f)
        assertFalse(c.mushafOn)
        assertEquals(15_000L, AaBridgeCore.MAP_PEEK_PARK_MS)
    }

    @Test
    fun gpsRunsWhileSplitIsOpenEvenForPassenger() {
        val c = core()
        c.onPhoneSpeed(40f)
        c.enterMushaf()
        assertEquals(listOf(true), gps.toList())
        c.exitMushaf("кнопка «خروج»")
        assertEquals(listOf(true, false), gps.toList())
    }

    @Test
    fun restrictedWhileMovingOrWithoutSpeed() {
        val c = core()
        c.onPhoneSpeed(40f)
        c.enterMushaf()
        assertEquals(listOf(true), motion.toList())             // на ходу
        tickFor(c, 1_000, 0f)
        assertEquals(false, motion.last())                      // стоим - все касания
        tickFor(c, 1_000, 5f)
        assertEquals(false, motion.last())                      // между порогами - как было
        tickFor(c, 1_000, 7f)
        assertEquals(true, motion.last())
        tickFor(c, 1_000, 0f)
        tickFor(c, AaBridgeCore.SPEED_FRESH_MS + 1_000, null)   // точек нет - как на ходу
        assertEquals(true, motion.last())
        assertTrue(c.mushafSplit)                               // мусхаф при этом остаётся (режим пассажира)
    }

    @Test
    fun fullScreenReturnNeedsFifteenSecondsOfContinuousStop() {
        val link = FakeLink()
        val c = AaBridgeCore({ _, _ -> }, { now }).also { it.attach(link) }
        c.mushafScene = { _, _, _ -> }
        c.onCarlifeStart()
        c.onPhoneSpeed(0f)
        c.enterMushaf()
        assertFalse(c.mushafSplit)
        c.onPhoneSpeed(20f)
        assertFalse(c.mushafOn)
        tickFor(c, 10_000, 0f)
        c.onPhoneSpeed(5f)                                      // светофор: тронулись и встали
        tickFor(c, 10_000, 0f)
        assertFalse(c.mushafOn)                                 // 3 с давно прошли - а мусхаф не вернулся
        tickFor(c, 6_000, 0f)
        assertTrue(c.mushafOn)
    }

    @Test
    fun idrWaitExcludesFullScreenMushaf() {
        val sps = Golden.hex("00000001 67 42c01f da0140")
        val pps = Golden.hex("00000001 68 ce3c80")
        val idr = Golden.hex("00000001 65") + ByteArray(100) { (it + 1).toByte() }
        val p = Golden.hex("00000001 41") + ByteArray(30) { 0x22 }
        val c = AaBridgeCore({ _, _ -> }, { now }).also { it.attach(FakeLink()) }
        c.peer = FakePeer()
        c.mushafScene = { _, _, _ -> }
        c.onCarlifeStart()
        c.onCodecConfig(sps + pps)
        c.onFrame(sps + pps + idr, 1)
        c.onPhoneSpeed(0f)
        c.tick()
        assertTrue(c.enterMushaf() == null && !c.mushafSplit)
        var pts = 2L
        repeat(100) { now += 500; c.onPhoneSpeed(0f); c.onFrame(p, pts++); c.tick() }   // 50 с мусхафа на весь экран
        c.exitMushaf("кнопка «خروج»")
        c.onFrame(sps + pps + idr, pts++)
        repeat(30) { now += 500; c.onFrame(p, pts++); c.tick() }
        val line = wl.first { it.startsWith("WL trip video ") }
        val wait = Regex("""idrWaitMs=(\d+)""").find(line)!!.groupValues[1].toLong()
        assertTrue(line, wait <= 2_000)                         // было ~50 000: мусхаф считался ожиданием IDR
    }

    @Test
    fun callIsNotAThermalLevelForOwnIdr() {
        // CarLifeSession.applyThermal передаёт мосту levelFor(статус, headroom) без звонка (ADR 0043, ревью G1 п. 4)
        val t = ThermalThrottle()
        assertEquals(ThermalLevel.NORMAL, t.levelFor(0, Float.NaN))
        assertEquals(ThermalLevel.HOT, t.levelFor(0, Float.NaN, inCall = true))
    }

    @Test
    fun onlyPlayPauseAndExitWhileMoving() {
        val m = com.yegorkapomidorka.headswap.quran.CarMushaf
        assertEquals(listOf(1, 4), (0..4).filter { m.buttonAllowed(it, moving = true) })
        assertEquals(listOf(0, 1, 2, 3, 4), (0..4).filter { m.buttonAllowed(it, moving = false) })
    }

    @Test
    fun passengerLabelOncePerSession() {
        val link = SplitLink()
        val c = core(link)
        c.onPhoneSpeed(0f)
        c.enterMushaf()
        assertEquals(1, labels)
        peek(c)
        tickFor(c, 16_000, 0f)
        assertTrue(c.mushafOn)
        c.exitMushaf("кнопка «خروج»")
        c.enterMushaf()
        assertEquals(1, labels)                                 // в той же сессии - больше нет
        c.attach(link)
        c.onCarlifeStart()
        c.onPhoneSpeed(0f)
        c.enterMushaf()
        assertEquals(2, labels)
    }

    @Test
    fun tripLinesForMushaf() {
        val c = core()
        c.onPhoneSpeed(0f)
        c.enterMushaf()
        peek(c)
        tickFor(c, 16_000, 0f)
        tickFor(c, 60_000, 0f)
        val trip = wl.filter { it.startsWith("WL trip ") }
        assertTrue(trip.any { it.startsWith("WL trip mushaf ev=open mode=split auto=0") })
        assertTrue(trip.any { it.startsWith("WL trip mushaf ev=peek") })
        assertTrue(trip.any { it.startsWith("WL trip mushaf ev=close why=peek") })
        assertTrue(trip.any { it.startsWith("WL trip mushaf ev=return src=gps") })
        val min = trip.first { it.startsWith("WL trip mushaf-min ") }
        assertTrue(min, Regex("""splitMs=\d+ fullMs=0 peekMs=\d+ nospeedMs=0 gpsAgeMaxMs=\d+ fastInSplit=0""").containsMatchIn(min))
        assertFalse(trip.any { Regex("""\d+\.\d{3,}""").containsMatchIn(it) })   // без координат
    }
}
