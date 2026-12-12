package com.yegorkapomidorka.headswap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Обзор 08 R15 и R13: арабский только тем, кто язык не выбирал; русский скрыт из списка, кроме уже выбравших его. */
class AppLocaleDefaultTest {
    @Test
    fun arabicOnlyWithoutAnyChoiceRussianSystemKeepsSystem() {
        assertEquals("ar", AppLocale.defaultFor(hasStoredChoice = false, systemListEmpty = true, systemLanguage = "en"))
        assertEquals("ar", AppLocale.defaultFor(false, true, "ar"))
        assertEquals("ar", AppLocale.defaultFor(false, true, null))
        // решение менеджера: система на русском и выбора нет - остаётся «system» (то есть русский), и это записывается
        assertEquals(AppLocale.SYSTEM, AppLocale.defaultFor(false, true, "ru"))
        // явный выбор (в том числе «system») или per-app язык системы на 33+ - не трогаем
        assertNull(AppLocale.defaultFor(true, true, "en"))
        assertNull(AppLocale.defaultFor(false, false, "en"))
        assertNull(AppLocale.defaultFor(true, false, "ru"))
        assertEquals("ar", AppLocale.DEFAULT)
    }

    @Test
    fun russianHiddenUnlessCurrent() {
        assertEquals(listOf(AppLocale.SYSTEM, "en", "ar"), AppLocale.pickerTags("ar"))
        assertEquals(listOf(AppLocale.SYSTEM, "en", "ar"), AppLocale.pickerTags(AppLocale.SYSTEM))
        assertEquals(listOf(AppLocale.SYSTEM, "en", "ru", "ar"), AppLocale.pickerTags("ru"))
        // «ru» остаётся допустимым значением: выбравшие его раньше на нём и остаются
        assertTrue("ru" in AppLocale.TAGS)
    }

    @Test
    fun settingsPickerListHasNoRussianUnlessCurrent() {
        // те же пары, что LANGS в SettingsScreen (ресурсы заменены строками)
        val all = listOf(AppLocale.SYSTEM to "sys", "en" to "en", "ru" to "ru", "ar" to "ar")
        for (cur in listOf(AppLocale.SYSTEM, "en", "ar")) {
            assertFalse(cur, AppLocale.pickerEntries(all, cur).any { it.first == "ru" })
            assertEquals(3, AppLocale.pickerEntries(all, cur).size)
        }
        assertEquals(all, AppLocale.pickerEntries(all, "ru"))
    }
}
