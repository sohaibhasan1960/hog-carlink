package com.yegorkapomidorka.headswap.quran

/**
 * HOG (ADR 0082): выбор в мусхафе на экране машины - сура, джуз, страница, чтец. Решение صهيب 2026-12-15: выбор
 * разрешён и на ходу; поэтому крупные кнопки, не больше двух касаний, без мелкой прокрутки (экраны ▲▼), панель сама
 * закрывается через [AUTO_CLOSE_MS] без касаний. Названия сур - [Quran.NAMES], чтецы - [Quran.Reciter], первая
 * страница суры и джуза - [QuranPages]. Без Android - для теста.
 */
object MushafPick {
    enum class Tab { SURAH, JUZ, PAGE, RECITER }

    /**
     * Кнопка сетки: [num] - номер (0 у чтеца), [target] - страница, индекс чтеца или (у [group]) индекс десятка страниц,
     * [current] - выбранное сейчас, [last] - конец диапазона у [group].
     */
    data class Item(val label: String, val num: Int, val target: Int, val current: Boolean, val group: Boolean = false, val last: Int = 0)

    /** Сетка экрана: столбцы и ряды. Широкое окно (машина) и узкое (телефон). */
    data class Grid(val cols: Int, val rows: Int) {
        val perScreen get() = cols * rows
    }

    const val AUTO_CLOSE_MS = 20_000L   // HOG (ADR 0084): 10 с не хватало прочитать 40 названий (стенд 12-15)

    /** Страниц в диапазоне вкладки «صفحة»: 31 диапазон помещается на один экран, а в диапазоне - до 24 страниц. */
    const val PAGE_GROUP = 20
    val pageGroups: Int get() = (QuranPages.PAGES + PAGE_GROUP - 1) / PAGE_GROUP

    fun grid(tab: Tab, wide: Boolean): Grid = when (tab) {
        Tab.SURAH -> if (wide) Grid(8, 5) else Grid(3, 6)
        Tab.JUZ -> if (wide) Grid(6, 5) else Grid(5, 6)
        Tab.PAGE -> if (wide) Grid(8, 4) else Grid(4, 8)
        Tab.RECITER -> if (wide) Grid(5, 7) else Grid(2, 9)
    }

    fun juzStartPage(juz: Int): Int = QuranPages.juzStartPage(juz)

    /** Диапазон (0..) страницы [page] во вкладке «صفحة». */
    fun groupOf(page: Int): Int = (page.coerceIn(1, QuranPages.PAGES) - 1) / PAGE_GROUP

    /** Сура, с которой начинается страница (как в шапке мусхафа). */
    fun surahOf(page: Int): Int = QuranPages.surahs(page).firstOrNull() ?: 1

    /** Вкладка «صفحة»: [group] == null - диапазоны (первое касание), иначе страницы диапазона (второе). */
    fun items(tab: Tab, page: Int, reciter: Quran.Reciter, group: Int? = null, surah: Int? = null): List<Item> = when (tab) {
        Tab.SURAH -> {
            // HOG (ADR 0084): выбранная сура, если она на этой странице (يس на 440, которая начинается концом فاطر)
            val cur = surah?.takeIf { it in QuranPages.surahs(page) } ?: surahOf(page)
            (1..Quran.SURAHS).map { s -> Item(Quran.name(s), s, QuranPages.pageOf(s, 1), s == cur) }
        }
        Tab.JUZ -> {
            val cur = QuranPages.juzOf(page)
            (1..30).map { j -> Item("", j, juzStartPage(j), j == cur) }
        }
        Tab.PAGE -> if (group == null) {
            (0 until pageGroups).map { g ->
                val first = g * PAGE_GROUP + 1
                Item("", first, g, g == groupOf(page), group = true, last = minOf(QuranPages.PAGES, first + PAGE_GROUP - 1))
            }
        } else {
            val first = group.coerceIn(0, pageGroups - 1) * PAGE_GROUP + 1
            (first..minOf(QuranPages.PAGES, first + PAGE_GROUP - 1)).map { p -> Item("", p, p, p == page) }
        }
        Tab.RECITER -> Quran.Reciter.values().mapIndexed { i, r -> Item(r.nameAr, 0, i, r == reciter) }
    }

    fun screens(count: Int, per: Int): Int = if (count <= 0) 1 else (count + per - 1) / per

    /** Экран, на котором стоит выбранное сейчас - панель открывается сразу на нём. */
    fun screenOfCurrent(items: List<Item>, per: Int): Int = (items.indexOfFirst { it.current }.coerceAtLeast(0)) / per

    fun slice(items: List<Item>, screen: Int, per: Int): List<Item> {
        val s = screen.coerceIn(0, screens(items.size, per) - 1)
        return items.subList(s * per, minOf(items.size, (s + 1) * per))
    }
}
