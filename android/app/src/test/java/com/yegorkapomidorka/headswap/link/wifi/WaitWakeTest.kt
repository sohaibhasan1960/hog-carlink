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
}
