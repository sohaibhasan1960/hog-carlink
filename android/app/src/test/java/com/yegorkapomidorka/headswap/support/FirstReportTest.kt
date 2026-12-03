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

    @Test fun unaskedReportKeepsOnlyTechnicalData() {
        val red = AutoReport.redact("acl dev=50:26:EF:12:34:56\nнамаз: место 31.9876, 35.8765 Amman JO\n" +
            "META манёвр: road=\"ش. علي\" exit=0\nMEDIA_INFO song=\"الصفحة 307\" artist=\"x\"")
        val strict = AutoReport.redactStrict(red)
        org.junit.Assert.assertFalse(strict, strict.contains("50:26:EF"))
        org.junit.Assert.assertFalse(strict, strict.contains("31.9"))
        org.junit.Assert.assertFalse(strict, strict.contains("علي"))
        org.junit.Assert.assertFalse(strict, strict.contains("307"))
        org.junit.Assert.assertTrue(strict, strict.contains("exit=0"))
    }
}
