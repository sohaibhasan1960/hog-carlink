package com.yegorkapomidorka.headswap.link.car

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferCarNetTest {
    @Test fun provenCarNetworkIsAwaitedFirst() =
        assertFalse(CarNetPolicy.staLanAllowed(carNetSet = true, carNetProven = true, waitedMs = 5_000))

    @Test fun homeWifiOpensAfterTheWait() =
        assertTrue(CarNetPolicy.staLanAllowed(carNetSet = true, carNetProven = true, waitedMs = CarNetPolicy.PREFER_CAR_NET_MS))

    @Test fun unprovenCarNetworkChangesNothing() =
        assertTrue(CarNetPolicy.staLanAllowed(carNetSet = true, carNetProven = false, waitedMs = 0))

    @Test fun noCarNetworkChangesNothing() =
        assertTrue(CarNetPolicy.staLanAllowed(carNetSet = false, carNetProven = false, waitedMs = 0))

    @Test fun noHoldWhenTheCarNetworkIsNotBeingRequested() =
        assertTrue(CarNetPolicy.staLanAllowed(carNetSet = true, carNetProven = true, waitedMs = 0, carNetRequested = false))
}
