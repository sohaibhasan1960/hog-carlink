package com.yegorkapomidorka.headswap.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HOG CarLink (обзор 12-12): учёт онбординга (03 R11), «пропущено» отдельно от «сделано» (03 R2), QR-ссылка (03 R14). */
class SetupPrefsTest {
    @Test
    fun skippedIsNotDoneInTheSummary() {
        assertEquals("skipped", OnboardingLog.status(done = false, auto = null, skipped = true))
        assertEquals("manual", OnboardingLog.status(done = true, auto = null, skipped = true))
        assertEquals("auto", OnboardingLog.status(done = true, auto = true, skipped = false))
        assertEquals("unmarked", OnboardingLog.status(done = false, auto = null, skipped = false))
        assertEquals("off", OnboardingLog.status(done = false, auto = false, skipped = false))
    }

    @Test
    fun logsEnterAndExitWithHowAndSeconds() {
        var now = 1_000L
        val lines = mutableListOf<String>()
        val log = OnboardingLog { now }
        log.show(StepId.CONN, "open") { lines += it }
        now += 12_000
        log.show(StepId.CONN, "auto") { lines += it }      // тот же шаг - без строки
        log.show(StepId.TRY, "done") { lines += it }
        now += 3_000
        log.show(null, "skip") { lines += it }
        assertEquals(
            listOf(
                "онбординг: шаг conn вход",
                "онбординг: шаг conn выход how=done sec=12",
                "онбординг: шаг try вход",
                "онбординг: шаг try выход how=skip sec=3",
                "онбординг: чеклист, всего sec=15",
            ),
            lines,
        )
    }

    @Test
    fun summaryHasNoPrivateFields() {
        val text = OnboardingLog.summary(
            "T", "4.1.1", "Honor X 10, Android 15 (API 35)", "aa", ConnKind.HOTSPOT,
            listOf(StepId.AA_DEV to "skipped", StepId.TRY to "auto"), "ALIVE", "ok",
        )
        assertTrue(text.contains("conn: hotspot"))
        assertTrue(text.contains("aa_dev: skipped"))
        assertTrue(text.contains("try: ALIVE"))
        assertTrue(text.contains("wake: ok"))
        for (bad in listOf("ssid", "pass", "mac", "@", "HOG-")) assertFalse(bad, text.lowercase().contains(bad.lowercase()))
        assertFalse(OnboardingLog.summary("T", "v", "p", "aa", ConnKind.CABLE, emptyList(), null, null).contains("wake"))
    }

    @Test
    fun downloadLinksAreRecognized() {
        assertTrue(WifiQrHint.isDownloadLink("https://example.com/carlife.apk"))
        assertTrue(WifiQrHint.isDownloadLink("  HTTP://x"))
        assertTrue(WifiQrHint.isDownloadLink("market://details?id=x"))
        assertFalse(WifiQrHint.isDownloadLink("WIFI:T:WPA;S:car;P:12345678;;"))
        assertFalse(WifiQrHint.isDownloadLink("random text"))
    }
}
