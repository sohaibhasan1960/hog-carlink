package com.yegorkapomidorka.headswap.aa

import com.yegorkapomidorka.headswap.aa.AaLiveness.Act
import org.junit.Assert.assertEquals
import org.junit.Test

class AaLivenessTest {
    private fun d(sincePing: Long, sinceRx: Long, answered: Boolean) = AaLiveness.decide(sincePing, sinceRx, answered, 3_000, 10_000)

    @Test fun pingsEveryInterval() {
        assertEquals(Act.PING, d(3_000, 100, false))
        assertEquals(Act.NONE, d(2_999, 100, false))
    }

    @Test fun frozenPhoneThatAnsweredBeforeIsClosed() = assertEquals(Act.STOP, d(1_000, 10_001, true))

    @Test fun silenceUpToTheLimitIsTolerated() = assertEquals(Act.NONE, d(1_000, 10_000, true))

    @Test fun phoneThatNeverAnsweredPingIsNeverClosed() {
        // статичный экран, телефон без ответа на Ping: только продолжаем пинговать
        assertEquals(Act.PING, d(5_000, 600_000, false))
        assertEquals(Act.NONE, d(1_000, 600_000, false))
    }

    @Test fun disabledDoesNothing() = assertEquals(Act.NONE, AaLiveness.decide(99_999, 99_999, true, 3_000, 0))
}
