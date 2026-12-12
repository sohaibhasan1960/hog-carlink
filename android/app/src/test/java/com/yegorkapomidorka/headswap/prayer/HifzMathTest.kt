package com.yegorkapomidorka.headswap.prayer

import com.yegorkapomidorka.headswap.quran.QuranPages
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HifzMathTest {
    private val starts = longArrayOf(0, 5_000, 12_000, 20_000)

    @Test
    fun verseAtBeginning() = assertEquals(0, HifzMath.verseAt(starts, 0))

    @Test
    fun verseExactlyAtStartBelongsToIt() = assertEquals(1, HifzMath.verseAt(starts, 5_000))

    @Test
    fun verseJustBeforeNext() = assertEquals(2, HifzMath.verseAt(starts, 19_999))

    @Test
    fun verseAfterEndIsLast() = assertEquals(3, HifzMath.verseAt(starts, 99_000))

    @Test
    fun indexWithoutWholePageIsMediaIndex() = assertEquals(2, HifzMath.indexNow(5, emptyList(), 2, null, 0))

    @Test
    fun indexClampedToQueue() = assertEquals(4, HifzMath.indexNow(5, emptyList(), 9, null, 0))

    @Test
    fun wholePageSecondRepeatThirdVerse() {
        // очередь: страница 4 аята x 2 повтора; второй повтор начинается с элемента 4
        assertEquals(6, HifzMath.indexNow(8, listOf(0, 4), 1, starts, 13_000))
    }

    @Test
    fun wholePageWithoutWavFallsBackToRepeatStart() = assertEquals(4, HifzMath.indexNow(8, listOf(0, 4), 1, null, 13_000))

    @Test
    fun emptyQueue() = assertEquals(0, HifzMath.indexNow(0, emptyList(), 3, null, 0))

    @Test
    fun segmentsRestartOnNewRepeatAndKeepAyahRepeats() {
        val a = QuranPages.Item(3, 0, "002001.mp3", 2001)
        val b = QuranPages.Item(3, 0, "002002.mp3", 2002)
        val a2 = QuranPages.Item(3, 1, "002001.mp3", 2001)
        val c = QuranPages.Item(4, 0, "002010.mp3", 2010)
        // a, a (повтор аята), b, второй повтор страницы a2, новая страница c
        assertArrayEquals(intArrayOf(0, 0, 1, 0, 0), HifzMath.segments(listOf(a, a, b, a2, c)))
    }

    // ---- 05 R2 / R10 / R12: элементы плеера плана, продолжение с места, повторение ----

    private val segs = listOf(
        HifzMath.Seg("a", 100, 5_000, 0, longArrayOf(0, 1_000, 2_500)),   // элементы очереди 0..2
        HifzMath.Seg("b", null, null, 3, longArrayOf(0)),                   // 3
        HifzMath.Seg("c", 0, null, 4, longArrayOf(0, 4_000)),               // 4..5
    )

    @Test fun indexAtFollowsPositionInsideASegment() {
        assertEquals(0, HifzMath.indexAt(segs, 0, 999))
        assertEquals(1, HifzMath.indexAt(segs, 0, 1_000))
        assertEquals(2, HifzMath.indexAt(segs, 0, 4_000))
        assertEquals(3, HifzMath.indexAt(segs, 1, 9_000))
        assertEquals(5, HifzMath.indexAt(segs, 2, 4_100))
    }

    @Test fun locateIsTheInverseOfIndexAt() {
        for (i in 0..5) {
            val (m, pos) = HifzMath.locate(segs, i)
            assertEquals(i, HifzMath.indexAt(segs, m, pos))
        }
        assertEquals(2 to 4_000L, HifzMath.locate(segs, 5))
    }

    @Test fun resumeFromSavedRepeatAndAyah() {
        // страница 2 (аль-Бакара 1-5), 3 повтора: остановились на 3-м повторе, аят 4
        val q = QuranPages.queue(2, 1, 3)
        val i = HifzMath.resumeIndex(q, 2, 3, 2004)
        assertEquals(2, q[i].page)
        assertEquals(3, q[i].rep)
        assertEquals(2004, q[i].ayah)
        // повтор аята подряд - с первого из повторов
        val q2 = QuranPages.queue(2, 1, 3, ayahRepeat = 3)
        val j = HifzMath.resumeIndex(q2, 2, 2, 2003)
        assertTrue(q2[j - 1].ayah != 2003 || q2[j - 1].rep != 2)
    }

    @Test fun resumeFallsBackToStartWhenNothingMatches() {
        val q = QuranPages.queue(2, 1, 3)
        assertEquals(0, HifzMath.resumeIndex(q, 0, 0, 0))          // нет сохранённого
        assertEquals(0, HifzMath.resumeIndex(q, 5, 2, 2004))       // другая страница
        assertEquals(0, HifzMath.resumeIndex(q, 2, 7, 2004))       // повторов в настройках стало меньше
    }

    @Test fun reviewPagesBeforeTheNewPage() {
        assertEquals(listOf(8, 9), HifzMath.reviewPages(10, 2, 3))
        assertEquals(listOf(1), HifzMath.reviewPages(2, 5, 3))       // не раньше первой страницы
        assertEquals(emptyList<Int>(), HifzMath.reviewPages(1, 3, 3))
        assertEquals(emptyList<Int>(), HifzMath.reviewPages(10, 0, 3))
        assertEquals(emptyList<Int>(), HifzMath.reviewPages(10, 2, 0))   // «без конца» - без повторения
    }

    @Test fun reviewItemsHaveRepeatZeroAndComeOnce() {
        val r = QuranPages.reviewQueue(listOf(8, 9))
        assertTrue(r.all { it.rep == 0 })
        assertEquals(QuranPages.queue(8, 1, 1).size + QuranPages.queue(9, 1, 1).size, r.size)
        // продолжение плана не попадает в повторение
        val q = r + QuranPages.queue(10, 1, 3)
        assertEquals(r.size, HifzMath.resumeIndex(q, 10, 1, q[r.size].ayah))
    }

    // ревью G4 §2.1: ворд 5-6, сохранено (6, повтор 2); «предыдущая» на страницу 5 должна начать с 5, а не с 6
    @Test fun manualPageSwitchIgnoresSavedPlace() {
        val q = QuranPages.queue(5, 2, 3)
        val saved = q.first { it.page == 6 && it.rep == 2 }
        val resumed = HifzMath.startIndex(q, true, 6, 2, saved.ayah)
        assertEquals(6, q[resumed].page)                       // обычный запуск - с сохранённого места
        val manual = HifzMath.startIndex(q, false, 6, 2, saved.ayah)
        assertEquals(0, manual)
        assertEquals(5, q[manual].page)
    }
}
