package com.yegorkapomidorka.headswap

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceKeepTest {
    @Test
    fun waitingForCarBetweenAttemptsKeepsService() {
        // пауза после «новая сеть, активируй руками»: linkWaiting=false, но режим по воздуху жив
        assertFalse(ServiceKeep.idle(session = false, host = false, linkWaiting = false, wifiBMode = true, stopRequested = false))
    }

    @Test
    fun liveWorkKeepsService() {
        assertFalse(ServiceKeep.idle(session = true, host = false, linkWaiting = false, wifiBMode = false, stopRequested = false))
        assertFalse(ServiceKeep.idle(session = false, host = true, linkWaiting = false, wifiBMode = false, stopRequested = false))
        assertFalse(ServiceKeep.idle(session = false, host = false, linkWaiting = true, wifiBMode = false, stopRequested = false))
    }

    @Test
    fun nothingToDoOrStoppedLetsServiceGo() {
        assertTrue(ServiceKeep.idle(session = false, host = false, linkWaiting = false, wifiBMode = false, stopRequested = false))
        assertTrue(ServiceKeep.idle(session = false, host = false, linkWaiting = false, wifiBMode = true, stopRequested = true))
    }
}
