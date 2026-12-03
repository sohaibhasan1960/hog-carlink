package com.yegorkapomidorka.headswap.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Tcp6RoundTest {
    @Test fun sameCarRetryingMidSetStartsOver() = assertTrue(Tcp6Round.restart(dupChannel = true, samePeer = true, accepted = 3, total = 6))

    @Test fun completeSetIsNeverReset() = assertFalse(Tcp6Round.restart(dupChannel = true, samePeer = true, accepted = 6, total = 6))

    @Test fun strangerCannotResetTheSet() = assertFalse(Tcp6Round.restart(dupChannel = true, samePeer = false, accepted = 3, total = 6))

    @Test fun newChannelIsNormalProgress() = assertFalse(Tcp6Round.restart(dupChannel = false, samePeer = true, accepted = 3, total = 6))
}
