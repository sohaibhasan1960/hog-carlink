package com.yegorkapomidorka.headswap.aa

import org.junit.Assert.assertEquals
import org.junit.Test

/** 02 R8 / ADR 0055: CRITICAL считается только пока ограничивает и закрывается со спуском статуса. */
class CriticalTrackerTest {
    @Test
    fun passthroughCriticalCountsButHasNoMs() {
        val got = ArrayList<Long>()
        val c = CriticalTracker { got.add(it) }
        // поездка в passthrough: CRITICAL на 10-й минуте 30 с, сессия час - не 50 минут «разгрузки»
        c.update(600_000, critical = true, limiting = false)
        c.update(630_000, critical = false, limiting = false)
        c.close(3_600_000)
        assertEquals(listOf(0L), got)
        assertEquals(1, c.count)
    }

    @Test
    fun transcodeCriticalCountsWhileLimitingAndEndsWhenStatusDrops() {
        val got = ArrayList<Long>()
        val c = CriticalTracker { got.add(it) }
        c.update(0, critical = true, limiting = false)        // первый замер: перекодирование ещё не выключено
        c.update(1_000, critical = true, limiting = true)     // выключено нагревом
        c.update(21_000, critical = true, limiting = true)
        c.update(22_000, critical = false, limiting = true)   // статус ниже CRITICAL: эпизод закрыт
        c.update(500_000, critical = false, limiting = true)
        c.close(900_000)
        assertEquals(listOf(21_000L), got)
    }

    @Test
    fun openEpisodeClosesWithSession() {
        val got = ArrayList<Long>()
        val c = CriticalTracker { got.add(it) }
        c.update(0, critical = true, limiting = true)
        c.update(5_000, critical = true, limiting = true)
        c.close(8_000)
        c.close(9_000)                                         // повторно - ничего
        assertEquals(listOf(8_000L), got)
        assertEquals(1, c.count)
    }
}
