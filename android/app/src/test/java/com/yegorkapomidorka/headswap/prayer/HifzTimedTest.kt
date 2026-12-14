package com.yegorkapomidorka.headswap.prayer

import com.yegorkapomidorka.headswap.quran.Quran
import com.yegorkapomidorka.headswap.quran.QuranPages
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 05 R9/R10: время аятов mp3quran v4 и отрезки суры для плана. Данные - ответ API (Хусари, сура 112, 2026-12-12). */
class HifzTimedTest {
    private val husary112 = """{"data":{"surah":112,"complete":true,"ayahs":[[0,297,7390],[1,8740,12672],[2,14410,18050],[3,19230,23910],[4,24920,30976]]},"meta":{"catalogue_version":18,"locale":"ar"}}"""

    private fun t(vararg a: Long) = a.toList().chunked(3).map { HifzTimed.Timing(it[0].toInt(), it[1], it[2]) }

    @Test fun parsesApiResponse() {
        val t = HifzTimed.parse(husary112)!!
        assertEquals(5, t.size)
        assertEquals(0, t[0].ayah)
        assertEquals(8740L, t[1].startMs)
        assertEquals(30976L, t[4].endMs)
    }

    // ADR 0077: замеренные края страницы - начало раньше на e[0], конец раньше на e[1], только на краях страницы
    @Test fun pageEdgesMoveOnlyThePageBoundaries() {
        val t = mapOf(112 to HifzTimed.parse(husary112)!!)
        val q = listOf(QuranPages.Item(10, 1, "", 112002), QuranPages.Item(10, 1, "", 112003))
        val plain = HifzTimed.segments(q, t) { "s$it" }!!.single()
        assertEquals(14260L, plain.clipStartMs)
        assertEquals(24920L, plain.clipEndMs)
        val fixed = HifzTimed.segments(q, t, mapOf(10 to intArrayOf(200, 300))::get) { "s$it" }!!.single()
        assertEquals(14060L, fixed.clipStartMs)
        assertEquals(24620L, fixed.clipEndMs)
        // страница без поправки и чужая страница - без изменений
        val other = HifzTimed.segments(q, t, mapOf(11 to intArrayOf(200, 300))::get) { "s$it" }!!.single()
        assertEquals(14260L, other.clipStartMs)
    }

    @Test fun brokenJsonIsNull() = assertNull(HifzTimed.parse("""{"data":{}}"""))

    @Test fun validWithAndWithoutBasmala() {
        assertTrue(HifzTimed.valid(HifzTimed.parse(husary112)!!, 112))
        // аль-Аджми и ад-Досари, сура 112: басмалы в записи нет, аят 1 с нуля
        assertTrue(HifzTimed.valid(t(1, 0, 1944, 2, 2330, 4063, 3, 4380, 6382, 4, 6700, 9000), 112))
    }

    @Test fun repeatedAyahInRecordingIsRejected() {
        // аль-Аджми, сура 67: аяты 9-12 прочитаны дважды - не та структура, играет everyayah
        assertFalse(HifzTimed.valid(t(0, 0, 10, 1, 10, 20, 2, 20, 30, 1, 30, 40, 2, 40, 50, 3, 50, 60, 4, 60, 70), 112))
    }

    @Test fun missingAyahOrWrongCountIsRejected() {
        assertFalse(HifzTimed.valid(t(1, 0, 10, 2, 10, 20, 4, 20, 30, 5, 30, 40), 112))
        assertFalse(HifzTimed.valid(t(1, 0, 10, 2, 10, 20, 3, 20, 30), 112))
        assertFalse(HifzTimed.valid(emptyList(), 112))
    }

    @Test fun overlappingTimesAreRejected() =
        assertFalse(HifzTimed.valid(t(1, 0, 100, 2, 90, 200, 3, 200, 300, 4, 300, 400), 112))

    @Test fun onlyMeasuredVoicesUseMp3quranAndTheDefaultTeacherStaysOnEveryayah() {
        assertNull(HifzTimed.reciter(QuranPages.Voice.HUSARY_MUALLIM))
        assertNull(HifzTimed.reciter(QuranPages.Voice.ABDULBASIT))
        assertEquals(Quran.Reciter.HUSARY, HifzTimed.reciter(QuranPages.Voice.HUSARY))
        // у каждого голоса из списка есть чтец сур с тем же именем
        for (v in HifzTimed.VOICES) assertNotNull(v.name, HifzTimed.reciter(v))
    }

    @Test fun codeAndUrlFromReciterServer() {
        assertEquals("mahmoud-husary/r1", HifzTimed.code(Quran.Reciter.HUSARY))
        assertEquals("https://api.mp3quran.net/v4/recitations/mahmoud-husary/r1/surahs/112/ayah-timings",
            HifzTimed.timingsUrl(Quran.Reciter.HUSARY, 112))
    }

    // страница 604: 112, 113, 114 - перед каждой басмала; берём только суру 112 для простоты (её элементы - первые 5)
    private val page604 = QuranPages.queue(604, 1, 1)

