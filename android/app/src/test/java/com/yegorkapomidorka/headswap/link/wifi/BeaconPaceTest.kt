package com.yegorkapomidorka.headswap.link.wifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BeaconPaceTest {
    @Test fun fullSpeedUntilTheThreshold() {
        assertFalse(BeaconPace.slow(BeaconPace.SLOW_AFTER_MS - 1))
        assertEquals(2_000L, BeaconPace.intervalMs(2_000L, slow = false))
    }

    @Test fun slowerAfterwards() {
        assertTrue(BeaconPace.slow(BeaconPace.SLOW_AFTER_MS))
        assertEquals(6_000L, BeaconPace.intervalMs(2_000L, slow = true))
        assertEquals(36_000L, BeaconPace.sweepMs(12_000L, slow = true))
    }

    @Test fun countsFromTheStartOfTheWaitNotTheRound() {
        // 01 R7: круг ожидания 10 мин перезапускается, пока машина рядом; маяк каждого круга новый
        val waitSince = 1_000_000L
        val roundStart = waitSince + 3 * 10 * 60_000L      // четвёртый круг
        assertTrue(BeaconPace.slowAt(roundStart + 1_000L, waitSince))
        assertFalse(BeaconPace.slowAt(waitSince + BeaconPace.SLOW_AFTER_MS - 1, waitSince))
        // порог - бюджет удержания процессора, и он длиннее круга: иначе снова «никогда»
        assertEquals(WaitWake.BUDGET_MS, BeaconPace.SLOW_AFTER_MS)
        assertTrue(BeaconPace.SLOW_AFTER_MS > 10 * 60_000L)
    }
}
