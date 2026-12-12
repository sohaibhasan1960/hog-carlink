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

    // HOG G6 (07 R5 б): без согласия - модель ГУ, версия, причина; ни сводки устройства, ни лога
    @Test fun unaskedReportIsTechnicalCountOnly() {
        val r = AutoReport.unaskedReport("Maker HU serial=\"SN0001\" · usb", "LINK-FAIL usb: нет видео 50:26:EF:12:34:56", "4.1.1")
        org.junit.Assert.assertEquals(
            "HU: Maker HU serial=\"***\" · usb\nversion: 4.1.1\n=== LINK-FAIL usb: нет видео xx:xx:xx:xx:xx:xx\n", r)
        org.junit.Assert.assertFalse(r, r.contains("SN0001"))
        org.junit.Assert.assertFalse(r, r.contains("Android"))
        org.junit.Assert.assertFalse(r, r.contains("==="  + " headswap"))
    }

    @Test fun unaskedReportEmptyHuShowsMark() =
        org.junit.Assert.assertTrue(AutoReport.unaskedReport("", "x", "1").startsWith("HU: ?\n"))

    // HOG G6 (ADR 0040): автоотчёт и запрос в поддержку без строк поездки. Синтетический лог.
    @Test fun autoReportTailDropsTripLines() {
        val f = java.io.File.createTempFile("headswap-trip", ".log")
        try {
            f.writeText(listOf(
                "10:00:00.000 WL tcp ready n=6",
                "10:00:01.000 WL trip video winMs=60000 inFrames=1800 outFrames=1790 idrWaitMs=0 freezeMaxMs=120 mode=pt",
                "10:00:02.000 WL trip summary durS=600 sessions=1 qualified=1",
                "10:00:02.001 ملخص الرحلة: trip-summary sessions=1 drops=0 durS=600",
                "10:00:03.000 WL tripwire x=1",
                "10:00:04.000 сессия: стоп",
            ).joinToString("\n"), Charsets.UTF_8)
            val auto = AutoReport.meaningfulTail(f, 10_000, dropTrip = true)
            org.junit.Assert.assertFalse(auto, auto.contains("WL trip ") || auto.contains("trip-summary"))
            org.junit.Assert.assertTrue(auto, auto.contains("WL tcp ready") && auto.contains("WL tripwire") && auto.contains("сессия: стоп"))
            // запрос в поддержку - тот же фильтр (09 R1 на решении владельца)
            val request = AutoReport.requestTail(f)
            org.junit.Assert.assertFalse(request, request.contains("WL trip ") || request.contains("trip-summary"))
            org.junit.Assert.assertTrue(request, request.contains("WL tcp ready"))
        } finally {
            f.delete()
        }
    }
}
