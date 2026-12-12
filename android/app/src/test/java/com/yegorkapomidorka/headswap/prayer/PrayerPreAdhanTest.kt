package com.yegorkapomidorka.headswap.prayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 04 R6: отсчёт в названии вкладки «مواقيت» - только в окне напоминания перед азаном. */
class PrayerPreAdhanTest {
    private val min = PrayerPlan.MIN

    private fun st(phase: PrayerIndicator.Phase, remainMin: Long) =
        PrayerIndicator.State(phase, Prayer.ASR, false, 0L, 0L, remainMin * min, remainMin * min)

    @Test fun insideWindowOnly() {
        assertTrue(PrayerIndicator.countdownInTab(st(PrayerIndicator.Phase.NEXT, 10), 10))
        assertTrue(PrayerIndicator.countdownInTab(st(PrayerIndicator.Phase.SOON, 1), 10))
        assertFalse(PrayerIndicator.countdownInTab(st(PrayerIndicator.Phase.NEXT, 11), 10))
    }

    @Test fun offWhenReminderOffOrIqama() {
        assertFalse(PrayerIndicator.countdownInTab(st(PrayerIndicator.Phase.NEXT, 3), 0))
        assertFalse(PrayerIndicator.countdownInTab(st(PrayerIndicator.Phase.IQAMA, 3), 10))
    }
}
