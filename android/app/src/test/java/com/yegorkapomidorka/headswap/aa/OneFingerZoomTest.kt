package com.yegorkapomidorka.headswap.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OneFingerZoomTest {
    private val out = ArrayList<String>()
    private val zoom = OneFingerZoom({ 1280 }) { a, x, y, px, py ->
        out += if (px == 0 && py == 0) "$a $x,$y" else "$a $x,$y $px,$py"
    }
    private val down = AapMessages.TOUCH_DOWN
    private val up = AapMessages.TOUCH_UP
    private val move = AapMessages.TOUCH_MOVE

    private fun tap(x: Int, y: Int, t: Long) {
        zoom.onTouch(down, x, y, 0, 0, t)
        zoom.onTouch(up, x, y, 0, 0, t + 80)
    }

    @Test fun sidewaysDragAfterTapIsAPanNotAZoom() {
        tap(400, 300, 0)
        out.clear()
        zoom.onTouch(down, 400, 300, 0, 0, 150)
        zoom.onTouch(move, 430, 305, 0, 0, 170)                    // вбок больше, чем вниз
        zoom.onTouch(move, 480, 306, 0, 0, 190)
        zoom.onTouch(up, 480, 306, 0, 0, 300)
        assertEquals(listOf("0 400,300", "2 430,305", "2 480,306", "1 480,306"), out)
        assertEquals(0, zoom.pinches)
    }

    @Test fun heldSecondTapIsSentWithoutWaitingForLift() {
        tap(400, 300, 0)
        out.clear()
        zoom.onTouch(down, 400, 300, 0, 0, 150)
        zoom.onTouch(move, 402, 301, 0, 0, 300)                    // ещё рано: ждём
        assertEquals(emptyList<String>(), out)
        zoom.onTouch(move, 402, 301, 0, 0, 150 + OneFingerZoom.HOLD_MS)
        assertEquals(listOf("0 400,300"), out)
        zoom.onTouch(up, 402, 301, 0, 0, 900)
        assertEquals(listOf("0 400,300", "1 402,301"), out)
        assertEquals(0, zoom.pinches)
    }

    @Test fun mostlyVerticalDragAfterTapIsStillAZoom() {
        tap(640, 344, 0)
        zoom.onTouch(down, 640, 344, 0, 0, 150)
        zoom.onTouch(move, 650, 400, 0, 0, 170)                    // вниз больше, чем вбок
        assertEquals(1, zoom.pinches)
    }

    @Test fun pinchNearEdgeStillHasRoomToZoomIn() {
        tap(1171, 621, 0)                                          // как в логе 2026-11-27: у правого края
        out.clear()
        zoom.onTouch(down, 1171, 621, 0, 0, 200)
        zoom.onTouch(move, 1171, 861, 0, 0, 260)                   // вниз на 240 px: пальцы должны разойтись в e² раз
        val last = out.last().split(" ", ",").drop(1).map(String::toInt)
        val spread = last[2] - last[0]
        assertTrue("spread=$spread", spread >= 600)                // раньше упиралось в 214
        assertTrue(last[0] >= 1 && last[2] <= 1278)
    }

    @Test fun singleTapPassesThrough() {
        tap(400, 300, 0)
        assertEquals(listOf("0 400,300", "1 400,300"), out)
    }

    @Test fun dragPassesThrough() {
        zoom.onTouch(down, 400, 300, 0, 0, 0)
        zoom.onTouch(move, 450, 320, 0, 0, 50)
        zoom.onTouch(up, 450, 320, 0, 0, 400)
        assertEquals(listOf("0 400,300", "2 450,320", "1 450,320"), out)
    }

    @Test fun doubleTapWithoutDragStaysTwoTaps() {
        tap(400, 300, 0)
        tap(405, 302, 200)
        assertEquals(listOf("0 400,300", "1 400,300", "0 405,302", "1 405,302"), out)
        assertEquals(0, zoom.pinches)
    }

    @Test fun doubleTapDragDownZoomsIn() {
        tap(640, 344, 0)
        out.clear()
        zoom.onTouch(down, 640, 344, 0, 0, 200)
        assertTrue(out.isEmpty())                                  // решение ещё не принято
        zoom.onTouch(move, 640, 350, 0, 0, 220)                    // меньше START_PX: ждём
        assertTrue(out.isEmpty())
        zoom.onTouch(move, 640, 464, 0, 0, 260)                    // вниз на 120 px
        zoom.onTouch(up, 640, 464, 0, 0, 400)
        assertEquals(1, zoom.pinches)
        assertEquals("0 540,344", out[0])                          // первый палец
        assertEquals("261 540,344 740,344", out[1])                // POINTER_DOWN индекс 1
        val half = (100 * Math.E).toInt()                          // 271: пальцы разошлись в e раз
        assertEquals("2 ${640 - half},344 ${640 + half},344", out[2])
        assertEquals("262 ${640 - half},344 ${640 + half},344", out[3])   // POINTER_UP индекс 1
        assertEquals("1 ${640 - half},344", out[4])
        assertEquals(5, out.size)
    }

    @Test fun dragUpZoomsOutAndPinchStaysInsideFrame() {
        tap(30, 344, 0)
        out.clear()
        zoom.onTouch(down, 30, 344, 0, 0, 100)
        zoom.onTouch(move, 30, 100, 0, 0, 150)                     // вверх: пальцы сходятся
        val parts = out.map { it.split(" ", ",").drop(1).map(String::toInt) }
        for (p in parts) for (v in p.filterIndexed { i, _ -> i % 2 == 0 }) assertTrue("x=$v", v in 1..1278)
        assertTrue(out.last().startsWith("2 "))
    }

    @Test fun slowSecondTapIsNormal() {
        tap(400, 300, 0)
        zoom.onTouch(down, 400, 300, 0, 0, 1000)                   // позже DOUBLE_GAP_MS
        assertEquals("0 400,300", out.last())
    }

    @Test fun farSecondTapIsNormal() {
        tap(400, 300, 0)
        zoom.onTouch(down, 700, 300, 0, 0, 150)
        assertEquals("0 700,300", out.last())
    }

    @Test fun realSecondFingerFlushesPendingDown() {
        tap(400, 300, 0)
        out.clear()
        zoom.onTouch(down, 400, 300, 0, 0, 150)
        zoom.onTouch(OneFingerZoom.POINTER_DOWN_1, 400, 300, 600, 300, 170)
        assertEquals(listOf("0 400,300", "261 400,300 600,300"), out)
    }

    @Test fun lostUpClosesPinchBeforeNextDown() {
        tap(640, 344, 0)
        zoom.onTouch(down, 640, 344, 0, 0, 100)
        zoom.onTouch(move, 640, 400, 0, 0, 150)
        out.clear()
        zoom.onTouch(down, 200, 200, 0, 0, 5000)
        assertTrue(out[0].startsWith("262 "))
        assertTrue(out[1].startsWith("1 "))
        assertEquals("0 200,200", out[2])
    }
}
