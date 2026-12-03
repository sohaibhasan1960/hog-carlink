package com.yegorkapomidorka.headswap.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrayerValueRowTest {
    @Test fun longAudioSourceGoesUnderTheTitle() =
        assertTrue(PrayerScreen.valueBelow("صوت أذكار الصباح", "بصوت حقيقي (تسجيلات حصن المسلم)"))

    @Test fun shortValuesStayBeside() {
        assertFalse(PrayerScreen.valueBelow("وقت أذكار الصباح", "بعد الفجر بـ 30 دقيقة"))
        assertFalse(PrayerScreen.valueBelow("تذكير قبل الأذان", "متوقف"))
        assertFalse(PrayerScreen.valueBelow("تذكير بذكر قصير", "كل 15 دقيقة"))
    }
}
