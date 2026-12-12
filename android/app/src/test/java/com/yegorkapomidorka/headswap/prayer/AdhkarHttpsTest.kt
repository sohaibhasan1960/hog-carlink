package com.yegorkapomidorka.headswap.prayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 05b §4.7: все адреса записей азкаров - HTTPS (файл азкаров не меняется, проверяется как есть). */
class AdhkarHttpsTest {
    @Test fun bundledUrlsAreHttps() {
        val json = File("src/main/res/raw/adhkar_ar.json").readText()
        val urls = Regex("\"(https?://[^\"]+)\"").findAll(json).map { it.groupValues[1] }.toList()
        assertTrue(urls.isNotEmpty())
        assertTrue(urls.filter { !it.startsWith("https://") }.toString(), urls.all { it.startsWith("https://") })
        assertTrue(Adhkar.SHORT_AUDIO.values.all { it.startsWith("https://") })
    }

    @Test fun userAgentHasNoDeviceDetails() {
        assertEquals("HOG-CarLink/4.1.1-hog.57", AdhkarAudio.userAgent("4.1.1-hog.57"))
        val src = File("src/main/java/com/yegorkapomidorka/headswap/prayer/AdhkarAudio.kt").readText()
        assertTrue(src.contains("setRequestProperty(\"User-Agent\", userAgent())"))
        assertTrue(!src.contains("Build.MODEL") && !src.contains("Build.FINGERPRINT"))
    }

    @Test fun httpIsUpgraded() {
        assertEquals("https://www.hisnmuslim.com/audio/ar/1.mp3", AdhkarAudio.secure("http://www.hisnmuslim.com/audio/ar/1.mp3"))
        assertEquals("https://x/y.mp3", AdhkarAudio.secure("https://x/y.mp3"))
    }
}
