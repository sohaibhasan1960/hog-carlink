package com.yegorkapomidorka.headswap.link.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EarlyFailRetryTest {
    @Test fun retriesBackOffThenGiveUp() {
        assertEquals(5_000L, CarNetPolicy.earlyFailRetryMs(0))
        assertEquals(15_000L, CarNetPolicy.earlyFailRetryMs(1))
        assertEquals(30_000L, CarNetPolicy.earlyFailRetryMs(2))
        assertNull(CarNetPolicy.earlyFailRetryMs(3))
    }

    @Test fun instantRefusalsHaveTheirOwnLimit() {
        org.junit.Assert.assertTrue(CarNetPolicy.instantRetryLeft(instant = false, instantDone = 999))
        org.junit.Assert.assertTrue(CarNetPolicy.instantRetryLeft(instant = true, instantDone = 0))
        org.junit.Assert.assertFalse(CarNetPolicy.instantRetryLeft(instant = true, instantDone = CarNetPolicy.INSTANT_RETRY_MAX))
    }

    @Test fun wifiDirectMarkIsForgottenAfterTwoMisses() {
        org.junit.Assert.assertFalse(CarNetPolicy.forgetWifiDirect(1))
        org.junit.Assert.assertTrue(CarNetPolicy.forgetWifiDirect(2))
    }
}
