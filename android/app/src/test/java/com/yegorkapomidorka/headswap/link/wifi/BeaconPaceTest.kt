package com.yegorkapomidorka.headswap.link.wifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BeaconPaceTest {
    @Test fun fullSpeedFirstTenMinutes() {
        assertFalse(BeaconPace.slow(BeaconPace.SLOW_AFTER_MS - 1))
        assertEquals(2_000L, BeaconPace.intervalMs(2_000L, slow = false))
    }

    @Test fun slowerAfterwards() {
        assertTrue(BeaconPace.slow(BeaconPace.SLOW_AFTER_MS))
        assertEquals(6_000L, BeaconPace.intervalMs(2_000L, slow = true))
        assertEquals(36_000L, BeaconPace.sweepMs(12_000L, slow = true))
    }
}
