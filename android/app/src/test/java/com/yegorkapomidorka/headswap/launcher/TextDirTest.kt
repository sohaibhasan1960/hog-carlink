package com.yegorkapomidorka.headswap.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextDirTest {
    @Test fun arabicPlaceIsRtlEvenInEnglishUi() = assertTrue(TextDir.rowRtl(listOf("مطعم الأردن", "2 km"), localeRtl = false))

    @Test fun latinPlaceStaysLtrInArabicUi() = assertFalse(TextDir.rowRtl(listOf("Starbucks", "شارع"), localeRtl = true))

    @Test fun numbersOnlyFollowAppLanguage() {
        assertTrue(TextDir.rowRtl(listOf("12:30", ""), localeRtl = true))
        assertFalse(TextDir.rowRtl(listOf("12:30"), localeRtl = false))
    }

    @Test fun emptyTitleUsesNextText() = assertTrue(TextDir.rowRtl(listOf("", "3 كم - عمّان"), localeRtl = false))

    @Test fun firstStrongLetterDecides() {
        assertEquals(true, TextDir.firstStrongRtl("12 شارع Main"))
        assertEquals(false, TextDir.firstStrongRtl("A1 طريق"))
        assertEquals(null, TextDir.firstStrongRtl("- 5 -"))
    }
}
