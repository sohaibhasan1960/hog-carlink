package com.yegorkapomidorka.headswap.link.car

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiScanFreshTest {
    @Test fun recentScanCounts() = assertTrue(WifiScan.fresh(tsUs = 100_000_000L, nowUs = 130_000_000L, maxAgeMs = WifiScan.CAR_SCAN_MAX_AGE_MS))

    @Test fun oldScanIsIgnored() = assertFalse(WifiScan.fresh(tsUs = 100_000_000L, nowUs = 100_000_000L + 3 * 60_000_000L, maxAgeMs = WifiScan.CAR_SCAN_MAX_AGE_MS))

    @Test fun missingTimestampIsIgnored() = assertFalse(WifiScan.fresh(tsUs = 0L, nowUs = 1_000L, maxAgeMs = WifiScan.CAR_SCAN_MAX_AGE_MS))
}
