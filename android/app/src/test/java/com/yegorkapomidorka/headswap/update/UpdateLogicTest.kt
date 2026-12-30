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

    // HOG (ревью 09 R4): без машины ставим сразу; с машиной первое нажатие только предупреждает, второе в 15 с ставит
    @Test
    fun carGateWarnsFirstThenAllowsSecondPressWithinWindow() {
        val now = 1_000_000L
        assertTrue(UpdateLogic.carGate(carRunning = false, lastWarnMs = 0, nowMs = now))
        assertFalse(UpdateLogic.carGate(carRunning = true, lastWarnMs = 0, nowMs = now))
        assertTrue(UpdateLogic.carGate(true, now - 5_000, now))
        assertTrue(UpdateLogic.carGate(true, now - UpdateLogic.CAR_CONFIRM_MS, now))
        assertFalse(UpdateLogic.carGate(true, now - UpdateLogic.CAR_CONFIRM_MS - 1, now))
        // часы перевели назад: старое предупреждение не считается согласием
        assertFalse(UpdateLogic.carGate(true, now + 1_000, now))
    }

    // HOG (ревью 09 R12): уведомление в конце сессии - один раз на версию, не для закрытой плашки, не без новой версии
    @Test
    fun sessionEndNotifiesOncePerVersionAndRespectsDismissed() {
        assertTrue(UpdateLogic.shouldNotify("4.1.1-hog.57", notified = "", dismissed = ""))
        assertFalse(UpdateLogic.shouldNotify(null, "", ""))
        assertFalse(UpdateLogic.shouldNotify("4.1.1-hog.57", notified = "4.1.1-hog.57", dismissed = ""))
        assertFalse(UpdateLogic.shouldNotify("4.1.1-hog.57", notified = "", dismissed = "4.1.1-hog.57"))
        assertTrue(UpdateLogic.shouldNotify("4.1.1-hog.58", notified = "4.1.1-hog.57", dismissed = "4.1.1-hog.57"))
    }

    private fun rel(n: Int, sha: String? = "aa") =
        UpdateLogic.Release("4.1.1-hog.$n", "v4.1.1-hog.$n", "https://example.test/$n", 10, sha, "", "")

    // CAPA-3: сохранённый релиз сверяется с GitHub перед скачиванием
    @Test
    fun withdrawnReleaseIsNotInstalled() {
        val bad = rel(76)
        // hog.76 отозван, последний снова 75 - ставить нечего; с установленной 74 - ставим 75, а не 76
        assertEquals(null, UpdateLogic.toInstall(bad, rel(75), "4.1.1-hog.75"))
        assertEquals(rel(75), UpdateLogic.toInstall(bad, rel(75), "4.1.1-hog.74"))
        // вышло исправление - ставим его
        assertEquals(rel(77), UpdateLogic.toInstall(bad, rel(77), "4.1.1-hog.75"))
    }

    @Test
    fun sameReleaseKeepsKnownChecksumWhenApiIsLimited() {
        assertEquals(rel(76), UpdateLogic.toInstall(rel(76), rel(76, sha = null), "4.1.1-hog.75"))
        // APK перезалили под тем же тегом - верим свежему хэшу
        assertEquals(rel(76, "bb"), UpdateLogic.toInstall(rel(76), rel(76, "bb"), "4.1.1-hog.75"))
    }

    // HOG (09 R12): уведомления выключены (приложение или канал) - версия не помечается, придёт после разрешения
    @Test
    fun versionIsMarkedNotifiedOnlyWhenNotificationIsVisible() {
        assertTrue(UpdateLogic.notificationShown(appEnabled = true, channelEnabled = true))
        assertFalse(UpdateLogic.notificationShown(appEnabled = false, channelEnabled = true))
        assertFalse(UpdateLogic.notificationShown(appEnabled = true, channelEnabled = false))
    }
}