    @Test fun wholeSurahOnPageIsOneSeamlessSegmentWithBasmalaFromItsOwnRecording() {
        val q = page604.take(5)
        assertEquals(0, q[0].ayah)
        val segs = HifzTimed.segments(q, mapOf(112 to HifzTimed.parse(husary112)!!)) { "s$it" }!!
        assertEquals(1, segs.size)
        val s = segs[0]
        assertEquals("s112", s.uri)
        assertEquals(147L, s.clipStartMs)               // 297 - 150 запаса
        assertNull(s.clipEndMs)                         // последний аят суры - до конца файла
        assertArrayEquals(longArrayOf(0, 8740 - 147, 14410 - 147, 19230 - 147, 24920 - 147), s.offsets)
        assertEquals(0, s.first)
    }

    @Test fun segmentEndsAtNextAyahStartNotAtTheAyahEnd() {
        // одна страница из аятов 1-2 суры 112 (искусственно): конец отрезка - начало аята 3
        val q = page604.take(5).filter { it.ayah in setOf(112001, 112002) }
        val s = HifzTimed.segments(q, mapOf(112 to HifzTimed.parse(husary112)!!)) { "s$it" }!!.single()
        assertEquals(19230L, s.clipEndMs)
        // начало: 150 мс до аята 1, но не раньше конца басмалы (7390)
        assertEquals(8590L, s.clipStartMs)
    }

    @Test fun leadNeverReachesIntoThePreviousRecord() {
        val tt = t(0, 0, 1000, 1, 1050, 2000, 2, 2100, 3000, 3, 3100, 4000, 4, 4100, 5000)
        val q = page604.take(5).filter { it.ayah == 112001 }
        assertEquals(1000L, HifzTimed.segments(q, mapOf(112 to tt)) { "s" }!!.single().clipStartMs)
    }

    @Test fun ayahRepeatGivesOneClipPerRepetition() {
        val q = QuranPages.queue(604, 1, 1, ayahRepeat = 2).take(9)   // басмала + 4 аята по 2 раза
        val segs = HifzTimed.segments(q, mapOf(112 to HifzTimed.parse(husary112)!!)) { "s$it" }!!
        // [басмала, 1] [1, 2] [2, 3] [3, 4] [4]: повтор аята - новый отрезок с его начала, дальше - без стыка
        assertEquals(q.size, segs.sumOf { it.offsets.size })
        assertEquals(5, segs.size)
        for (i in 1 until segs.size) assertEquals(segs[i - 1].last + 1, segs[i].first)
    }

    @Test fun basmalaWithoutOwnRecordFallsBackToFatihaAyahOne() {
        val noBasmala = t(1, 0, 1944, 2, 2330, 4063, 3, 4380, 6382, 4, 6700, 9000)
        val fatiha = t(1, 500, 5000, 2, 5600, 9000, 3, 9500, 12000, 4, 12500, 15000, 5, 15500, 18000, 6, 18500, 21000, 7, 21500, 30000)
        val q = page604.take(5)
        assertNull(HifzTimed.segments(q, mapOf(112 to noBasmala)) { "s$it" })   // без аль-Фатихи нельзя
        val segs = HifzTimed.segments(q, mapOf(112 to noBasmala, 1 to fatiha)) { "s$it" }!!
        assertEquals(2, segs.size)
        assertEquals("s1", segs[0].uri)
        assertEquals(350L, segs[0].clipStartMs)
        assertEquals(5600L, segs[0].clipEndMs)
        assertEquals("s112", segs[1].uri)
        assertEquals(1, segs[1].first)
        assertEquals(setOf(1, 112), HifzTimed.surahsFor(q))
    }

    @Test fun missingTimingsMeanNoSegments() = assertNull(HifzTimed.segments(page604, mapOf(112 to HifzTimed.parse(husary112)!!)) { "s" })

    @Test fun newRepeatOfThePageStartsANewSegment() {
        val q = QuranPages.queue(604, 1, 2)
        // по 5 первых элементов каждого повтора: басмала + аяты 1-4 суры 112
        val two = q.filter { it.rep == 1 }.take(5) + q.filter { it.rep == 2 }.take(5)
        val segs = HifzTimed.segments(two, mapOf(112 to HifzTimed.parse(husary112)!!)) { "s$it" }!!
        assertEquals(2, segs.size)
        assertEquals(5, segs[1].first)
    }

    // ADR 0076: страница звучит у любого из 33 чтецов сур - у каждого есть адрес mp3quran для времени аятов
    @Test fun everySurahReciterHasATimingsCode() {
        for (r in com.yegorkapomidorka.headswap.quran.Quran.Reciter.values())
            assertTrue(r.name, HifzTimed.code(r).contains('/'))
    }

    @Test fun recitersAboveOnePercentAreExcluded() {
        for (v in listOf(QuranPages.Voice.ALAFASY, QuranPages.Voice.SAHL, QuranPages.Voice.SOUISSI, QuranPages.Voice.NAUINA))
            assertNull(v.name, HifzTimed.reciter(v))
        assertEquals(6, HifzTimed.VOICES.size)
    }
}
