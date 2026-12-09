package com.yegorkapomidorka.headswap.link.wifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaitWakeTest {
    @Test
    fun holdsOnlyOnTheCarNetworkWithABeacon() {
        assertTrue(WaitWake.shouldHold(beacon = true, onCarNet = true))
        // домашний Wi-Fi или хотспот: ожидание может идти часами - процессор не держим
        assertFalse(WaitWake.shouldHold(beacon = true, onCarNet = false))
        // отладочный tcp6 без маяка
        assertFalse(WaitWake.shouldHold(beacon = false, onCarNet = true))
    }

    @Test
    fun timeoutIsOneRoundAtMostPlusAMargin() {
        assertEquals(10 * 60_000L + 5_000L, WaitWake.timeoutMs(10 * 60_000L))
        assertEquals(10 * 60_000L + 5_000L, WaitWake.timeoutMs(60 * 60_000L))
        assertEquals(30_000L + 5_000L, WaitWake.timeoutMs(30_000L))
        assertEquals(5_000L, WaitWake.timeoutMs(-1L))
    }

    @Test fun budgetCapsTotalHoldPerCarAppearance() {
        val b = WaitBudget(capMs = 20 * 60_000L, resetGapMs = 30 * 60_000L)
        var now = 0L
        assertEquals(20 * 60_000L, b.remaining(now))
        b.spent(10 * 60_000L, now + 10 * 60_000L); now += 10 * 60_000L
        assertEquals(10 * 60_000L, b.remaining(now))
        b.spent(10 * 60_000L, now + 10 * 60_000L); now += 10 * 60_000L
        assertEquals(0L, b.remaining(now))
        // машина всё ещё рядом: через 29 мин бюджет не вернулся
        assertEquals(0L, b.remaining(now + 29 * 60_000L))
        // уехала и вернулась: через 30 мин без удержания - полный
        assertEquals(20 * 60_000L, b.remaining(now + 30 * 60_000L))
    }

    @Test fun budgetResetsOnSessionAndIgnoresNegative() {
        val b = WaitBudget(capMs = 1_000L, resetGapMs = 10_000L)
        b.spent(-5L, 0L)
        assertEquals(1_000L, b.remaining(0L))
        b.spent(1_000L, 1_000L)
        assertEquals(0L, b.remaining(1_000L))
        b.reset()
        assertEquals(1_000L, b.remaining(1_000L))
    }
}
