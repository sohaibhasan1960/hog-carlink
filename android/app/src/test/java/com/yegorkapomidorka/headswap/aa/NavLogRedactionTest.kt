package com.yegorkapomidorka.headswap.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** OFI-5: названия улиц из навигации не пишутся в журнал приложения, остаются длина и пустая строка. */
class NavLogRedactionTest {
    @Test
    fun turnInfoHidesRoad() {
        val s = NaviTurnInfo(2, 1, "شارع الملكة رانيا", 900, 120, 30).toString()
        assertFalse(s, s.contains("شارع"))
        assertTrue(s, s.contains("road=\"‹17›\"") && s.contains("remain=120m"))
    }

    @Test
    fun aaTurnHidesRoadButKeepsEmpty() {
        assertTrue(AaNavTurn(1, "Main St", "TURN/RIGHT", null, null).toString().contains("road=\"‹7›\""))
        assertTrue(AaNavTurn(1, "", "DEPART/UNSPECIFIED", null, null).toString().contains("road=\"\""))
    }

    @Test
    fun quotedWithEscapesIsHiddenWhole() {
        assertEquals("{road=\"‹6›\" turn_side=1}", AaMeta.hideQuoted("{road=\"a\\\"b c\" turn_side=1}"))
    }
}
