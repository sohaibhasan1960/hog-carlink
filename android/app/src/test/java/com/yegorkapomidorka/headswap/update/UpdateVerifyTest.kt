package com.yegorkapomidorka.headswap.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateVerifyTest {
    @Test fun shortDownloadIsIncomplete() =
        assertEquals(Updater.Verdict.INCOMPLETE, Updater.downloadVerdict(done = 90, size = 100, sum = "aa", want = "aa"))

    @Test fun wrongHashIsRejected() =
        assertEquals(Updater.Verdict.CHECKSUM, Updater.downloadVerdict(done = 100, size = 100, sum = "aa", want = "bb"))

    @Test fun hashCaseDoesNotMatter() =
        assertEquals(Updater.Verdict.OK, Updater.downloadVerdict(done = 100, size = 100, sum = "abcd", want = "ABCD"))

    @Test fun noHashFallsBackToSizeAndSignature() =
        assertEquals(Updater.Verdict.OK, Updater.downloadVerdict(done = 100, size = 100, sum = "aa", want = null))

    @Test fun cachedFileNeedsKnownSizeAndHash() {
        assertTrue(Updater.cachedApkOk(100, 100, "aa") { "aa" })
        assertFalse(Updater.cachedApkOk(100, 0, null) { "aa" })          // размер неизвестен: качаем заново
        assertFalse(Updater.cachedApkOk(100, 100, "bb") { "aa" })
        assertFalse(Updater.cachedApkOk(99, 100, null) { "aa" })
    }

    @Test fun onlyNewerVersionInstalls() {
        assertTrue(Updater.isNewer(124, 123))
        assertFalse(Updater.isNewer(123, 123))
        assertFalse(Updater.isNewer(122, 123))
    }
}
