package com.yegorkapomidorka.headswap.prayer

import com.yegorkapomidorka.headswap.prayer.PrayerPlayer.What
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrayerResumeTest {
    @Test fun adhanIqamaAndAdhkarInterruptLongContent() {
        for (i in listOf(What.ADHAN, What.TEST_ADHAN, What.IQAMA, What.MORNING, What.EVENING))
            for (p in listOf(What.QURAN, What.HIFZ, What.BOOK)) assertTrue("$i over $p", PrayerResume.interrupts(i, p))
    }

    @Test fun nothingToResumeWhenSilentOrShort() {
        assertFalse(PrayerResume.interrupts(What.ADHAN, null))
        assertFalse(PrayerResume.interrupts(What.IQAMA, What.ADHAN))
        assertFalse(PrayerResume.interrupts(What.ADHAN, What.MORNING))
    }

    @Test fun driverStartingNewContentIsNotAnInterruption() {
        assertFalse(PrayerResume.interrupts(What.QURAN, What.HIFZ))
        assertFalse(PrayerResume.interrupts(What.HIFZ, What.QURAN))
        assertFalse(PrayerResume.interrupts(What.DHIKR, What.QURAN))
    }

    @Test fun iqamaDuringAdhanKeepsTheSurah() {
        val surah = PrayerResume.Target(What.QURAN, surah = 18, posMs = 90_000)
        // азан прервал суру
        val afterAdhan = PrayerResume.remember(What.ADHAN, surah, null)
        assertEquals(surah, afterAdhan)
        // икама прервала азан (не долгое) - сура остаётся целью
        assertEquals(surah, PrayerResume.remember(What.IQAMA, null, afterAdhan))
    }

    @Test fun newLongContentDropsThePendingResume() {
        val surah = PrayerResume.Target(What.QURAN, surah = 18)
        assertNull(PrayerResume.remember(What.HIFZ, null, surah))
    }

    @Test fun pagesDoneCountsForwardOnly() {
        assertEquals(1, PrayerResume.pagesDone(300, 301))
        assertEquals(2, PrayerResume.pagesDone(300, 302))
        assertEquals(0, PrayerResume.pagesDone(301, 301))
        assertEquals(0, PrayerResume.pagesDone(302, 301))
        assertEquals(1, PrayerResume.pagesDone(604, 605))   // последняя страница дослушана
    }

    @Test fun khatmRestartsThePlanFromPageOne() {
        assertTrue(PrayerResume.khatm(604))
        assertEquals(1, PrayerResume.nextPlanPage(604))
    }

    @Test fun normalPagesMoveForward() {
        assertFalse(PrayerResume.khatm(603))
        assertEquals(604, PrayerResume.nextPlanPage(603))
        assertEquals(301, PrayerResume.nextPlanPage(300))
    }

    @Test fun streamErrorRetriesTwiceThenStops() {
        org.junit.Assert.assertEquals(3_000L, PrayerResume.streamRetryMs(0))
        org.junit.Assert.assertEquals(10_000L, PrayerResume.streamRetryMs(1))
        org.junit.Assert.assertNull(PrayerResume.streamRetryMs(2))
    }

    // 05 R1: «Играть» после полной остановки - последний долгий звук, иначе азкары (null)
    @Test fun playAfterStopResumesLastLongAudio() {
        org.junit.Assert.assertEquals(PrayerPlayer.What.HIFZ, PrayerResume.onPlayAfterStop("HIFZ", 0, false))
        org.junit.Assert.assertEquals(PrayerPlayer.What.QURAN, PrayerResume.onPlayAfterStop("QURAN", 18, false))
        org.junit.Assert.assertEquals(PrayerPlayer.What.BOOK, PrayerResume.onPlayAfterStop("BOOK", 18, true))
    }

    @Test fun playAfterStopFallsBackToAdhkar() {
        org.junit.Assert.assertNull(PrayerResume.onPlayAfterStop("", 18, true))
        org.junit.Assert.assertNull(PrayerResume.onPlayAfterStop("QURAN", 0, false))      // суры не было
        org.junit.Assert.assertNull(PrayerResume.onPlayAfterStop("BOOK", 18, false))      // книгу удалили
    }

    // 05 R3: автопродолжение при подключении выключено по умолчанию
    @Test fun autoResumeIsOffByDefault() = org.junit.Assert.assertFalse(QuranPrefs.AUTO_RESUME_DEFAULT)

    // 05 R5: корень AA - не больше 4 вкладок и не больше подсказки
    @Test fun rootTabsLimit() {
        org.junit.Assert.assertEquals(4, RootTree.limit(0))
        org.junit.Assert.assertEquals(4, RootTree.limit(10))
        org.junit.Assert.assertEquals(3, RootTree.limit(3))
    }
}
