package com.yegorkapomidorka.headswap.dex

import com.yegorkapomidorka.headswap.dex.WirelessDebugAuto.Off
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR 0071: правила автоматической беспроводной отладки. */
class WirelessDebugAutoTest {
    @Test fun turnsOnOnlyWhenAllowedOffAndOnWifi() {
        assertTrue(WirelessDebugAuto.shouldTurnOn(enabled = true, canWrite = true, debugOn = false, wifi = true))
        assertFalse("switched off by the user", WirelessDebugAuto.shouldTurnOn(false, true, false, true))
        assertFalse("no grant yet: first activation is manual", WirelessDebugAuto.shouldTurnOn(true, false, false, true))
        assertFalse("already on: not ours, never touched", WirelessDebugAuto.shouldTurnOn(true, true, true, true))
        assertFalse("no Wi-Fi: Android keeps it off anyway", WirelessDebugAuto.shouldTurnOn(true, true, false, false))
    }

    @Test fun turnsOffOnlyWhatItTurnedOn() {
        assertEquals(Off.TURN_OFF, WirelessDebugAuto.offDecision(ours = true, canWrite = true, debugOn = true, keepRequired = false))
        assertEquals(Off.NOT_OURS, WirelessDebugAuto.offDecision(false, true, true, false))
        assertEquals(Off.ALREADY_OFF, WirelessDebugAuto.offDecision(true, true, false, false))
        assertEquals("Samsung 17 host needs it (ADR 0033)", Off.KEEP_REQUIRED, WirelessDebugAuto.offDecision(true, true, true, true))
        assertEquals(Off.NO_PERMISSION, WirelessDebugAuto.offDecision(true, false, true, false))
    }

    @Test fun autoStartNeedsPairingGrantAndCooldown() {
        val now = 10_000_000L
        assertTrue(WirelessDebugAuto.mayAutoStart(true, true, paired = true, busy = false, now = now, lastAuto = 0))
        assertFalse("never paired: the code is the user's step", WirelessDebugAuto.mayAutoStart(true, true, false, false, now, 0))
        assertFalse(WirelessDebugAuto.mayAutoStart(true, true, true, busy = true, now = now, lastAuto = 0))
        assertFalse(WirelessDebugAuto.mayAutoStart(true, false, true, false, now, 0))
        assertFalse(WirelessDebugAuto.mayAutoStart(false, true, true, false, now, 0))
        assertFalse("inside cooldown", WirelessDebugAuto.mayAutoStart(true, true, true, false, now, now - WirelessDebugAuto.COOLDOWN_MS + 1))
        assertTrue(WirelessDebugAuto.mayAutoStart(true, true, true, false, now, now - WirelessDebugAuto.COOLDOWN_MS))
        assertTrue("clock went back", WirelessDebugAuto.mayAutoStart(true, true, true, false, now, now + 5_000))
    }

    @Test fun markKeptThroughLateNetworkApproval() {
        val now = 50_000_000L
        assertFalse("system reset it, user may still allow", WirelessDebugAuto.forgetMark(Off.ALREADY_OFF, now - 10_000, now))
        assertTrue(WirelessDebugAuto.forgetMark(Off.ALREADY_OFF, now - WirelessDebugAuto.STALE_MS, now))
        assertFalse("kept for the reminder", WirelessDebugAuto.forgetMark(Off.NO_PERMISSION, now - WirelessDebugAuto.STALE_MS, now))
        assertFalse("kept for the switch", WirelessDebugAuto.forgetMark(Off.KEEP_REQUIRED, now - WirelessDebugAuto.STALE_MS, now))
    }

    @Test fun staleMarkOnlyWhenOld() {
        val now = 50_000_000L
        assertFalse(WirelessDebugAuto.stale(0, now))
        assertFalse(WirelessDebugAuto.stale(now - 1_000, now))
        assertTrue(WirelessDebugAuto.stale(now - WirelessDebugAuto.STALE_MS, now))
        assertTrue("clock went back", WirelessDebugAuto.stale(now + 1_000, now))
    }

    @Test fun failedAutoOffIsShownEvenInLauncherModeAndAfterDismiss() {
        assertTrue(WirelessDebugAuto.offExpected(ours = true, keepRequired = false, busy = false))
        assertFalse("user's own: no nagging", WirelessDebugAuto.offExpected(ours = false, keepRequired = false, busy = false))
        assertFalse(WirelessDebugAuto.offExpected(true, false, busy = true))
        assertFalse(WirelessDebugAuto.offExpected(true, keepRequired = true, busy = false))
        assertEquals(AdbExposure.Notice.WIFI_REMINDER, AdbExposure.notice(tcpOpen = false, adbWifi = true, samsungA17 = false,
            desktopMode = true, reminderDismissed = true, offExpected = true))
        assertEquals(AdbExposure.Notice.NONE, AdbExposure.notice(false, true, false, desktopMode = true, reminderDismissed = false, offExpected = false))
        assertEquals(AdbExposure.Notice.NONE, AdbExposure.notice(false, false, false, true, false, offExpected = true))
    }

