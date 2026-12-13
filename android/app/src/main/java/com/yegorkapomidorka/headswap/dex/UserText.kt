package com.yegorkapomidorka.headswap.dex

/**
 * HOG CarLink (фп 9-10): строки сбоя из запускателя, инструментации и коннектора написаны по-русски для журнала.
 * Человеку их не показываем - вместо них переведённый общий текст; сырой текст остаётся в журнале.
 */
object UserText {
    fun hasCyrillic(s: String): Boolean = s.any { it in 'Ѐ'..'ӿ' }

    /** [raw], если его можно показать человеку, иначе null (тогда показывают переведённый текст). */
    fun shown(raw: String?): String? = raw?.takeUnless { it.isBlank() || hasCyrillic(it) || technical(it) }

    /** Строка исключения («IllegalStateException: ...») - для журнала, не для человека (ревью 2, п.9). */
    fun technical(s: String): Boolean = Regex("""\b[A-Z]\w*(Exception|Error)\b""").containsMatchIn(s)
}
