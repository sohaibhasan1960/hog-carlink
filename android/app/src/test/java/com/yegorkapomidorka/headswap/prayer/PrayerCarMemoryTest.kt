package com.yegorkapomidorka.headswap.prayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrayerCarMemoryTest {
    private val now = 1_800_000_000_000L

    @Test fun recentCarMarkCountsAsInCar() = assertTrue(PrayerAlarms.carRemembered(now - 30 * 60_000L, now))

    @Test fun markOlderThanThreeHoursDoesNot() = assertFalse(PrayerAlarms.carRemembered(now - PrayerAlarms.CAR_MEMORY_MS - 1, now))

    @Test fun noMarkDoesNot() = assertFalse(PrayerAlarms.carRemembered(0L, now))

    @Test fun markFromTheFutureDoesNot() = assertFalse(PrayerAlarms.carRemembered(now + 60_000L, now))
}
