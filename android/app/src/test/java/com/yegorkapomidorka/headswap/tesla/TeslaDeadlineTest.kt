package com.yegorkapomidorka.headswap.tesla

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** 11 R2: клиент, который шлёт по байту реже таймаута чтения, не держит нить дольше общего срока запроса. */
class TeslaDeadlineTest {
    private val saved = TeslaWeb.requestDeadlineMs
    private lateinit var server: ServerSocket

    @Before fun setUp() {
        server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        TeslaWeb.requestDeadlineMs = 400
    }

    @After fun tearDown() {
        TeslaWeb.requestDeadlineMs = saved
        server.close()
    }

    @Test
    fun slowClientCutAtDeadline() {
        val client = Socket(InetAddress.getLoopbackAddress(), server.localPort)
        val drip = thread(isDaemon = true) {
            try {
                val out = client.getOutputStream()
                while (true) { out.write('G'.code); out.flush(); Thread.sleep(150) }
            } catch (_: Exception) { }
        }
        val sock = server.accept()
        sock.soTimeout = 10_000
        val t0 = System.nanoTime()
        val req = TeslaWeb.withDeadline(sock) { TeslaWeb.readRequest(java.io.BufferedInputStream(sock.getInputStream())) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertNull(req)
        assertTrue("held $ms ms", ms < 2_000)
        assertTrue(sock.isClosed)
        client.close()
        drip.join(1_000)
    }

    @Test
    fun normalRequestReadsHost() {
        val client = Socket(InetAddress.getLoopbackAddress(), server.localPort)
        client.getOutputStream().apply { write("GET /state?k=x HTTP/1.1\r\nhost: 192.168.43.1:8686\r\n\r\n".toByteArray()); flush() }
        val sock = server.accept()
        val req = TeslaWeb.withDeadline(sock) { TeslaWeb.readRequest(java.io.BufferedInputStream(sock.getInputStream())) }
        assertEquals("/state?k=x", req?.target)
        assertEquals("192.168.43.1:8686", req?.host)
        client.close(); sock.close()
    }
}
