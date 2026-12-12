package com.yegorkapomidorka.headswap.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
