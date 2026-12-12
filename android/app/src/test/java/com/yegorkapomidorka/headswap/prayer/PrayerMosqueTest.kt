package com.yegorkapomidorka.headswap.prayer

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** 04 R12: пункт «مسجد قريب» во вкладке «مواقيت» и его обработчик в медиа-сессии. */
class PrayerMosqueTest {
    private val src = File("src/main/java/com/yegorkapomidorka/headswap/prayer/AdhkarMediaService.kt").readText()

    @Test fun itemIsInTimesBranchAndHandled() {
        val times = src.substring(src.indexOf("TIMES -> {"), src.indexOf("if (parentId.startsWith(JUZ))"))
        assertEquals(1, Regex("PrayerMosque.MEDIA_ID").findAll(times).count())
        assertEquals(1, Regex("mediaId == PrayerMosque.MEDIA_ID").findAll(src).count())
    }

    @Test fun idDoesNotCollideWithPlayerKinds() {
        assert(PrayerPlayer.What.values().none { it.name == PrayerMosque.MEDIA_ID })
        assert(PrayerMosque.MEDIA_ID != AdhkarMediaService.MUSHAF)
    }
}
