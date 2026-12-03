package com.yegorkapomidorka.headswap.link.diag

import com.yegorkapomidorka.headswap.link.diag.TripLog.Cause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripLogTest {
    /** События WL из журнала поездки 26.11.2026 (ID.6): утро из дома, обрыв при выезде, дальше без обрывов. */
    private val log26Nov = """
        09:00:25.672 WL trigger car-near src=acl t=963427034
        09:00:25.682 WL trigger car-near src=cdm t=963427044
        09:00:25.776 WL trigger auto-start t=23
        09:01:00.000 AUDIO выходы: не событие WL
        09:01:50.535 WL link session transport=tcp6 t=52996
        09:01:53.978 WL hs first-video bytes=14191 t=56435
        09:12:32.918 WL link session-end transport=tcp6 aliveS=642 why="tcp6 TTS(9241): ошибка чтения: Software caused connection abort" t=695379
        09:12:33.750 WL trigger auto-off-armed ms=10000 t=696211
        09:12:43.799 WL trigger auto-off stopped=true t=9273
        09:24:56.785 WL trigger car-near src=cdm t=742259
        09:24:56.868 WL trigger auto-start t=25
        09:25:06.653 WL link session transport=tcp6 t=9810
        09:25:07.104 WL hs first-video bytes=14191 t=10261
        09:25:22.860 WL link session-end transport=tcp6 aliveS=16 why="tcp6 VIDEO(8240): ошибка чтения: Software caused connection abort" t=26017
        09:25:53.454 WL link session transport=tcp6 t=25507
        09:25:53.658 WL hs first-video bytes=14191 t=25712
        09:45:00.381 WL link session-end transport=tcp6 aliveS=1146 why="tcp6 VR(9242): ошибка чтения: Software caused connection abort" t=1172434
        09:45:00.751 WL trigger auto-off-armed ms=10000 t=1172801
        09:45:10.940 WL trigger auto-off stopped=true t=9000
    """.trimIndent()

    private fun ms(h: Int, m: Int, s: Int, milli: Int) = ((h * 60L + m) * 60 + s) * 1000 + milli

    @Test
    fun realTripFromHomeShowsTheDropOnLeaving() {
        val trips = TripLog.replay(log26Nov.lineSequence())
        assertEquals(2, trips.size)

        val first = trips[0]
        assertEquals(ms(9, 0, 25, 672), first.startMs)
        assertEquals(ms(9, 12, 43, 799), first.endMs)
        assertEquals(ms(9, 1, 50, 535) - ms(9, 0, 25, 672), first.firstLinkMs)
        assertEquals(1, first.sessions)
        assertTrue(first.video)
        // конец сессии перед автовыключением - конец поездки, а не обрыв
        assertTrue(first.drops.isEmpty())

        val second = trips[1]
        assertEquals(ms(9, 25, 6, 653) - ms(9, 24, 56, 785), second.firstLinkMs)
        assertEquals(2, second.sessions)
        assertEquals(1, second.drops.size)
        assertEquals(ms(9, 25, 53, 454) - ms(9, 25, 22, 860), second.drops[0].gapMs)
        assertEquals(Cause.NETWORK, second.drops[0].cause)
        assertEquals(
            (ms(9, 25, 22, 860) - ms(9, 25, 6, 653)) + (ms(9, 45, 0, 381) - ms(9, 25, 53, 454)),
            second.connectedMs,
        )
    }

    @Test
    fun tripWithoutAnyLinkIsReported() {
        val trips = TripLog.replay("""
            10:00:00.000 WL trigger car-near src=acl t=1
            10:20:00.000 WL trigger auto-off stopped=true t=2
        """.trimIndent().lineSequence())
        assertEquals(1, trips.size)
        assertNull(trips[0].firstLinkMs)
        assertEquals(0, trips[0].sessions)
        assertFalse(trips[0].video)
    }

    @Test
    fun silenceClosesATripWithoutAutoOff() {
        val log = TripLog()
        log.feed("WL trigger car-near src=acl t=1", 1_000)
        assertNull(log.feed("WL link session transport=tcp6 t=2", 2_000))
        log.feed("WL link session-end transport=tcp6 aliveS=1 why=x t=3", 3_000)
        assertNull(log.idle(3_000 + TripLog.IDLE_END_MS))
        val t = log.idle(3_001 + TripLog.IDLE_END_MS)!!
        assertEquals(3_000, t.endMs)
        assertFalse(log.active)
    }

    @Test
    fun midnightIsCrossed() {
        val trips = TripLog.replay("""
            23:59:50.000 WL trigger car-near src=acl t=1
            00:00:10.000 WL link session transport=tcp6 t=2
            00:10:10.000 WL trigger auto-off stopped=true t=3
        """.trimIndent().lineSequence())
        assertEquals(20_000L, trips.single().firstLinkMs)
        assertEquals(600_000L, trips.single().connectedMs)
    }

    @Test
    fun causesAreGrouped() {
        assertEquals(Cause.NETWORK, TripLog.cause("tcp6 VIDEO(8240): ошибка чтения: Software caused connection abort"))
        assertEquals(Cause.CABLE, TripLog.cause("физически отключён USB"))
        assertEquals(Cause.STOPPED, TripLog.cause("Стоп из уведомления"))
        assertEquals(Cause.OTHER, TripLog.cause("что-то новое"))
    }

    @Test
    fun bluetoothBlipDuringASessionDoesNotEndTheTrip() {
        val trips = TripLog.replay("""
            10:00:00.000 WL trigger car-near src=acl t=1
            10:00:10.000 WL link session transport=tcp6 t=2
            10:05:00.000 WL trigger auto-off session=true t=3
            10:05:05.000 WL link session-end transport=tcp6 aliveS=295 why="tcp6 CMD(7240): ошибка чтения: Software caused connection abort" t=4
            10:05:20.000 WL link session transport=tcp6 t=5
            10:20:00.000 WL trigger auto-off stopped=true t=6
        """.trimIndent().lineSequence())
        val t = trips.single()
        assertEquals(10_000L, t.firstLinkMs)
        assertEquals(2, t.sessions)
        assertEquals(15_000L, t.drops.single().gapMs)
    }
}
