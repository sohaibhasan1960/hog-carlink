package com.yegorkapomidorka.headswap.support

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RedactTest {
    @Test
    fun macKeepsVendorOnly() = assertEquals(
        "btMAC=50:26:EF:xx:xx:xx done",
        AutoReport.redact("btMAC=50:26:EF:12:AB:9C done"),
    )

    @Test
    fun prayerPlaceRoundedToTenthDegreeWithoutCity() = assertEquals(
        "21:00 намаз: место 31.9, 35.9 JO",
        AutoReport.redact("21:00 намаз: место 31.953, 35.910 Amman JO"),
    )

    @Test
    fun arabicCityFromRealLogRemoved() = assertEquals(
        "11:06 намаз: место 31.9, 35.9 JO",
        AutoReport.redact("11:06 намаз: место 31.994, 35.942 عمّان JO"),
    )

    @Test
    fun newFormatWithoutCityKeepsCountry() = assertEquals(
        "намаз: место 31.9, 35.9 JO",
        AutoReport.redact("намаз: место 31.994, 35.942 JO"),
    )

    @Test
    fun carWifiNameHidden() = assertEquals(
        "QR Wi-Fi машины: сеть «***», пароль 8 симв.",
        AutoReport.redact("QR Wi-Fi машины: сеть «ID.6 Sohaib», пароль 8 симв."),
    )

    @Test
    fun multiLineTextKeepsOtherLines() {
        val r = AutoReport.redact("a\nнамаз: место 31.953, 35.910 Amman JO\nb")
        assertEquals("a\nнамаз: место 31.9, 35.9 JO\nb", r)
    }

    @Test
    fun teslaKeyHidden() {
        val r = AutoReport.redact("Tesla: страница работает: http://192.168.43.1:8686/?k=abcdefgh23456789")
        assertFalse(r.contains("abcdefgh"))
        assertEquals("Tesla: страница работает: http://192.168.43.1:8686/?k=***", r)
    }

    @Test
    fun ordinaryLinesUntouched() {
        val l = "19:58:33.101 MIC phone: блок 10, пик 24219, time 12:30:45"
        assertEquals(l, AutoReport.redact(l))
    }

    // ---------------- HOG G6 (07 R3 шаг 2): синтетические образцы, не из логов пользователей ----------------

    @Test
    fun maneuverRoadHiddenFieldKept() = assertEquals(
        "12:00:00.000 META манёвр: maneuver=TURN -> nextTurn=2 road=\"***\" exit=1",
        AutoReport.redact("12:00:00.000 META манёвр: maneuver=TURN -> nextTurn=2 road=\"Example Street 1\" exit=1"),
    )

    @Test
    fun naviRoadNameHidden() = assertEquals(
        "action=3 nextTurn=2 road=\"***\" total=120m",
        AutoReport.redact("action=3 nextTurn=2 road=\"Sample Avenue\" total=120m"),
    )

    @Test
    fun mediaTitlesHidden() = assertEquals(
        "META -> MEDIA_INFO (x): song=\"***\" artist=\"***\" album=\"***\" duration=200s source=AA",
        AutoReport.redact("META -> MEDIA_INFO (x): song=\"Track A\" artist=\"Singer B\" album=\"Album C\" duration=200s source=AA"),
    )

    @Test
    fun cuidHiddenQuotedAndBare() {
        assertEquals("CarlifeStatisticsInfo{cuid=\"***\" versionName=\"1.0\"}",
            AutoReport.redact("CarlifeStatisticsInfo{cuid=\"abc123def\" versionName=\"1.0\"}"))
        assertEquals("stat cuid=*** n=1", AutoReport.redact("stat cuid=abc123def n=1"))
    }

    @Test
    fun btNameHiddenButNullKept() {
        assertEquals("== HU FEATURE_CONFIG (3 ключей), btAudio=true btName=*** btMAC=50:26:EF:xx:xx:xx",
            AutoReport.redact("== HU FEATURE_CONFIG (3 ключей), btAudio=true btName=My Car 7 btMAC=50:26:EF:01:02:03"))
        val nul = "btAudio=null btName=null btMAC=null"
        assertEquals(nul, AutoReport.redact(nul))
        assertEquals("huBtName=\"***\"", AutoReport.redact("huBtName=\"My Car\""))
    }

    @Test
    fun authValuesHiddenV2PrefixKept() {
        assertEquals("== ГУ ШЛЁТ HU_AUTHEN_REQUEST randomValue=\"2.0;***\" hex=***",
            AutoReport.redact("== ГУ ШЛЁТ HU_AUTHEN_REQUEST randomValue=\"2.0;9f8e7d\" hex=32 2E 30 3B 39 66 ...(+4)"))
        assertEquals("HU_AUTHEN_REQUEST randomValue=2.0;***", AutoReport.redact("HU_AUTHEN_REQUEST randomValue=2.0;20261012"))
        assertEquals("randomValue=\"***\" hex=***", AutoReport.redact("randomValue=\"1\" hex=31"))
        assertEquals("== отвечаю MD_AUTHEN_RESPONSE encryptValue=***", AutoReport.redact("== отвечаю MD_AUTHEN_RESPONSE encryptValue=QUJDRA=="))
    }

    @Test
    fun redactIsIdempotent() {
        val l = "randomValue=\"2.0;x\" hex=32 road=\"r\" cuid=\"c\" btName=n btMAC=null serial=\"s\""
        val once = AutoReport.redact(l)
        assertEquals(once, AutoReport.redact(once))
    }

    @Test
    fun deviceInfoAccessorySerialHidden() = assertEquals(
        "аксессуар: manufacturer=\"Maker\" model=\"CarLife\" description=\"d\" version=\"1\" uri=\"u\" serial=\"***\"",
        AutoReport.redact("аксессуар: manufacturer=\"Maker\" model=\"CarLife\" description=\"d\" version=\"1\" uri=\"u\" serial=\"SN0001\""),
    )

    @Test
    fun strictAloneHidesSerialAndCuid() {
        val s = AutoReport.redactStrict("serial=\"SN0001\" cuid=abc cuid=\"q\"")
        assertFalse(s, s.contains("SN0001") || s.contains("abc") || s.contains("\"q\""))
    }

    @Test
    fun everyHexdumpMaskedOncePerBlock() {
        val dump = com.yegorkapomidorka.headswap.Hex.dump("Track A song".toByteArray() + ByteArray(20), 256).prependIndent("    ")
        val log = listOf("12:00:00.000 RX CMD 0x00010035 MEDIA_INFO len=32", "12:00:00.000     outer: chan=1 len=40") +
            dump.lines() + listOf("12:00:00.100 TX VIDEO 0x00020001 len=10") + "    0000  00 00 00 01 67".let { listOf(it) }
        val out = AutoReport.redactLines(log.asSequence()).toList()
        assertFalse(out.toString(), out.any { "Track" in it || "54 72 61" in it })
        assertEquals(listOf(log[0], log[1], "    [hex скрыт]", "12:00:00.100 TX VIDEO 0x00020001 len=10", "    [hex скрыт]"), out)
    }

    // ---------------- образцы из настоящих форматтеров (синтетические значения) ----------------

    @Test
    fun realFormattersLeaveNoValues() {
        val turn = com.yegorkapomidorka.headswap.aa.AaNavTurn(2, "Example Street", "TURN", 1, null).toString()
        val navi = com.yegorkapomidorka.headswap.aa.NaviTurnInfo(3, 2, "Sample Avenue", 100, 50, 30).toString()
        val media = com.yegorkapomidorka.headswap.aa.CarlifeMediaInfo("AA", "Track A", "Singer B", "Album C", null, 200).toString()
        val stat = com.yegorkapomidorka.headswap.PbText.render(
            com.yegorkapomidorka.headswap.PbWriter().string(1, "cuid0001xyz").string(2, "1.0").toByteArray(),
            com.yegorkapomidorka.headswap.Schemas.statisticsInfo)
        val mi = com.yegorkapomidorka.headswap.PbText.render(
            com.yegorkapomidorka.headswap.PbWriter().string(1, "AA").string(2, "Track A").string(3, "Singer B").toByteArray(),
            com.yegorkapomidorka.headswap.Schemas.mediaInfo)
        val nt = com.yegorkapomidorka.headswap.PbText.render(
            com.yegorkapomidorka.headswap.PbWriter().int32(1, 3).string(3, "Sample Avenue").toByteArray(),
            com.yegorkapomidorka.headswap.Schemas.naviNextTurnInfo)
        val trip = "Trip: манёвр TURN cue=\"Turn onto Example Street\" дорога=\"Example Street\" до манёвра 100 м"
        for (l in listOf(turn, navi, media, stat, mi, nt, trip)) {
            val r = AutoReport.redact(l)
            for (secret in listOf("Example", "Sample", "Track", "Singer", "Album C", "cuid0001")) assertFalse("$l -> $r", r.contains(secret))
        }
        assertEquals("1.0", Regex("versionName=\"([^\"]*)\"").find(AutoReport.redact(stat))!!.groupValues[1])
    }

    @Test
    fun displayNameAndOtherKeysUntouched() {
        val l = "display_name=\"HeadSwap\" iface=\"wlan0\" model=\"CarLife\""
        assertEquals(l, AutoReport.redact(l))
    }
}
