package com.yegorkapomidorka.headswap.aa

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HOG: раскрытая из полосы карта возвращается в полосу только на стоянке и без касаний. */
class MapPeekReturnTest {
    private val never = Long.MIN_VALUE / 4
    private val now = 1_000_000L

    @Test fun drivingNeverReturns() {
        assertFalse(AaBridgeCore.mapPeekMayReturn(never, now - 60_000, now))
    }

    @Test fun parkedLongAndIdleReturns() {
        assertTrue(AaBridgeCore.mapPeekMayReturn(now - AaBridgeCore.MAP_PEEK_PARK_MS, now - AaBridgeCore.MAP_PEEK_IDLE_MS, now))
    }

    @Test fun justStoppedWaits() {
        assertFalse(AaBridgeCore.mapPeekMayReturn(now - AaBridgeCore.MAP_PEEK_PARK_MS + 1, now - 60_000, now))
    }

    @Test fun recentTouchWaits() {
        assertFalse(AaBridgeCore.mapPeekMayReturn(now - 60_000, now - AaBridgeCore.MAP_PEEK_IDLE_MS + 1, now))
    }
}
