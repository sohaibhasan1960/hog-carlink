package com.yegorkapomidorka.headswap.aa

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlackFrameWatchTest {
    @Test
    fun reportsOnceAfterTheFrameStaysBlack() {
        val w = BlackFrameWatch(blackMs = 2_500)
        assertNull(w.sample(1_000, black = true))
        assertNull(w.sample(3_000, black = true))
        assertEquals(true, w.sample(3_500, black = true))
        assertNull("one report per black spell", w.sample(4_000, black = true))
        assertEquals(false, w.sample(4_500, black = false))
        assertNull(w.sample(5_000, black = false))
    }

    @Test
    fun aShortBlackFlashIsNotReported() {
        val w = BlackFrameWatch(blackMs = 2_500)
        assertNull(w.sample(0, black = true))
        assertNull(w.sample(2_000, black = true))
        assertNull("a visible frame resets the clock", w.sample(2_400, black = false))
        assertNull(w.sample(2_500, black = true))
        assertNull(w.sample(4_900, black = true))
        assertEquals(true, w.sample(5_000, black = true))
    }

    @Test
    fun rowIsBlackOnlyWhenEveryChannelIsNearZero() {
        val row = ByteBuffer.allocate(4 * 4)
        assertTrue(BlackFrameWatch.rowBlack(row, 4))
        row.put(5, BlackFrameWatch.LEVEL.toByte())
        assertTrue("the filter's soft edge stays black", BlackFrameWatch.rowBlack(row, 4))
        row.put(10, (BlackFrameWatch.LEVEL + 1).toByte())
        assertFalse("one lit pixel means the screen shows something", BlackFrameWatch.rowBlack(row, 4))
        val alphaOnly = ByteBuffer.allocate(4 * 2).put(3, 0xFF.toByte()).put(7, 0xFF.toByte())
        assertTrue("alpha is not colour", BlackFrameWatch.rowBlack(alphaOnly, 2))
    }
}
