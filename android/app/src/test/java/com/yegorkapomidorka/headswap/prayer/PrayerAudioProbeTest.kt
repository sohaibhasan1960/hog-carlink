package com.yegorkapomidorka.headswap.prayer

import com.yegorkapomidorka.headswap.link.diag.WLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 04 R2 / R5 (измерение): поля строки потери фокуса и формат `WL prayer ...`. */
class PrayerAudioProbeTest {
    @After fun reset() {
        PrayerAudioProbe.huPausedAa = null
        PrayerAudioProbe.lastHuKey = null
        PrayerAudioProbe.lastHuKeyAt = 0L
    }

    @Test fun unknownFieldsAreQuestionMarks() {
        val f = PrayerAudioProbe.focusFields(-1, PrayerPlayer.What.ADHAN, 4_200, 10_000, inCar = true).toMap()
        assertEquals("loss", f["type"])
        assertEquals("adhan", f["what"])
        assertEquals(4_200L, f["durMs"])
        assertEquals("?", f["lastKey"])
        assertEquals("?", f["huPausedAa"])
    }

    @Test fun knownKeyAndPause() {
        PrayerAudioProbe.noteHuKey(31, at = 9_000)
        PrayerAudioProbe.huPausedAa = true
        val f = PrayerAudioProbe.focusFields(-2, PrayerPlayer.What.IQAMA, 600, 10_000, inCar = true).toMap()
        assertEquals("loss_transient", f["type"])
        assertEquals(31, f["lastKey"])
        assertEquals(1_000L, f["keyAgoMs"])
        assertEquals(true, f["huPausedAa"])
    }

    @Test fun lossOnlyAndNames() {
        assertTrue(PrayerAudioProbe.isLoss(-3))
        assertFalse(PrayerAudioProbe.isLoss(1))
        assertEquals("nav", PrayerAudioProbe.usageName(12))
        assertEquals("media", PrayerAudioProbe.usageName(1))
        assertEquals("gain_transient_may_duck", PrayerAudioProbe.focusName(3))
    }

    /** Контракт сводки поездки (ADR 0040): WL trip adhan ev=… kind=adhan|iqama loss=none|transient|permanent huPaused=0/1. */
    @Test fun tripContract() {
        assertEquals(null, PrayerAudioProbe.tripFields("start", PrayerPlayer.What.TEST_ADHAN))
        assertEquals(null, PrayerAudioProbe.tripFields("start", PrayerPlayer.What.DHIKR))
        val f = PrayerAudioProbe.tripFields("start", PrayerPlayer.What.ADHAN)!!
        assertEquals("WL trip adhan ev=start kind=adhan loss=none t=0",
            WLog.format(PrayerAudioProbe.TRIP, "adhan", 0, listOf<Pair<String, Any?>>("ev" to "start") + f))
        PrayerAudioProbe.huPausedAa = true
        val cut = PrayerAudioProbe.tripFields("cut", PrayerPlayer.What.IQAMA, PrayerAudioProbe.tripLoss(-1)!!)!!
        assertEquals("WL trip adhan ev=cut kind=iqama loss=permanent huPaused=1 t=0",
            WLog.format(PrayerAudioProbe.TRIP, "adhan", 0, listOf<Pair<String, Any?>>("ev" to "cut") + cut))
        assertEquals("transient", PrayerAudioProbe.tripLoss(-2))
        assertEquals(null, PrayerAudioProbe.tripLoss(-3))
    }

    @Test fun lineFormat() {
        val f = PrayerAudioProbe.focusFields(-1, null, 0, 0, inCar = false)
        val line = WLog.format(PrayerAudioProbe.TAG, "focus-loss", 5, f)
        assertEquals("WL prayer focus-loss type=loss what=- durMs=0 car=false lastKey=? keyAgoMs=? huPausedAa=? t=5", line)
    }
}
