package com.yegorkapomidorka.headswap.support

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageSeenTest {
    @Test
    fun oncePerDayOnlyWhenSignedIn() {
        assertTrue(UsageSeen.due("2026-12-09", "", "a@b.c"))
        assertTrue(UsageSeen.due("2026-12-10", "2026-12-09", "a@b.c"))
        assertFalse(UsageSeen.due("2026-12-09", "2026-12-09", "a@b.c"))
        assertFalse(UsageSeen.due("2026-12-09", "", ""))
    }

    // HOG G6 (07 R1 б): отказ правил считается, сеть и 5xx - нет
    @Test
    fun onlyRulesRefusalCountsAsRejection() {
        assertTrue(UsageSeen.isRejection(400))
        assertTrue(UsageSeen.isRejection(403))
        assertFalse(UsageSeen.isRejection(500))
        assertFalse(UsageSeen.isRejection(429))
    }
}
