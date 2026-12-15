package com.yegorkapomidorka.headswap.quran

import com.yegorkapomidorka.headswap.quran.MushafPick.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MushafPickTest {
    private val husary = Quran.Reciter.HUSARY

    @Test fun surahItemsOpenTheSurahFirstPage() {
        val items = MushafPick.items(Tab.SURAH, 2, husary)
        assertEquals(114, items.size)
        assertEquals(1, items[0].target)                     // الفاتحة
        assertEquals(2, items[1].target)                     // البقرة
        assertEquals(Quran.name(2), items[1].label)
        assertEquals(604, items[113].target)                 // الناس
        assertEquals(listOf(2), items.filter { it.current }.map { it.num })
        items.zipWithNext().forEach { (a, b) -> assertTrue(a.target <= b.target) }
    }

    @Test fun juzOpensThePageOfItsFirstAyah() {
        // первые аяты джузов (QuranPages.JUZ); 4, 7, 11 и 26 начинаются посреди страницы - открыть ту же страницу
        val first = listOf(1 to 1, 2 to 142, 2 to 253, 3 to 93, 4 to 24, 4 to 148, 5 to 82, 6 to 111, 7 to 88, 8 to 41,
            9 to 93, 11 to 6, 12 to 53, 15 to 1, 17 to 1, 18 to 75, 21 to 1, 23 to 1, 25 to 21, 27 to 56, 29 to 46,
            33 to 31, 36 to 28, 39 to 32, 41 to 47, 46 to 1, 51 to 31, 58 to 1, 67 to 1, 78 to 1)
        first.forEachIndexed { i, (s, a) ->
            val p = MushafPick.juzStartPage(i + 1)
            assertEquals("juz ${i + 1}", QuranPages.pageOf(s, a), p)
            assertTrue("juz ${i + 1}", QuranPages.ayahs(p).contains(s * 1000 + a))
        }
        val cur = MushafPick.items(Tab.JUZ, 300, husary).single { it.current }
        assertEquals(QuranPages.juzOf(300), cur.num)
    }

    @Test fun pageTabIsTwoTaps() {
        val groups = MushafPick.items(Tab.PAGE, 77, husary)
        assertTrue(groups.all { it.group })
        assertTrue(groups.size <= MushafPick.grid(Tab.PAGE, true).perScreen)        // диапазоны - один экран
        assertEquals(1, groups.first().num)
        assertEquals(604, groups.last().last)
        val g = groups.single { it.current }
        assertEquals(61, g.num)
        val pages = MushafPick.items(Tab.PAGE, 77, husary, g.target)
        assertEquals((61..80).toList(), pages.map { it.target })
        assertTrue(pages.size <= MushafPick.grid(Tab.PAGE, true).perScreen)
        assertEquals((601..604).toList(), MushafPick.items(Tab.PAGE, 1, husary, groups.last().target).map { it.target })
    }

    @Test fun recitersAndJuzFitOneCarScreen() {
        assertTrue(Quran.Reciter.values().size <= MushafPick.grid(Tab.RECITER, true).perScreen)
        assertTrue(30 <= MushafPick.grid(Tab.JUZ, true).perScreen)
    }

    @Test fun reciterItemsListAllAndMarkTheChosenOne() {
        val items = MushafPick.items(Tab.RECITER, 1, husary)
        assertEquals(Quran.Reciter.values().size, items.size)
        val cur = items.single { it.current }
        assertEquals(husary, Quran.Reciter.values()[cur.target])
        assertEquals(husary.nameAr, cur.label)
    }

    @Test fun screensOpenOnTheCurrentItemAndCoverEverything() {
        for (tab in Tab.values()) for (wide in listOf(true, false)) {
            val per = MushafPick.grid(tab, wide).perScreen
            val items = MushafPick.items(tab, 400, husary)
            val n = MushafPick.screens(items.size, per)
            assertEquals(items, (0 until n).flatMap { MushafPick.slice(items, it, per) })
            val s = MushafPick.screenOfCurrent(items, per)
            assertTrue(MushafPick.slice(items, s, per).any { it.current })
        }
    }

    @Test fun sliceClampsOutOfRangeScreens() {
        val items = MushafPick.items(Tab.SURAH, 1, husary)
        assertEquals(MushafPick.slice(items, 0, 24), MushafPick.slice(items, -3, 24))
        assertEquals(114 - 4 * 24, MushafPick.slice(items, 99, 24).size)
        assertEquals(1, MushafPick.screens(0, 24))
    }

    // HOG (ADR 0084): выбрали يس - на 440 (начинается концом فاطر) отмечена يس; чужая сура не на странице - как в шапке
    @Test fun pickedSurahMarkedWhenOnPage() {
        val husary = Quran.Reciter.values().first()
        assertEquals(36, MushafPick.items(Tab.SURAH, 440, husary, surah = 36).single { it.current }.num)
        assertEquals(35, MushafPick.items(Tab.SURAH, 440, husary, surah = 2).single { it.current }.num)
        assertEquals(35, MushafPick.items(Tab.SURAH, 440, husary).single { it.current }.num)
    }
}
