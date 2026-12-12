package com.yegorkapomidorka.headswap.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/** HOG G6 (07 R3 шаг 2): копия лога для архива и «поделиться» идёт через очистку. Синтетический лог. */
class LogShareRedactTest {
    @Test
    fun copyTailRedactsEveryLine() {
        val f = File.createTempFile("headswap-test", ".log")
        try {
            f.writeText(
                "12:00:00.000 META манёвр: maneuver=TURN -> nextTurn=2 road=\"Example Street\"\n" +
                    "12:00:00.001 аксессуар: manufacturer=\"Maker\" model=\"CarLife\" serial=\"SN0001\"\n" +
                    "12:00:00.002 WL begin wifi-b bind=0.0.0.0\n",
                Charsets.UTF_8,
            )
            val out = ByteArrayOutputStream()
            LogShare.copyTail(f, out)
            val text = out.toString("UTF-8")
            assertFalse(text, text.contains("Example") || text.contains("SN0001"))
            assertEquals(3, text.trimEnd().lines().size)
            assertEquals("12:00:00.002 WL begin wifi-b bind=0.0.0.0", text.trimEnd().lines()[2])
        } finally {
            f.delete()
        }
    }

    // G10 (решение M1): метка «умер в рейсе» не уходит ни в архив, ни в хвост запроса поддержки, ни в автоотчёт
    @Test
    fun tripMarkerNeverLeavesThePhone() {
        val line = "12:00:00.000 EXIT прошлое завершение 2026-12-12 11:00:00.000: LOW_MEMORY status=0 pid=1 процесс=x " +
            "важность=125 pss=1 МБ rss=1 МБ в_рейсе=1 описание=lmk"
        val f = File.createTempFile("headswap-test", ".log")
        try {
            f.writeText(line + "\n", Charsets.UTF_8)
            val out = ByteArrayOutputStream()
            LogShare.copyTail(f, out)
            val sent = listOf(out.toString("UTF-8"),
                com.yegorkapomidorka.headswap.support.AutoReport.requestTail(f),
                com.yegorkapomidorka.headswap.support.AutoReport.meaningfulTail(f, 60_000, dropTrip = true),
                com.yegorkapomidorka.headswap.support.AutoReport.redact(line))
            for (t in sent) {
                assertFalse(t, t.contains("в_рейсе"))
                // logdiag (low_memory) по-прежнему узнаёт строку
                assertTrue(t, Regex("EXIT прошлое завершение .*LOW_MEMORY").containsMatchIn(t))
            }
        } finally {
            f.delete()
        }
    }

    // G10 (решение Y1): строка о поддержке отчёта LMK в device.txt (уходит в отчёты и архив) не пишется.
    // deviceInfo требует Context, поэтому проверка по исходнику: функция CrashLog там не вызывается.
    @Test
    fun deviceInfoHasNoMemoryKillLine() {
        val src = File("src/main/java/com/yegorkapomidorka/headswap/ui/LogShare.kt").readText(Charsets.UTF_8)
        assertFalse(src.contains("lowMemoryKillReportSupported"))
    }
}
