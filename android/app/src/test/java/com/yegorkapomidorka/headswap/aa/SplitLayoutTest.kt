package com.yegorkapomidorka.headswap.aa

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SplitLayoutTest {
    private val l = SplitLayout(1280, 688)

    @Test
    fun stripIsAThirdOnTheLeftAndMainTakesTheRest() {
        assertEquals(424, l.stripW)
        assertEquals(SplitLayout.Rect(0, 0, 424, 688), l.strip)
        assertEquals(SplitLayout.Rect(424, 0, 856, 688), l.main)
        val r = SplitLayout(1280, 688, stripLeft = false)
        assertEquals(SplitLayout.Rect(856, 0, 424, 688), r.strip)
        assertEquals(SplitLayout.Rect(0, 0, 856, 688), r.main)
    }

    @Test
    fun viewportFlipsY() {
        val t = SplitLayout(100, 50, stripW = 30)
        assertArrayEquals(intArrayOf(0, 0, 30, 50), t.viewport(t.strip))
        assertArrayEquals(intArrayOf(10, 30, 5, 10), t.viewport(SplitLayout.Rect(10, 10, 5, 10)))
    }

    @Test
    fun windowTexCoordsStayInsideTheCrop() {
        val crop = VideoCrop(0f, 0.044f, 1f, 1f)
        val u = SplitLayout(1280, 688, stripW = 320, windowX = 640).aaWindowU(crop)
        assertEquals(0.5f, u[0], 1e-6f)
        assertEquals(0.75f, u[1], 1e-6f)
        val c2 = VideoCrop(0.1f, 0f, 0.9f, 1f)
        val u2 = SplitLayout(1000, 500, stripW = 500).aaWindowU(c2)
        assertEquals(0.1f, u2[0], 1e-6f)
        assertEquals(0.5f, u2[1], 1e-6f)
    }

    @Test
    fun hitsMapToAaFrameOrMushafArea() {
        val w = SplitLayout(1280, 688, stripW = 424, windowX = 100)
        assertEquals(SplitLayout.Hit.Aa(10, 20), w.hit(10, 20))
        assertEquals(SplitLayout.Hit.Mushaf(0, 30), w.hit(424, 30))
        assertEquals(SplitLayout.Hit.Mushaf(855, 687), w.hit(1279, 687))
        val r = SplitLayout(1280, 688, stripLeft = false)
        assertEquals(SplitLayout.Hit.Aa(0, 5), r.hit(856, 5))
        assertEquals(SplitLayout.Hit.Mushaf(10, 5), r.hit(10, 5))
    }

    @Test
    fun gestureStaysWithTheTargetChosenOnDown() {
        val router = SplitTouchRouter()
        // MOVE без DOWN (раздел включили посреди жеста на карте) - AA, чтобы он получил свой UP
        assertEquals(SplitLayout.Hit.Aa(10, 10), router.route(l, 2, 10, 10))
        assertEquals(SplitLayout.Hit.Aa(10, 10), router.route(l, 0, 10, 10))
        // палец уехал на мусхаф - жест всё ещё у AA, прижат к краю полосы
        assertEquals(SplitLayout.Hit.Aa(423, 40), router.route(l, 2, 900, 40))
        assertEquals(SplitLayout.Hit.Aa(423, 40), router.route(l, 1, 900, 40))
        assertEquals(SplitLayout.Hit.Mushaf(76, 40), router.route(l, 0, 500, 40))
        assertEquals(SplitLayout.Hit.Mushaf(0, 40), router.route(l, 2, 100, 40))
        assertEquals(SplitLayout.Hit.Mushaf(0, 40), router.route(l, 3, 100, 40))
        // второй палец на мусхафе: остаток жеста выбрасывается до UP
        assertEquals(SplitLayout.Hit.Mushaf(176, 40), router.route(l, 0, 600, 40))
        assertNull(router.route(l, 5, 700, 40))
        assertNull(router.route(l, 2, 650, 40))
        assertNull(router.route(l, 1, 650, 40))
        assertEquals(SplitLayout.Hit.Mushaf(176, 40), router.route(l, 0, 600, 40))
    }

    @Test(expected = IllegalArgumentException::class)
    fun windowMustFit() {
        SplitLayout(1280, 688, stripW = 424, windowX = 900)
    }

    @Test
    fun mapRightShowsRightEdgeOfAaFrame() {
        val l = SplitLayout.mapRight(1280, 688)
        assertEquals(SplitLayout.Rect(856, 0, 424, 688), l.strip)
        assertEquals(SplitLayout.Rect(0, 0, 856, 688), l.main)
        // AA рисует интерфейс с x=856 (поле UpdateUiConfig), но касания считает от этого поля: левый край полосы - 0
        assertEquals(SplitLayout.Hit.Aa(0, 100), l.hit(856, 100))
        assertEquals(SplitLayout.Hit.Aa(423, 100), l.hit(1279, 100))
        // палец уехал на мусхаф слева - прижат к левому краю полосы
        assertEquals(SplitLayout.Hit.Aa(0, 40), l.toAa(10, 40))
        assertEquals(SplitLayout.Hit.Mushaf(855, 100), l.hit(855, 100))
    }
}
