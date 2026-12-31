package com.yegorkapomidorka.headswap

import com.yegorkapomidorka.headswap.aa.AaBridgeCore
import com.yegorkapomidorka.headswap.aa.CallStateSource
import com.yegorkapomidorka.headswap.link.CarTransport
import com.yegorkapomidorka.headswap.link.TransportCaps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ГУ закрывает соединение, пока CarLifeSession.start() ещё не закончился (падение 2026-12-29, RejectedExecutionException
 * на главной нити): start() должен тихо закончиться, а onClosed - прийти один раз, по нему сервис ждёт машину снова.
 */
class SessionCloseDuringStartTest {
    /** Транспорт, который по [closeOnStart] рвётся прямо внутри start() - как нить чтения, успевшая раньше таймеров. */
    private class FakeTransport(private val closeOnStart: Boolean) : CarTransport {
        override val caps = TransportCaps.TCP6
        override val label = "test"
        var closed = false
        override fun start(sink: (Int, ByteArray) -> Unit, onWritten: (Int, ByteArray) -> Unit, onClosed: (String) -> Unit) {
            if (closeOnStart) onClosed(EOF)
        }
        override fun send(chan: Int, inner: ByteArray) = Unit
        override fun close() { closed = true }
        override val rxBytes = 0L
        override fun queueSize(chan: Int) = 0
        override val queuedVideoBytes = 0L
        override val queuedVideoFrames = 0
        override val drainBytesPerSec = 0.0
    }

    /** Как PhoneCalls: stop() до start() ничего не снимает, подписка остаётся, если её не снять после. */
    private class FakeCalls : CallStateSource {
        var subscribed = false
        var starts = 0
        var duringStart: () -> Unit = {}
        override fun start(onState: (Int) -> Unit): Boolean {
            starts++
            duringStart()
            subscribed = true
            return true
        }
        override fun stop() { subscribed = false }
    }

    private val reasons = mutableListOf<String>()
    private val calls = FakeCalls()

    private fun session(transport: CarTransport) =
        CarLifeSession(transport, SessionConfig(), AaBridgeCore({ _, _ -> }), calls = calls) { reasons.add(it) }

    @Test fun closeBeforeTimersEndsStartQuietly() {
        val t = FakeTransport(closeOnStart = true)
        session(t).start()                          // без исправления - RejectedExecutionException
        assertEquals(listOf(EOF), reasons)
        assertTrue(t.closed)
        assertEquals("закрытая сессия на звонки не подписывается", 0, calls.starts)
    }

    @Test fun closeWhileSubscribingToCallsLeavesNoSubscription() {
        val s = session(FakeTransport(closeOnStart = false))
        calls.duringStart = { s.close(EOF) }
        s.start()
        assertEquals(listOf(EOF), reasons)
        assertFalse(calls.subscribed)
    }

    @Test fun normalStartStillSubscribesAndClosesOnce() {
        val s = session(FakeTransport(closeOnStart = false))
        s.start()
        assertTrue(calls.subscribed)
        assertTrue(reasons.isEmpty())
        s.close("конец")
        s.close("второй раз")
        assertEquals(listOf("конец"), reasons)
        assertFalse(calls.subscribed)
    }

    private companion object {
        const val EOF = "EOF (ГУ закрыла сокет)"
    }
}
