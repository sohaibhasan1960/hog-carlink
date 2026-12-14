package com.yegorkapomidorka.headswap.quran

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QuranTest {
    private val ayahs = File("src/main/assets/mushaf/hafs.tsv").reader(Charsets.UTF_8).use { MadaniLayout.parseText(it) }

    @Test
    fun textIsComplete() {
        // HOG (ADR 0078): текст суры - текст мусхафа; 6236 аятов, у каждой суры - свои по порядку
        assertEquals(6236, ayahs.size)
        for (s in 1..Quran.SURAHS) {
            val nums = ayahs.filter { it.surah == s }.map { it.number }
            assertEquals("сура $s", (1..QuranPages.ayahCount(s)).toList(), nums)
        }
    }

    @Test
    fun officialWordingFixes() {
        // как в тексте Хафс 3.0 Комплекса: «مَا لِيَ» - два слова, «كَلَّا» без татвиля
        val t = ayahs.associate { it.code to it.text }
        assertTrue(t.getValue(27020).contains("مَا لِيَ "))
        assertTrue(t.getValue(36022).contains("مَا لِيَ "))
        assertTrue(ayahs.none { it.text.contains("\u0643\u0640") })
    }

    @Test
    fun basmalaOfAtTinAndAlQadrHasShadda() {
        assertEquals("\u0628\u0651" + MushafPainter.BASMALA.drop(1), MushafPainter.basmala(95))
        assertEquals(MushafPainter.basmala(95), MushafPainter.basmala(97))
        for (s in (2..114) - listOf(9, 95, 97)) assertEquals(MushafPainter.BASMALA, MushafPainter.basmala(s))
    }

    @Test
    fun namesAndUrls() {
        assertEquals(114, Quran.NAMES.size)
        // همزة وصل، كما في ترويسات مصحف المجمّع
        assertEquals("الانفطار", Quran.name(82))
        assertEquals("الانشقاق", Quran.name(84))
        assertEquals("الفاتحة", Quran.name(1))
        assertEquals("الناس", Quran.name(114))
        assertTrue(Quran.makki(1))
        assertTrue(!Quran.makki(2))
        assertEquals("https://cdn.mp3quran.net/audio/mishary-alafasy/r1/002.mp3", Quran.Reciter.ALAFASY.url(2))
        assertEquals(3, Quran.next(2))
        assertNull(Quran.next(114))
    }

    @Test
    fun recitersAreDistinctAndWellFormed() {
        val all = Quran.Reciter.values()
        assertEquals(33, all.size)
        assertEquals(all.size, all.map { it.server }.toSet().size)
        assertEquals(all.size, all.map { it.nameAr }.toSet().size)
        for (r in all) {
            assertTrue(r.name, r.server.startsWith("https://cdn.mp3quran.net/audio/") && r.server.endsWith("/"))
            assertTrue(r.name, r.nameAr.isNotBlank() && r.nameEn.isNotBlank())
        }
        assertEquals(Quran.Reciter.ALAFASY, all.first())   // чтец по умолчанию первым в списке
    }

    @Test
    fun speedCycleAndLabels() {
        assertEquals(1.25f, Quran.nextSpeed(1f))
        assertEquals(2f, Quran.nextSpeed(1.5f))
        assertEquals(0.75f, Quran.nextSpeed(2f))
        assertEquals(1.25f, Quran.snapSpeed(1.3f))   // старое значение - ближайшее допустимое
        assertEquals(0.75f, Quran.snapSpeed(0.5f))
        assertEquals("×0.75", Quran.speedLabel(0.75f))
        assertEquals("×1", Quran.speedLabel(1f))
        assertEquals("×1.5", Quran.speedLabel(1.5f))
        assertEquals("×2", Quran.speedLabel(2f))
    }

    @Test
    fun backGoesToStartThenPreviousSurah() {
        assertEquals(18 to 0L, Quran.backTarget(18, 60_000))   // середина суры - в её начало
        assertEquals(17 to 0L, Quran.backTarget(18, 1_000))    // начало суры - предыдущая
        assertNull(Quran.backTarget(1, 1_000))                 // перед аль-Фатихой ничего нет
        assertNull(Quran.prev(1))
        assertEquals(113, Quran.prev(114))
    }
}
