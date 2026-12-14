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

    @Test fun mostlyVerticalMoveIsNotASwipe() {
        assertFalse(PageSwipe.isSwipe(80f, 120f))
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
        assertTrue(PageSwipe.isSwipe(150f, 0f))
    }
}
