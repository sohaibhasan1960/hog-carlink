package com.yegorkapomidorka.headswap.prayer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Ревью F3: настоящий день таблицы министерства (Амман, 12.12.2026, регион 1) - разбор даёт ровно эти времена,
 * и сверка с запасным расчётом его не отбрасывает. Образец - строка страницы как есть (см. комментарий в файле).
 */
class AwqafGoldenTest {
    private val html = AwqafGoldenTest::class.java.getResourceAsStream("/prayer/awqaf_real_amman_2026-12-12.html")!!
        .readBytes().toString(Charsets.UTF_8)

    @Test fun parserReproducesRealDay() {
        val p = AwqafTable.parse(html)
        assertTrue(p.bad.toString(), p.bad.isEmpty())
        assertEquals(1, p.days.size)
        val d = p.days[0]
        assertEquals(LocalDate.of(2026, 12, 12), d.date)
        // 06:00 07:20 12:30 15:15 17:40 19:00
        assertArrayEquals(intArrayOf(360, 440, 750, 915, 1060, 1140), d.minutes)
        assertEquals(1, AwqafTable.selectedCity(html))
    }

    @Test fun realAmmanDayPassesReconcile() {
        val d = AwqafTable.parse(html).days[0]
        val calc = PrayerTimes.fallback(d.date, 31.9539, 35.9106, CalcMethod.JORDAN, Madhab.SHAFI)!!
        val r = PrayerReconcile.check(d.millis(), calc.millis)
        assertNotEquals(PrayerReconcile.diffs(r), PrayerReconcile.Verdict.REJECT, r.verdict)
    }
}
