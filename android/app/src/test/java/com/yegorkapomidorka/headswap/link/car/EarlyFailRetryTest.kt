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

    @Test fun carTagHidesTheNetworkName() {
        val tag = CarNetPolicy.carTag("My Car 123")
        org.junit.Assert.assertEquals(4, tag.length)
        org.junit.Assert.assertEquals(tag, CarNetPolicy.carTag("My Car 123"))
        org.junit.Assert.assertNotEquals(tag, CarNetPolicy.carTag("Other Car"))
        org.junit.Assert.assertEquals("bg-refused", CarNetPolicy.missKind(true))
        org.junit.Assert.assertEquals("not-found", CarNetPolicy.missKind(false))
    }

    /** ADR 0092: «экран машины не включил Wi-Fi» - только машина рядом и сеть не нашлась за весь запрос. */
    @Test fun carWifiDownOnlyWhenCarNearAndNetworkNotFound() {
        org.junit.Assert.assertTrue(CarNetPolicy.carWifiDown(instant = false, reason = "no-network", carNear = true))
        org.junit.Assert.assertFalse(CarNetPolicy.carWifiDown(instant = true, reason = "no-network", carNear = true))
        org.junit.Assert.assertFalse(CarNetPolicy.carWifiDown(instant = false, reason = "no-network", carNear = false))
        org.junit.Assert.assertFalse(CarNetPolicy.carWifiDown(instant = false, reason = "error:spec", carNear = true))
    }
}
