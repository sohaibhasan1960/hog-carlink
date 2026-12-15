package com.yegorkapomidorka.headswap.quran

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MushafShapeTest {
    @Test fun carWindowAndLauncherTileAreWide() {
        assertTrue(MushafShape.wide(1142, 688))   // окно лаунчера справа от рейки, ID.6
        assertTrue(MushafShape.wide(740, 600))    // большая плашка «2 : 1» рядом с картой
        assertTrue(MushafShape.wide(712, 629))    // она же на стенде ID.6 12-15 (ADR 0084)
    }

    @Test fun phonePortraitAndSquareStayNarrow() {
        assertFalse(MushafShape.wide(1080, 2200))
        assertFalse(MushafShape.wide(600, 600))
        assertFalse(MushafShape.wide(650, 629))   // граница 5 % (ADR 0084)
        assertFalse(MushafShape.wide(500, 0))
    }

    @Test fun carIconColumnKeepsTouchTargets() {
        // столбец значков на машине: кнопка шириной столбца минус поля 2x4 dp - не меньше 48 dp (ADR 0088)
        assertTrue(MushafShape.CAR_CONTROLS_DP - 2 * 4 >= 48)
        assertTrue(MushafShape.CAR_CONTROLS_DP < MushafShape.CONTROLS_DP)
    }
}

