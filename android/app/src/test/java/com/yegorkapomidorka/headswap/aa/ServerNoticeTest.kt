package com.yegorkapomidorka.headswap.aa

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerNoticeTest {
    private val repeat = AaConnector.SERVER_NOTICE_REPEAT_MS

    @Test fun firstRefusalShowsTheNotice() = assertTrue(AaConnector.serverNoticeDue(false, 0L, 1_000L))

    @Test fun noRepeatWithinThreeMinutes() = assertFalse(AaConnector.serverNoticeDue(true, 1_000L, 1_000L + repeat - 1))

    @Test fun repeatsWhileServerStaysDown() = assertTrue(AaConnector.serverNoticeDue(true, 1_000L, 1_000L + repeat))
}
