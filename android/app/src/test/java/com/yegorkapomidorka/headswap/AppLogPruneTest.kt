package com.yegorkapomidorka.headswap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLogPruneTest {
    private val day = 86_400_000L
    private val now = 100 * day

    private fun f(i: Int, ageDays: Long, mb: Long = 1) =
        AppLog.LogFileInfo("hogcarlink-202612%02d.log".format(i), now - ageDays * day, mb * 1024 * 1024)

    @Test fun recentFilesStay() = assertEquals(emptyList<String>(), AppLog.pruneVictims((1..5).map { f(it, 0) }, 0, now))

    @Test fun oldFilesBeyondTheNewestAreRemoved() {
        val files = (1..20).map { f(it, ageDays = if (it <= 10) 10 else 0) }
        val gone = AppLog.pruneVictims(files, 0, now)
        assertTrue(gone.all { it.substringAfter("202612").take(2).toInt() <= 10 })
        assertEquals(6, gone.size)              // 14 новейших остаются; из остальных шести (все старше 3 дней) - удаляются все
    }

    @Test fun totalSizeIsCapped() {
        val files = (1..10).map { f(it, 0, mb = 10) }
        val gone = AppLog.pruneVictims(files, currentBytes = 5L * 1024 * 1024, nowMs = now)
        // текущий 5 МБ + три новейших по 10 МБ = 35 МБ влезают в 40, остальные семь - нет
        assertEquals((1..7).map { "hogcarlink-202612%02d.log".format(it) }.sortedDescending(), gone)
    }
}
