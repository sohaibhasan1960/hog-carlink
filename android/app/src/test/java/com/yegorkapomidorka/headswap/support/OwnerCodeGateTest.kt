package com.yegorkapomidorka.headswap.support

import org.junit.Assert.assertEquals
import org.junit.Test

class OwnerCodeGateTest {
    @Test fun firstMistakesAreFree() = assertEquals(0L, OwnerCodeGate.waitMs(2, 1_000L, 1_000L))

    @Test fun waitStartsAtAMinuteAndDoubles() {
        assertEquals(60_000L, OwnerCodeGate.waitMs(3, 0L, 0L))
        assertEquals(120_000L, OwnerCodeGate.waitMs(4, 0L, 0L))
        assertEquals(30_000L, OwnerCodeGate.waitMs(3, 0L, 30_000L))
        assertEquals(0L, OwnerCodeGate.waitMs(3, 0L, 60_000L))
    }

    @Test fun waitIsCappedAtAnHour() = assertEquals(OwnerCodeGate.MAX_WAIT_MS, OwnerCodeGate.waitMs(50, 0L, 0L))
}
