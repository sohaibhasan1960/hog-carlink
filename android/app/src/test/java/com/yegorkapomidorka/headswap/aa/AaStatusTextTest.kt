package com.yegorkapomidorka.headswap.aa

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AaStatusTextTest {
    @Test fun bridgeTextsAreRecognisedByHome() {
        assertTrue(AaState.isConnected(AaState.ST_CONNECTED))
        assertTrue(AaState.isConnected("${AaState.ST_CONNECTED} (перекодирование)"))
        assertTrue(AaState.isUsbLost("${AaState.ST_USB_LOST}, AA жива 8 с"))
        assertTrue(AaState.isRefused(AaState.ST_REFUSED))
        assertTrue(AaState.isAaDropped(AaState.ST_AA_DROPPED))
    }

    @Test fun otherTextsAreNot() {
        assertFalse(AaState.isConnected("мост: DeX -> CarLife"))
        assertFalse(AaState.isRefused(AaState.ST_AA_DROPPED))
        assertFalse(AaState.isUsbLost("не запущено"))
    }
}
