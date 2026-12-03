package com.yegorkapomidorka.headswap.support

import com.yegorkapomidorka.headswap.support.AutoReport.Consent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstReportTest {
    @Test fun firstReportGoesWithoutAsking() = assertTrue(AutoReport.sendWithoutAsking(Consent.ASK, firstUsed = false))

    @Test fun laterReportsWaitForTheQuestion() = assertFalse(AutoReport.sendWithoutAsking(Consent.ASK, firstUsed = true))

    @Test fun refusalIsRespected() = assertFalse(AutoReport.sendWithoutAsking(Consent.NO, firstUsed = false))

    @Test fun consentAlwaysSends() = assertTrue(AutoReport.sendWithoutAsking(Consent.YES, firstUsed = true))

    @Test fun earlierUnsentReportsWaitForTheQuestion() = assertFalse(AutoReport.sendWithoutAsking(Consent.ASK, firstUsed = false, hadPending = true))

    @Test fun usbSerialIsHidden() = org.junit.Assert.assertEquals(
        "manufacturer=\"VW\" serial=\"***\"", AutoReport.redact("manufacturer=\"VW\" serial=\"AB12CD\""))
}
