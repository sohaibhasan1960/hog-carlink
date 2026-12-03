package com.yegorkapomidorka.headswap.support

import com.yegorkapomidorka.headswap.link.diag.TripLog
import org.junit.Assert.assertEquals
import org.junit.Test

class TripPercentTest {
    private fun trip(dur: Long, first: Long?, connected: Long) = TripLog.Trip(0, dur, first, 1, connected, true, emptyList())

    @Test fun waitBeforeTheFirstLinkDoesNotCount() = assertEquals(100, TripRecorder.connectedPercent(trip(70_000, 10_000, 60_000)))

    @Test fun dropLowersThePercent() = assertEquals(95, TripRecorder.connectedPercent(trip(610_000, 10_000, 570_000)))

    @Test fun noLinkIsZero() = assertEquals(0, TripRecorder.connectedPercent(trip(60_000, null, 0)))
}
