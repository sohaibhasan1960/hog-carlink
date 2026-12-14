package com.yegorkapomidorka.headswap.quran

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MushafShapeTest {
    @Test fun carWindowAndLauncherTileAreWide() {
        assertTrue(MushafShape.wide(1142, 688))   // окно лаунчера справа от рейки, ID.6
        assertTrue(MushafShape.wide(740, 600))    // большая плашка «2 : 1» рядом с картой
    }

    @Test fun phonePortraitAndSquareStayNarrow() {
        assertFalse(MushafShape.wide(1080, 2200))
        assertFalse(MushafShape.wide(600, 600))
        assertFalse(MushafShape.wide(500, 0))
    }
}

