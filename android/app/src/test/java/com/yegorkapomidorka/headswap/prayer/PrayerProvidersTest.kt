package com.yegorkapomidorka.headswap.prayer

import org.junit.Assert.assertEquals
import org.junit.Test

class PrayerProvidersTest {
    @Test fun networkIsEnoughGpsStaysAsleep() =
        assertEquals(listOf("fused", "network"), PrayerLocation.providersFor(listOf("fused", "network", "gps"), fine = true))

    @Test fun gpsOnlyWhenNothingElse() =
        assertEquals(listOf("gps"), PrayerLocation.providersFor(listOf("gps"), fine = true))

    @Test fun gpsNeedsFinePermission() =
        assertEquals(emptyList<String>(), PrayerLocation.providersFor(listOf("gps"), fine = false))
}
