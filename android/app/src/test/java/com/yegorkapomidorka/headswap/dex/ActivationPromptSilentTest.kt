package com.yegorkapomidorka.headswap.dex

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HOG (ADR 0071, поправка 2026-12-22): тихая активация дома после загрузки или обновления. */
class ActivationPromptSilentTest {
    private fun allowed(desktop: Boolean = true, ready: Boolean = false, paired: Boolean = true, selfSwitch: Boolean = true,
                        busy: Boolean = false, knownNet: Boolean = true, wifi: Boolean = true, carSession: Boolean = false,
                        playing: Boolean = false) =
        ActivationPrompt.silentAllowed(desktop, ready, paired, selfSwitch, busy, knownNet, wifi, carSession, playing)

    @Test fun startsSilentlyOnAKnownNetworkWhenAccessIsLost() = assertTrue(allowed())

    @Test fun neverWhereTheOneTapPromptWouldNotFinishEither() {
        assertFalse("not the desktop mode", allowed(desktop = false))
        assertFalse("access already ready", allowed(ready = true))
        assertFalse("no pairing yet: a code is needed", allowed(paired = false))
        assertFalse("cannot switch wireless debugging itself", allowed(selfSwitch = false))
        assertFalse("an attempt is running", allowed(busy = true))
    }

    @Test fun neverOnAnUnknownNetworkOrWithoutWifi() {
        assertFalse("Android would ask to allow this network", allowed(knownNet = false))
        assertFalse(allowed(wifi = false))
    }

    @Test fun neverRestartsTheAppUnderARunningCarSessionOrAdhan() {
        assertFalse(allowed(carSession = true))
        assertFalse(allowed(playing = true))
    }
}
