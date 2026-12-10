package com.yegorkapomidorka.headswap.aa

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class UiMarginsMessageTest {
    @Test
    fun updateUiConfigCarriesMarginsInField1OfUiConfig() {
        val m = AapMessages.updateUiMargins(16, 16, 0, 856)
        assertEquals(AapMessages.CH_VIDEO, m.chan)
        assertEquals(0x8009, m.type)
        // UpdateUiConfigRequest{1: UiConfig{1: Insets{1:16, 2:16, 3:0, 4:856}}}
        val insets = byteArrayOf(0x08, 16, 0x10, 16, 0x18, 0, 0x20, 0xD8.toByte(), 0x06)
        val ui = byteArrayOf(0x0A, insets.size.toByte()) + insets
        assertArrayEquals(byteArrayOf(0x0A, ui.size.toByte()) + ui, m.payload)
    }
}
