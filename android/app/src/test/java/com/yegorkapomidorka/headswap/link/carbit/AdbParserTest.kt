package com.yegorkapomidorka.headswap.link.carbit

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class AdbParserTest {
    private fun cnxn() = AdbMsg(CarbitProbe.A_CNXN, 0x01000001, 4096, "host::car\u0000".toByteArray())

    @Test fun headerStartsWithCnxnBytes() {
        val h = cnxn().header()
        assertEquals("434e584e…", CarbitProbe.hex(h, 4))      // как в логе Bestune: 43 4E 58 4E
        assertEquals(24, h.size)
    }

    @Test fun headerAndBodyInSeparateReads() {
        val m = cnxn()
        val p = AdbParser()
        assertEquals(0, p.feed(m.header(), 0, 24).size)
        val got = p.feed(m.payload, 0, m.payload.size)
        assertEquals(1, got.size)
        assertEquals(CarbitProbe.A_CNXN, got[0].cmd)
        assertEquals(4096, got[0].arg1)
        assertArrayEquals(m.payload, got[0].payload)
    }

    @Test fun twoMessagesInOneRead() {
        val a = cnxn()
        val b = AdbMsg(CarbitProbe.A_OPEN, 7, 0, "tcp:10922\u0000".toByteArray())
        val all = a.header() + a.payload + b.header() + b.payload
        val got = AdbParser().feed(all, 0, all.size)
        assertEquals(2, got.size)
        assertEquals("tcp:10922.", CarbitProbe.printable(got[1].payload, 50))
        assertEquals(7, got[1].arg0)
    }

    @Test fun badMagicReportsDesync() {
        val junk = ByteArray(30) { 1 }
        val p = AdbParser()
        assertEquals(0, p.feed(junk, 0, junk.size).size)
        assertNotNull(p.desync)
    }

    @Test fun checksumIsByteSum() {
        assertEquals(0x01 + 0xff, AdbMsg.checksum(byteArrayOf(1, -1)))
    }
}
