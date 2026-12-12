package com.yegorkapomidorka.headswap.prayer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Разбор страницы министерства по синтетическому образцу (структура страницы 12.12.2026, времена выдуманы). */
class AwqafTableTest {
    private val html = AwqafTableTest::class.java.getResourceAsStream("/prayer/awqaf_sample.html")!!.readBytes().toString(Charsets.UTF_8)

    private fun hm(h: Int, m: Int) = h * 60 + m

    @Test fun parsesRowsDayFirstAndRestoresAfternoon() {
        val p = AwqafTable.parse(html)
        assertEquals(3, p.days.size)
        val d = p.days[0]
        assertEquals(LocalDate.of(2030, 1, 3), d.date)
        // 12-часовые без «ص/م»: Аср 03:00 -> 15:00, Магриб 05:20 -> 17:20, Иша 06:45 -> 18:45; Зухр 12:05 остаётся
        assertArrayEquals(intArrayOf(hm(5, 10), hm(6, 40), hm(12, 5), hm(15, 0), hm(17, 20), hm(18, 45)), d.minutes)
        // 25/01 - день больше 12: порядок dd/MM, а не MM/dd
        assertEquals(LocalDate.of(2030, 1, 25), p.days[2].date)
    }

    @Test fun rejectsBrokenRows() {
        val p = AwqafTable.parse(html)
        assertTrue(p.bad.toString(), "2030-01-26:order" in p.bad)       // Фаджр позже восхода
        assertTrue(p.bad.toString(), p.bad.any { it.endsWith(":date") })  // 31/02
        assertFalse(p.days.any { it.date == LocalDate.of(2030, 1, 26) })
    }

    @Test fun formFieldsAndPager() {
        val f = AwqafTable.formFields(html)
        assertEquals("FAKE+VIEW/STATE=", f["__VIEWSTATE"])
        assertEquals("FAKE&VALIDATION", f["__EVENTVALIDATION"])
        assertEquals("", f[AwqafTable.FROM])
        assertFalse("кнопки не отправляются сами", AwqafTable.SEARCH in f)
        assertEquals(listOf(2, 3), AwqafTable.pages(html))
        assertEquals(2, AwqafTable.selectedCity(html))
    }

    @Test fun changedMarkupGivesNothing() {
        val p = AwqafTable.parse("<html><table id=\"x\"><tr><td>03/01/2030</td><td>05:10:00</td></tr></table></html>")
        assertTrue(p.days.isEmpty())
        assertNull(AwqafTable.selectedCity("<html></html>"))
    }

    @Test fun millisInJordanTime() {
        val d = AwqafTable.Day(LocalDate.of(2030, 1, 3), intArrayOf(hm(5, 10), hm(6, 40), hm(12, 5), hm(15, 0), hm(17, 20), hm(18, 45)))
        val fajr = java.time.Instant.ofEpochMilli(d.millis()[0]).atZone(ZoneId.of("Asia/Amman")).toLocalTime()
        assertEquals(java.time.LocalTime.of(5, 10), fajr)
    }

    @Test fun to24KeepsAlready24h() {
        assertArrayEquals(intArrayOf(300, 400, 750, 900, 1040, 1125), AwqafTable.to24(intArrayOf(300, 400, 750, 900, 1040, 1125)))
    }
}
