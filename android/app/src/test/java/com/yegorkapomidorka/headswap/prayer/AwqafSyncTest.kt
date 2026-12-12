package com.yegorkapomidorka.headswap.prayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Нагрузка на сайт министерства: не чаще раза в сутки, повтор с удвоением паузы; регионы по месту (ADR 0048). */
class AwqafSyncTest {
    private val day = AwqafSync.DAY_MS

    @Test fun successWaitsAtLeastADayWithJitter() {
        val now = 1_000_000L
        repeat(50) { seed ->
            val next = AwqafSync.nextAfterSuccess(now, Random(seed))
            assertTrue(next - now >= day)
            assertTrue(next - now < day + AwqafSync.JITTER_OK_MS)
        }
        // разные телефоны - разные сроки
        assertTrue((0 until 20).map { AwqafSync.nextAfterSuccess(now, Random(it)) }.toSet().size > 1)
    }

    @Test fun failureBacksOffAndCapsAtADay() {
        val r = Random(1)
        val gaps = (1..8).map { AwqafSync.nextAfterFailure(0L, it, Random(1)) }
        assertTrue(gaps[0] >= 30 * 60_000L && gaps[0] < 34 * 60_000L)
        assertTrue(gaps[1] >= 60 * 60_000L)
        assertTrue(gaps.zipWithNext().all { (a, b) -> b >= a || b >= day })
        assertTrue(AwqafSync.nextAfterFailure(0L, 30, r) <= day + day / 10 + 1)
    }

    @Test fun dueRules() {
        assertTrue(AwqafSync.due(10, 0))
        assertFalse(AwqafSync.due(10, 20))
        // часы ушли назад на неделю - срок недостоверен, можно грузить
        assertTrue(AwqafSync.due(0, 7 * day))
    }

    @Test fun regions() {
        assertEquals(1, AwqafRegions.regionFor(31.9539, 35.9106))   // Амман
        assertEquals(1, AwqafRegions.regionFor(32.07, 36.09))       // Зарка - общий пункт 1
        assertEquals(2, AwqafRegions.regionFor(32.55, 35.85))       // Ирбид
        assertEquals(6, AwqafRegions.regionFor(29.53, 35.01))       // Акаба
        assertEquals(19, AwqafRegions.regionFor(32.51, 38.20))      // Рувейшед
        assertNull(AwqafRegions.regionFor(24.71, 46.67))            // Эр-Рияд
        assertTrue(AwqafRegions.isAmman(31.99, 35.87))
        assertFalse(AwqafRegions.isAmman(32.55, 35.85))
        // регион без Иерусалима: в списке центров его нет
        assertFalse(AwqafRegions.POINTS.any { it.region == 33 })
    }

    /** Свой User-Agent без модели телефона (решение менеджера 2026-12-12) и прежние заголовки формы. */
    @Test fun headersUseGenericUserAgent() {
        val ua = AdhkarAudio.userAgent("4.1.1-hog.57")
        val get = AwqafSync.headers("https://awqaf.gov.jo/ar/Pages/PrayerTime", false, emptyMap(), ua)
        assertEquals("HOG-CarLink/4.1.1-hog.57", get["User-Agent"])
        assertNull(get["Origin"])
        assertNull(get["Cookie"])
        val post = AwqafSync.headers("https://awqaf.gov.jo/ar/Pages/PrayerTime", true, linkedMapOf("a" to "1", "b" to "2"), ua)
        assertEquals("HOG-CarLink/4.1.1-hog.57", post["User-Agent"])
        assertEquals("a=1; b=2", post["Cookie"])
        assertEquals("https://awqaf.gov.jo", post["Origin"])
        val src = java.io.File("src/main/java/com/yegorkapomidorka/headswap/prayer/AwqafSync.kt").readText()
        assertFalse(src.contains("\"Dalvik") || src.contains("Build.MODEL"))
        assertTrue(src.contains("headers(url, form != null, cookies, AdhkarAudio.userAgent())"))
        assertEquals("WL prayer awqaf ua-reject http=403 t=0",
            com.yegorkapomidorka.headswap.link.diag.WLog.format("prayer", AwqafSync.UA_REJECT, 0, listOf<Pair<String, Any?>>("http" to 403)))
    }

    /** Ревью N1: другой регион, чем при прошлой попытке, - загрузка сразу. */
    @Test fun regionChangeIsDue() {
        val now = 10 * day
        assertFalse(AwqafSync.due(now, now + day, 2, 2))
        assertTrue(AwqafSync.due(now, now + day, 6, 1))
        assertFalse("первая попытка - по сроку", AwqafSync.due(now, now + day, 1, 0))
    }

    /** Ревью F2: страница пейджера не того региона - отказ всей загрузки. */
    @Test fun paginatedPageOfOtherRegionRejected() {
        val page = """<select id="MainContent_DropCompany"><option selected="selected" value="1">x</option></select>"""
        AwqafSync.checkRegion(page, 1, 2)
        try {
            AwqafSync.checkRegion(page, 2, 3)
            throw AssertionError("ожидался отказ")
        } catch (e: AwqafSync.RegionMismatch) {
            assertEquals(2, e.want); assertEquals(1, e.got); assertEquals(3, e.page)
        }
        val src = java.io.File("src/main/java/com/yegorkapomidorka/headswap/prayer/AwqafSync.kt").readText()
        assertTrue(src.contains("checkRegion(html, region, page)"))
        assertEquals("WL prayer awqaf region-mismatch want=2 got=1 page=3 t=0",
            com.yegorkapomidorka.headswap.link.diag.WLog.format("prayer", AwqafSync.REGION_MISMATCH, 0,
                listOf<Pair<String, Any?>>("want" to 2, "got" to 1, "page" to 3)))
    }
}