    @Test fun carNeverRetriesForeverAfterFailures() {
        val now = 10_000_000L
        assertTrue(WirelessDebugAuto.mayAutoStart(true, true, true, false, now, 0, fails = WirelessDebugAuto.MAX_AUTO_FAILS - 1))
        assertFalse(WirelessDebugAuto.mayAutoStart(true, true, true, false, now, 0, fails = WirelessDebugAuto.MAX_AUTO_FAILS))
    }

    @Test fun firstPairingDebugIsOursToTurnOff() {
        assertTrue(WirelessDebugAuto.claim(enabled = true, debugOn = true, firstPairing = true, alreadyOurs = false))
        assertFalse("already paired: user's own", WirelessDebugAuto.claim(true, true, firstPairing = false, alreadyOurs = false))
        assertFalse("switch off", WirelessDebugAuto.claim(false, true, true, false))
        assertFalse("off: nothing to claim", WirelessDebugAuto.claim(true, false, true, false))
        assertFalse(WirelessDebugAuto.claim(true, true, true, alreadyOurs = true))
    }

    @Test fun noWarningCardDuringTheDelayAfterSuccess() {
        assertFalse(WirelessDebugAuto.offExpected(ours = true, keepRequired = false, busy = false, stale = false))
        assertTrue(WirelessDebugAuto.offExpected(ours = true, keepRequired = false, busy = false, stale = true))
    }

    @Test fun carStartsOnlyOnANetworkWhereActivationWorkedBefore() {
        assertFalse(WirelessDebugAuto.mayAutoStart(true, true, true, false, 10_000_000L, 0, fails = 0, knownNet = false))
        assertTrue(WirelessDebugAuto.mayAutoStart(true, true, true, false, 10_000_000L, 0, fails = 0, knownNet = true))
    }

    @Test fun debuggingTurnedOnAtOurRequestIsOurs() {
        val now = 90_000_000L
        assertTrue(WirelessDebugAuto.claim(true, true, firstPairing = false, alreadyOurs = false, requested = true))
        assertTrue(WirelessDebugAuto.requestedRecently(now - 60_000, now))
        assertFalse(WirelessDebugAuto.requestedRecently(now - WirelessDebugAuto.REQUEST_MS, now))
        assertFalse(WirelessDebugAuto.requestedRecently(0, now))
        assertFalse("clock went back", WirelessDebugAuto.requestedRecently(now + 1, now))
    }

    @Test fun oneTapPromptOnlyWhenOneTapIsEnough() {
        assertTrue(ActivationPrompt.shouldPrompt(desktopMode = true, ready = false, paired = true, selfSwitch = true, busy = false))
        assertFalse("Android Auto mode", ActivationPrompt.shouldPrompt(false, false, true, true, false))
        assertFalse("already active", ActivationPrompt.shouldPrompt(true, true, true, true, false))
        assertFalse("needs a pairing code", ActivationPrompt.shouldPrompt(true, false, false, true, false))
        assertFalse("cannot switch debugging itself", ActivationPrompt.shouldPrompt(true, false, true, false, false))
        assertFalse(ActivationPrompt.shouldPrompt(true, false, true, true, busy = true))
    }

    @Test fun resumeWaitOnlyRightAfterActivation() {
        val at = 1_000_000L
        assertTrue(WirelessDebugAuto.resumeFresh(at, at + 30_000))
        assertFalse("stale", WirelessDebugAuto.resumeFresh(at, at + WirelessDebugAuto.RESUME_MS))
        assertFalse("no mark", WirelessDebugAuto.resumeFresh(0L, at))
        assertFalse("clock went back", WirelessDebugAuto.resumeFresh(at, at - 1))
    }

    @Test fun russianFailureLinesAreNotShownToTheUser() {
        assertNull(UserText.shown("За 30 секунд HeadSwap не подтвердил доступ"))
        assertNull(UserText.shown(" "))
        assertNull(UserText.shown(null))
        assertEquals("لا يوجد Wi-Fi", UserText.shown("لا يوجد Wi-Fi"))
        assertNull(UserText.shown("IllegalStateException: Activation requires the main app process"))
    }
}
