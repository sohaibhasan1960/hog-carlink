package com.yegorkapomidorka.headswap

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugCmdGateTest {
    @Test fun safeCommandsAlwaysPass() = assertTrue(DebugCmdGate.allowed(true, false, false, -1))

    @Test fun usbDebuggingAloneNoLongerEnough() = assertFalse(DebugCmdGate.allowed(false, false, true, -1))

    @Test fun usbDebuggingPlusRecentDevScreenPasses() = assertTrue(DebugCmdGate.allowed(false, false, true, 10 * 60_000L))

    @Test fun devScreenOpenedLongAgoFails() = assertFalse(DebugCmdGate.allowed(false, false, true, DebugCmdGate.WINDOW_MS + 1))

    @Test fun devScreenWithoutUsbDebuggingFails() = assertFalse(DebugCmdGate.allowed(false, false, false, 1_000))

    @Test fun debugBuildPasses() = assertTrue(DebugCmdGate.allowed(false, true, false, -1))
}
