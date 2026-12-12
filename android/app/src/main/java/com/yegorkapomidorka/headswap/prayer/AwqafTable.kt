package com.yegorkapomidorka.headswap.prayer

import java.time.LocalDate
import java.time.ZoneId

/**
 * HOG CarLink (ADR 0048): разбор HTML-страницы таблицы Министерства вакфов (ASP.NET WebForms) - без Android, под тест.
 * Хрупкое место: опирается на id элементов страницы (12.12.2026). Сменят разметку - разбор вернёт пусто, и время
 * считается на телефоне (запасной путь), а в лог уходит причина.
 *
 * Строка таблицы: `lbldate_N` - дата dd/MM/yyyy; `Labpayr1_N`..`Labpayr6_N` - Фаджр, восход, Зухр, Аср, Магриб, Иша
 * в виде hh:mm:ss по 12-часовому циферблату БЕЗ «ص/م» (Аср «03:24:00»). Половина суток восстанавливается по порядку намазов.
 */
object AwqafTable {
    val ZONE: ZoneId = ZoneId.of("Asia/Amman")

    /** Один день таблицы: минуты от полуночи (местное время Иордании) по [Prayer]. */
    data class Day(val date: LocalDate, val minutes: IntArray) {
        fun millis(): LongArray = LongArray(6) { i ->
            date.atStartOfDay(ZONE).plusMinutes(minutes[i].toLong()).toInstant().toEpochMilli()
        }

        override fun equals(other: Any?) = other is Day && other.date == date && other.minutes.contentEquals(minutes)
        override fun hashCode() = date.hashCode() * 31 + minutes.contentHashCode()
    }

    /** Итог разбора: дни и строки, которые не разобрались (с причиной - для лога). */
    data class Parsed(val days: List<Day>, val bad: List<String>)

    private val SPAN = Regex("""<span[^>]*id="MainContent_gvWebparts_(lbldate|Labpayr([1-6]))_(\d+)"[^>]*>([^<]*)</span>""")
    private val DATE = Regex("""^(\d{1,2})/(\d{1,2})/(\d{4})$""")
    private val TIME = Regex("""^(\d{1,2}):(\d{2})(?::(\d{2}))?$""")

    fun parse(html: String): Parsed {
        val rows = sortedMapOf<Int, Array<String?>>()
        for (m in SPAN.findAll(html)) {
            val row = m.groupValues[3].toIntOrNull() ?: continue
            val cells = rows.getOrPut(row) { arrayOfNulls(7) }
            val col = if (m.groupValues[1] == "lbldate") 0 else m.groupValues[2].toInt()
            cells[col] = m.groupValues[4].trim()
        }
        val days = ArrayList<Day>()
        val bad = ArrayList<String>()
        for ((row, c) in rows) {
            val date = c[0]?.let(::date)
            if (date == null) { bad.add("row$row:date"); continue }
            val raw = IntArray(6)
            var ok = true
            for (i in 0 until 6) {
                val t = c[i + 1]?.let(::clock)
                if (t == null) { ok = false; break }
                raw[i] = t
            }
            if (!ok) { bad.add("$date:time"); continue }
            val m = to24(raw)
            if (!ordered(m)) { bad.add("$date:order"); continue }
            days.add(Day(date, m))
        }
        return Parsed(days, bad)
    }

    private fun date(s: String): LocalDate? {
        val m = DATE.matchEntire(s) ?: return null
        val (d, mo, y) = m.destructured
        return try { LocalDate.of(y.toInt(), mo.toInt(), d.toInt()) } catch (_: Exception) { null }
    }

    /** «03:24:00» -> минуты 12-часового циферблата (12 -> 0 не делаем: «12:34» - это полдень). */
    private fun clock(s: String): Int? {
        val m = TIME.matchEntire(s) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        if (h > 23 || min > 59) return null
        return h * 60 + min
    }

    /**
     * Половина суток по порядку: Фаджр и восход - утро; Зухр 12:xx остаётся, 1-9 ч - после полудня (в Иордании Зухр
     * не раньше 11:30); Аср, Магриб, Иша - после полудня. Уже 24-часовое (13 ч и больше) не трогаем.
     */
    fun to24(raw: IntArray): IntArray {
        val out = raw.copyOf()
        val dhuhr = Prayer.DHUHR.ordinal
        if (out[dhuhr] < 10 * 60) out[dhuhr] += 12 * 60
        for (p in listOf(Prayer.ASR, Prayer.MAGHRIB, Prayer.ISHA)) if (out[p.ordinal] < 12 * 60) out[p.ordinal] += 12 * 60
        return out
    }

    /** Строго по возрастанию и в пределах суток. */
    fun ordered(m: IntArray): Boolean = m.size == 6 && m.all { it in 0 until 24 * 60 } && (1 until 6).all { m[it] > m[it - 1] }

    // ---- форма ASP.NET: скрытые поля и пейджер ----

    private val INPUT = Regex("""<input[^>]*>""")
    private val ATTR_NAME = Regex("""\bname="([^"]*)"""")
    private val ATTR_VALUE = Regex("""\bvalue="([^"]*)"""")
    private val ATTR_TYPE = Regex("""\btype="([^"]*)"""")

    /** Поля формы для обратной отправки: hidden (ViewState, EventValidation...) и текстовые, без кнопок. */
    fun formFields(html: String): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        for (m in INPUT.findAll(html)) {
            val tag = m.value
            val name = ATTR_NAME.find(tag)?.groupValues?.get(1)?.let(::unescape) ?: continue
            val type = ATTR_TYPE.find(tag)?.groupValues?.get(1)?.lowercase() ?: "text"
            if (type in setOf("submit", "button", "image", "checkbox", "radio")) continue
            out[name] = ATTR_VALUE.find(tag)?.groupValues?.get(1)?.let(::unescape) ?: ""
        }
        return out
    }

    private val PAGE = Regex("""__doPostBack\((?:&#39;|')ctl00\${'$'}MainContent\${'$'}gvWebparts(?:&#39;|'),(?:&#39;|')Page\${'$'}(\d+)(?:&#39;|')\)""")

    /** Номера страниц пейджера, на которые есть ссылки (текущая - без ссылки). */
    fun pages(html: String): List<Int> = PAGE.findAll(html).mapNotNull { it.groupValues[1].toIntOrNull() }.distinct().sorted().toList()

    private val SELECTED = Regex("""<option\s+selected="selected"\s+value="(\d+)"""")

    /** Регион, выбранный в списке на этой странице (проверка, что таблица - того региона); null - не нашли. */
    fun selectedCity(html: String): Int? {
        val i = html.indexOf("MainContent_DropCompany")
        if (i < 0) return null
        val end = html.indexOf("</select>", i).takeIf { it > 0 } ?: return null
        return SELECTED.find(html.substring(i, end))?.groupValues?.get(1)?.toIntOrNull()
    }

    fun unescape(s: String): String = s.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<")
        .replace("&gt;", ">").replace("&amp;", "&")

    const val GRID = "ctl00\$MainContent\$gvWebparts"
    const val CITY = "ctl00\$MainContent\$DropCompany"
    const val FROM = "ctl00\$MainContent\$txtFromDate"
    const val TO = "ctl00\$MainContent\$txtToDate"
    const val SEARCH = "ctl00\$MainContent\$btn_search"
    /** Подпись кнопки поиска на странице (value кнопки, обязательна для EventValidation). */
    const val SEARCH_LABEL = "ابحث"
}
