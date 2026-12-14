package com.yegorkapomidorka.headswap.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR 0079: сдвиг, начатый на иконке, листает страницу и не открывает приложение; дрожание пальца остаётся тапом. */
class PageSwipeTest {
    @Test fun jitterOfHeadUnitTouchStaysATap() {
        assertFalse(PageSwipe.isSwipe(12f, 5f))
        assertFalse(PageSwipe.isSwipe(-PageSwipe.SWIPE_PX, 0f))
        assertNull(PageSwipe.target(30f, 0f, rtl = true, page = 0, pages = 3))
    }

    @Test fun verticalOrDiagonalDragTurnsNoPageButIsNotATapEither() {
        // из поездки 12-14: 657,536 -> 657,131 и 426,319 -> 874,9
        assertNull(PageSwipe.target(0f, -405f, rtl = true, page = 0, pages = 3))
        assertTrue(PageSwipe.isGesture(0f, -405f))
        assertTrue(PageSwipe.isGesture(448f, -310f))
        // настоящие тапы в той же поездке смещались на 2-8 px
        assertFalse(PageSwipe.isGesture(-2f, 2f))
        assertFalse(PageSwipe.isGesture(-8f, 3f))
    }

    @Test fun rtlRightIsNextLeftIsPrevious() {
        assertEquals(1, PageSwipe.target(150f, 10f, rtl = true, page = 0, pages = 3))
        assertEquals(0, PageSwipe.target(-150f, 10f, rtl = true, page = 1, pages = 3))
    }

    @Test fun ltrLeftIsNext() {
        assertEquals(1, PageSwipe.target(-150f, 0f, rtl = false, page = 0, pages = 3))
    }

    @Test fun swipePastTheEdgeStaysButIsStillNotATap() {
        assertNull(PageSwipe.target(150f, 0f, rtl = true, page = 2, pages = 3))
        assertNull(PageSwipe.target(150f, 0f, rtl = true, page = 0, pages = 1))
        assertTrue(PageSwipe.isGesture(150f, 0f))
    }

    @Test fun tripSwipesThatOpenedAppsAreNowGestures() {
        // DOWN -> UP поездки 12-14, после которых открылись приложения
        for ((dx, dy) in listOf(-317f to 45f, 492f to 91f, -329f to 4f, 552f to 47f)) assertTrue(PageSwipe.isGesture(dx, dy))
    }
}
