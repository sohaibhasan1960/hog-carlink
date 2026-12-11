package com.yegorkapomidorka.headswap.update

import com.yegorkapomidorka.headswap.update.UpdateLogic.Asset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateLogicTest {
    @Test
    fun parsesVersionsWithPrefixAndSuffix() {
        assertEquals(listOf(1, 1, 10), UpdateLogic.parseVersion("1.1.10"))
        assertEquals(listOf(1, 1, 10), UpdateLogic.parseVersion("v1.1.10"))
        assertEquals(listOf(1, 1, 10), UpdateLogic.parseVersion("1.1.10-cx5test1"))
        assertEquals(listOf(2), UpdateLogic.parseVersion("2"))
        assertNull(UpdateLogic.parseVersion("?"))
        assertNull(UpdateLogic.parseVersion(""))
    }

    @Test
    fun comparesNumericallyNotAsStrings() {
        assertTrue(UpdateLogic.isNewer("1.1.10", "1.1.9"))
        assertFalse(UpdateLogic.isNewer("1.1.9", "1.1.10"))
        assertTrue(UpdateLogic.isNewer("1.2", "1.1.10"))
        assertTrue(UpdateLogic.isNewer("2.0.0", "1.9.9"))
        assertFalse(UpdateLogic.isNewer("1.1.10", "1.1.10"))
        assertFalse(UpdateLogic.isNewer("1.2", "1.2.0"))
        assertTrue(UpdateLogic.isNewer("1.2.0.1", "1.2"))
    }

    @Test
    fun testBuildSuffixIsIgnored() {
        // тестовая сборка 1.1.10-cx5test1 не считает релиз 1.1.10 обновлением, а 1.1.11 - считает
        assertFalse(UpdateLogic.isNewer("1.1.10", "1.1.10-cx5test1"))
        assertTrue(UpdateLogic.isNewer("1.1.11", "1.1.10-cx5test1"))
        // HOG CarLink: номер сборки -hog.N
        assertTrue(UpdateLogic.isNewer("2.6.0-hog.5", "2.6.0-hog.4"))
        assertFalse(UpdateLogic.isNewer("2.6.0-hog.4", "2.6.0-hog.4"))
        assertFalse(UpdateLogic.isNewer("2.6.0-hog.3", "2.6.0-hog.4"))
        assertTrue(UpdateLogic.isNewer("2.6.1-hog.1", "2.6.0-hog.9"))
        assertTrue(UpdateLogic.isNewer("v2.6.0-hog.10", "2.6.0-hog.9"))
    }

    @Test
    fun unparsableVersionIsNeverNewer() {
        assertFalse(UpdateLogic.isNewer("latest", "1.1.10"))
        assertFalse(UpdateLogic.isNewer("1.1.11", "?"))
    }

    @Test
    fun versionFromTag() {
        assertEquals("1.1.10", UpdateLogic.versionFromTag("v1.1.10"))
        assertEquals("1.1.10", UpdateLogic.versionFromTag("1.1.10"))
    }

    @Test
    fun picksApkByNameThenSingleApk() {
        val apk = Asset("hog-carlink-1.1.11.apk", "https://x/a.apk", 3_000_000, "sha256:00")
        val other = Asset("hog-carlink-1.1.11.apk.sha256", "https://x/a.sha", 64, null)
        assertEquals(apk, UpdateLogic.pickApk(listOf(other, apk), "1.1.11"))
        val renamed = Asset("Headswap.apk", "https://x/h.apk", 3_000_000, null)
        assertEquals(renamed, UpdateLogic.pickApk(listOf(renamed, other), "1.1.11"))
        assertNull(UpdateLogic.pickApk(listOf(other), "1.1.11"))
        // два APK с чужими именами: какой ставить, непонятно
        assertNull(UpdateLogic.pickApk(listOf(renamed, renamed.copy(name = "debug.apk")), "1.1.11"))
    }

    @Test
    fun sha256FromGithubDigest() {
        val hex = "6A29D0035349124C850A1FFFDB676161987C047E2B7DE78F31F41A2390943E11"
        assertEquals(hex.lowercase(), UpdateLogic.sha256("sha256:$hex"))
        assertNull(UpdateLogic.sha256(null))
        assertNull(UpdateLogic.sha256("md5:abc"))
        assertNull(UpdateLogic.sha256("sha256:abc"))
    }

    @Test
    fun tagFromRedirectLocation() {
        assertEquals("v1.1.11", UpdateLogic.tagFromLocation("https://github.com/sohaibhasan1960/hog-carlink/releases/tag/v1.1.11"))
        assertNull(UpdateLogic.tagFromLocation("https://github.com/sohaibhasan1960/hog-carlink/releases"))
        assertNull(UpdateLogic.tagFromLocation(null))
        assertEquals(
            "https://github.com/sohaibhasan1960/hog-carlink/releases/download/v1.1.11/hog-carlink-1.1.11.apk",
            UpdateLogic.assetUrl("v1.1.11", "1.1.11"),
        )
    }

    @Test
    fun notesAreTrimmedAndCapped() {
        assertEquals("a\n\nb", UpdateLogic.notes("\r\n a\r\n\r\n\r\n\r\nb \r\n"))
        assertEquals("", UpdateLogic.notes(null))
        val long = UpdateLogic.notes("x".repeat(5000))
        assertTrue(long.length <= 1501)
        assertTrue(long.endsWith("…"))
    }

    @Test
    fun checksAtMostEverySixHours() {
        val h = 3600_000L
        val last = 100 * h
        assertFalse(UpdateLogic.shouldCheck(false, 0, last))
        assertTrue(UpdateLogic.shouldCheck(true, 0, last))
        assertFalse(UpdateLogic.shouldCheck(true, last, last + 5 * h))
        assertTrue(UpdateLogic.shouldCheck(true, last, last + 6 * h))
        // часы перевели назад: не ждать 6 часов от «будущей» отметки
        assertTrue(UpdateLogic.shouldCheck(true, last, last - h))
    }

    @Test
    fun failedCheckRetriesInAnHour() {
        // Updater после ошибки пишет lastCheck = now - CHECK_INTERVAL_MS + RETRY_MS
        val now = 1_000_000_000L
        val last = now - UpdateLogic.CHECK_INTERVAL_MS + UpdateLogic.RETRY_MS
        assertFalse(UpdateLogic.shouldCheck(true, last, now + UpdateLogic.RETRY_MS - 1))
        assertTrue(UpdateLogic.shouldCheck(true, last, now + UpdateLogic.RETRY_MS))
    }

    @Test
    fun hogTestBuildIsNotReplacedBySameHogRelease() {
        // HOG: 4.1.1-hog.55-test1 (vc 134) на руках - опубликованный hog.55 обновлением не предлагается, hog.56 - да
        assertEquals(55, UpdateLogic.hogBuild("4.1.1-hog.55-test1"))
        assertFalse(UpdateLogic.isNewer("4.1.1-hog.55", "4.1.1-hog.55-test1"))
        assertTrue(UpdateLogic.isNewer("4.1.1-hog.56", "4.1.1-hog.55-test1"))
    }
}
