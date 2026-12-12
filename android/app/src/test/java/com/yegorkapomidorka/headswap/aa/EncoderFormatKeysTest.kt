package com.yegorkapomidorka.headswap.aa

import android.media.MediaFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 02 R4 (KEY_OPERATING_RATE) и 02 R11 (без KEY_LOW_LATENCY на энкодере): ключи реального времени формата энкодера. */
class EncoderFormatKeysTest {
    @Test
    fun levelZeroHasRealtimeOperatingRateAndLatencyButNoLowLatency() {
        val k = AaTranscoder.realtimeKeys(0, "", 30)
        assertEquals(0, k[MediaFormat.KEY_PRIORITY])
        assertEquals(30, k[MediaFormat.KEY_OPERATING_RATE])
        assertEquals(1, k[MediaFormat.KEY_LATENCY])
        assertFalse(k.containsKey(MediaFormat.KEY_LOW_LATENCY))
    }

    @Test
    fun operatingRateIsConfiguredAtTheCeilingNotTheThermalCap() {
        // энкодер, созданный на HOT (цель 15, потолок 30): configure с 30, цель 15 - сразу setParameters после start();
        // молча не принятый setParameters оставит 30, а не «медленные» 15 после остывания
        val t = AaTranscoder(1280, 720, 15, 2_000_000, NoOut, capabilityFps = 30)
        assertEquals(30, t.operatingFpsForTest)
        assertEquals(30, AaTranscoder.realtimeKeys(0, "", t.operatingFpsForTest)[MediaFormat.KEY_OPERATING_RATE])
        assertEquals(30, AaTranscoder(1280, 720, 30, 2_000_000, NoOut).operatingFpsForTest)
    }

    private object NoOut : TranscodeOutput {
        override fun onEncoderConfig(csd: ByteArray) {}
        override fun onEncoderFrame(data: ByteArray, key: Boolean) {}
        override fun onNeedAaKeyFrame() {}
        override fun onTranscodeError(msg: String) {}
    }

    @Test
    fun baiduFormatHasPriorityAndOperatingRateOnly() {
        for (level in listOf(-2, -1)) {
            val k = AaTranscoder.realtimeKeys(level, "", 20)
            assertEquals(mapOf(MediaFormat.KEY_PRIORITY to 0, MediaFormat.KEY_OPERATING_RATE to 20), k)
        }
    }

    @Test
    fun fallbackLevelsStayMinimal() {
        assertTrue(AaTranscoder.realtimeKeys(1, "", 30).isEmpty())
        assertTrue(AaTranscoder.realtimeKeys(2, "", 30).isEmpty())
    }

    @Test
    fun tuningTokensSwitchKeysOff() {
        val k = AaTranscoder.realtimeKeys(0, "norealtime nooprate nolat", 30)
        assertTrue(k.isEmpty())
        assertFalse(AaTranscoder.operatingRateEnabled("nooprate"))
        assertTrue(AaTranscoder.operatingRateEnabled(""))
    }
}
