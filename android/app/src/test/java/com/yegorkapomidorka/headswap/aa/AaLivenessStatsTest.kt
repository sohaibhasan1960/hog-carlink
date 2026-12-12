package com.yegorkapomidorka.headswap.aa

import com.yegorkapomidorka.headswap.link.diag.WLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AaLivenessStatsTest {
    private val wl = ArrayList<String>()
    private var now = 1_000L
    private var oldSink: (String) -> Unit = {}

    @Before
    fun setUp() {
        oldSink = WLog.sink
        WLog.sink = { wl += it }
        AaLivenessStats.clock = { now }
        AaLivenessStats.reset()
    }

    @After
    fun tearDown() {
        WLog.sink = oldSink
        AaLivenessStats.reset()
    }

    @Test
    fun firingThenNextSessionVideoIsLogged() {
        // 02 R1: сторож сработал - строка; следующая сессия дошла до видео - строка ok=true с паузой
        AaLivenessStats.onStop(silentMs = 10_500L, livenessMs = 10_000L)
        now += 4_200L
        AaLivenessStats.onVideoStarted()
        assertTrue(wl[0], wl[0].startsWith("WL video aa-liveness-stop silentMs=10500 limitMs=10000 n=1"))
        assertTrue(wl[1], wl[1].startsWith("WL video aa-liveness-next ok=true afterMs=4200"))
        assertEquals(1, AaLivenessStats.fired)
    }

    @Test
    fun nextSessionFailingBeforeVideoIsLoggedOnce() {
        AaLivenessStats.onStop(silentMs = 11_000L, livenessMs = 10_000L)
        now += 1_000L
        AaLivenessStats.onEndedBeforeVideo("видео не началось")
        AaLivenessStats.onVideoStarted()      // уже без пары: не пишется
        assertEquals(2, wl.size)
        assertTrue(wl[1], wl[1].startsWith("WL video aa-liveness-next ok=false afterMs=1000"))
    }

    @Test
    fun noFiringNoLines() {
        AaLivenessStats.onVideoStarted()
        AaLivenessStats.onEndedBeforeVideo("x")
        assertTrue(wl.isEmpty())
    }
}
