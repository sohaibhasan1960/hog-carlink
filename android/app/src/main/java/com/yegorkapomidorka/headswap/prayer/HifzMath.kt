package com.yegorkapomidorka.headswap.prayer

import com.yegorkapomidorka.headswap.quran.QuranPages

/**
 * HOG CarLink: чистая арифметика плана заучивания (без плеера и Android, под тесты). Вынесена из [PrayerPlayer]:
 * какой аят звучит по позиции в WAV страницы и какой отрезок WAV играет каждый элемент очереди.
 */
object HifzMath {
    /** Номер аята страницы (0..), который звучит в позиции [posMs] WAV: последний, чьё начало уже пройдено. */
    fun verseAt(startMs: LongArray, posMs: Long): Int {
        var k = 0
        while (k + 1 < startMs.size && startMs[k + 1] <= posMs) k++
        return k
    }

    /**
     * Индекс в очереди плана того, что звучит. [whole] пусто - элемент плеера и есть элемент очереди
     * ([mediaIndex]); иначе элемент плеера - повтор целой страницы, начинающийся с whole[mediaIndex],
     * и аят внутри - по [posMs] и началам аятов [pageStartMs] (null - WAV страницы неизвестен).
     */
    fun indexNow(queueSize: Int, whole: List<Int>, mediaIndex: Int, pageStartMs: LongArray?, posMs: Long): Int {
        if (queueSize <= 0) return 0
        if (whole.isEmpty()) return mediaIndex.coerceIn(0, queueSize - 1)
        val start = whole[mediaIndex.coerceIn(0, whole.size - 1)]
        val p = pageStartMs ?: return start
        return (start + verseAt(p, posMs)).coerceAtMost(queueSize - 1)
    }

    /**
     * HOG: элемент плеера плана. Играет [uri] (целиком или отрезок [clipStartMs]..[clipEndMs], null - до конца файла) и
     * покрывает элементы очереди подряд с [first]; [offsets] - где внутри элемента начинается каждый из них, мс от начала
     * отрезка. Одна модель для всех путей: файл аята, WAV страницы из старого кэша, отрезок суры mp3quran.
     */
    class Seg(val uri: String, val clipStartMs: Long?, val clipEndMs: Long?, val first: Int, val offsets: LongArray) {
        val last: Int get() = first + offsets.size - 1
    }

    /** Индекс в очереди того, что звучит: элемент плеера [mediaIndex], позиция в нём [posMs]. */
    fun indexAt(segs: List<Seg>, mediaIndex: Int, posMs: Long): Int {
        if (segs.isEmpty()) return 0
        val s = segs[mediaIndex.coerceIn(0, segs.size - 1)]
        return s.first + verseAt(s.offsets, posMs)
    }

    /** Где начинается элемент очереди [index]: (элемент плеера, позиция в нём, мс). */
    fun locate(segs: List<Seg>, index: Int): Pair<Int, Long> {
        val m = segs.indexOfFirst { index in it.first..it.last }
        if (m < 0) return 0 to 0L
        return m to segs[m].offsets[index - segs[m].first]
    }

    /**
     * HOG (05 R2): с чего продолжить план - первый элемент очереди с сохранённой страницей, повтором и аятом
     * (повтор аята подряд - с первого из них). Не нашёлся (другая страница, меньше повторов в настройках) - с начала.
     */
    /** С какого элемента начать: сохранённое место только при [resume] (не при ручном листании), иначе с начала. */
    fun startIndex(queue: List<QuranPages.Item>, resume: Boolean, page: Int, rep: Int, ayah: Int): Int =
        if (resume) resumeIndex(queue, page, rep, ayah) else 0

    fun resumeIndex(queue: List<QuranPages.Item>, page: Int, rep: Int, ayah: Int): Int {
        if (page <= 0 || rep <= 0) return 0
        val i = queue.indexOfFirst { it.page == page && it.rep == rep && it.ayah == ayah }
        return if (i < 0) 0 else i
    }

    /**
     * HOG (05 R12): страницы повторения перед новой страницей плана - [count] предыдущих по одному разу (повтор 0 =
     * повторение). Без повторения в «без конца» (страница крутится по кругу) и на первой странице.
     */
    fun reviewPages(page: Int, count: Int, repeat: Int): List<Int> =
        if (count <= 0 || repeat == 0) emptyList() else ((page - count).coerceAtLeast(1) until page).toList()

    /**
     * Для каждого элемента очереди - номер отрезка (аята) в WAV его страницы. Очередь идёт по порядку
     * QuranPages.files; новая страница или новый повтор страницы - с нуля; повтор аята подряд
     * (одинаковые элементы) - тот же отрезок.
     */
    fun segments(queue: List<QuranPages.Item>): IntArray {
        var prev: QuranPages.Item? = null
        var cursor = 0
        return IntArray(queue.size) { i ->
            val it = queue[i]
            val pv = prev
            cursor = when {
                pv == null || pv.page != it.page || pv.rep != it.rep -> 0
                pv == it -> cursor
                else -> cursor + 1
            }
            prev = it
            cursor
        }
    }
}
