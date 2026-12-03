package com.yegorkapomidorka.headswap.prayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrayerLocationMoveTest {
    @Test fun ammanToZarqaIsAboutTwentyKm() {
        val km = PrayerLocation.distanceKm(31.9539, 35.9106, 32.0728, 36.0880)
        assertEquals(21.0, km, 2.0)
    }

    @Test fun ammanToRiyadhIsFar() {
        val km = PrayerLocation.distanceKm(31.9539, 35.9106, 24.7136, 46.6753)
        assertEquals(1320.0, km, 40.0)
    }

    @Test fun samePlaceIsZero() = assertEquals(0.0, PrayerLocation.distanceKm(31.95, 35.91, 31.95, 35.91), 1e-6)

    @Test fun refreshOnlyWhenMovedOrNoPlace() {
        assertTrue(PrayerLocation.shouldRefresh(false, 0.0))
        assertFalse(PrayerLocation.shouldRefresh(true, 5.0))
        assertFalse(PrayerLocation.shouldRefresh(true, 20.0))
        assertTrue(PrayerLocation.shouldRefresh(true, 20.1))
    }
}
