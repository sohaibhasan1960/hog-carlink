package com.yegorkapomidorka.headswap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 01 R9: замер пауз приёма от ГУ (сессию не закрывает). */
class RxSilenceMeterTest {
    @Test
    fun noBytesYetIsNotCounted() {
        val m = RxSilenceMeter(20_000)
        for (t in 0L..60_000L step 1000) assertNull(m.sample(t, 0))
        assertEquals(0, m.maxGapMs)
    }

    @Test
    fun longestGapAndWatchCrossings() {
        val m = RxSilenceMeter(20_000)
        var bytes = 100L
        var t = 0L
        m.sample(t, bytes)
        // 5 с тишины, потом приём
        repeat(5) { t += 1000; assertNull(m.sample(t, bytes)) }
        bytes += 10; t += 1000
        assertNull(m.sample(t, bytes))
        assertEquals(5_000, m.maxGapMs)
        // 25 с тишины: на 20-й секунде - начало длинной паузы, один раз
        var starts = 0
        repeat(25) {
            t += 1000
            if (m.sample(t, bytes) is RxSilenceMeter.Event.Start) starts++
        }
        assertEquals(1, starts)
        bytes += 10; t += 1000
        assertEquals(RxSilenceMeter.Event.End(26_000), m.sample(t, bytes))
        assertEquals(25_000, m.maxGapMs)
        assertEquals(1, m.overCount)
    }
}
