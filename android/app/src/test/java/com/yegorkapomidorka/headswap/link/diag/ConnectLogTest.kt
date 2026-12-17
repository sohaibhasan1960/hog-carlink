package com.yegorkapomidorka.headswap.link.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectLogTest {
    private fun run(vararg lines: String, endAfterMs: Long = 5 * 60_000L): ConnectLog.Attempt {
        val c = ConnectLog()
        var t = 1_000L
        for (l in lines) { c.feed(l, t); t += 1_000 }
        return c.finish(1_000L + endAfterMs)!!
    }

    @Test fun noAttemptWithoutStart() {
        val c = ConnectLog()
        c.feed("WL tcp accept t=1", 1)
        assertNull(c.finish(10))
    }

    @Test fun carWifiNeverCame() {
        val a = run("WL trigger car-near src=bt t=0", "WL trigger auto-start t=1", "WL trigger car-wifi-down waitedMs=90000 t=2")
        assertEquals(ConnectLog.Stage.WIFI, a.stage)
        assertEquals("trigger.car-wifi-down", a.error)
        assertTrue(a.isFailure)
    }

    @Test fun joinedButNoConnection() {
        val a = run("WL trigger car-near t=0", "WL net car-available t=1", "WL tcp timeout t=2")
        assertEquals(ConnectLog.Stage.CONNECT, a.stage)
        assertEquals("tcp.timeout", a.error)
        assertEquals("wifi", a.transport)
    }

    @Test fun handshakeStageAndHuFromThisAttempt() {
        val a = run(
            "WL trigger car-near t=0", "WL net car-available t=1", "WL tcp accept t=2",
            "WL hs HU_INFO manufacturer=Desay model=\"ID6 HU\" carlife=2.0.1 t=3",
            "WL hs VIDEO_ENCODER_INIT size=1920x720 fps=30 t=4",
            "WL link session-end transport=tcp6 aliveS=3 why=\"read timeout\" t=5",
        )
        assertEquals(ConnectLog.Stage.VIDEO, a.stage)      // дошло до рукопожатия, не до видео
        assertFalse(a.video)
        assertEquals("Desay", a.huMaker)
        assertEquals("ID6 HU", a.huModel)
        assertEquals("2.0.1", a.carlife)
        assertEquals("1920x720", a.huSize)
        assertEquals("network", a.endClass)
        assertTrue(a.isFailure)
    }

    @Test fun videoIsSuccess() {
        val a = run("WL link session transport=usb-aoa t=0", "WL hs first-video bytes=10 t=1")
        assertTrue(a.video)
        assertEquals("usb", a.transport)
        assertFalse(a.isFailure)
    }

    @Test fun userStopIsNotFailure() {
        val a = run("WL trigger car-near t=0", "WL tcp accept t=1", "WL link session-end why=\"стоп пользователем\" t=2")
        assertTrue(a.stopped)
        assertFalse(a.isFailure)
    }

    @Test fun stopAfterFailedAttemptsIsStillFailure() {
        val a = run(
            "WL trigger car-near t=0", "WL link session transport=tcp6 t=1", "WL link rx-silence t=2",
            "WL link session-end why=eof t=3", "WL link session transport=tcp6 t=4",
            "WL link session-end why=\"стоп пользователем\" t=5",
        )
        assertTrue(a.stopped)
        assertTrue(a.isFailure)
    }

    @Test fun carJustNearbyBrieflyIsNotFailure() {
        assertFalse(run("WL trigger car-near src=bt t=0", endAfterMs = 60_000L).isFailure)
        assertTrue(run("WL trigger car-near src=bt t=0", endAfterMs = 10 * 60_000L).isFailure)
    }

    @Test fun notActivated() {
        val a = run("WL trigger car-near src=bt t=0", "WL trigger no-account src=bt t=1")
        assertEquals(ConnectLog.Stage.ACTIVATION, a.stage)
        assertTrue(a.isFailure)
        val d = run("WL trigger car-near t=0", "WL net car-available t=1", "WL tcp accept t=2", "WL link desktop-not-activated auto=off t=3")
        assertEquals(ConnectLog.Stage.ACTIVATION, d.stage)
        assertEquals("link.desktop-not-activated", d.error)
    }

    @Test fun attemptsCountSessionsAndEarlyFails() {
        val a = run(
            "WL trigger car-near t=0", "WL link session transport=tcp6 t=1", "WL link session-end why=eof t=2",
            "WL link rearm after=early-fail n=1 t=3", "WL link session transport=tcp6 t=4",
        )
        assertEquals(3, a.attempts)
    }

    @Test fun cleanDropsAddressesAndSerials() {
        assertEquals("Desay", ConnectLog.clean("Desay AA:BB:CC:DD:EE:FF", 60))
        assertEquals("HU", ConnectLog.clean("HU 192.168.1.5", 60))
        assertEquals("Model", ConnectLog.clean("Model 1234567890", 60))
        assertEquals("", ConnectLog.clean("-", 60))
        assertEquals("", ConnectLog.clean("\"\"", 60))
        assertEquals("abc", ConnectLog.clean("abcdef", 3))
    }

    @Test fun errorCodeHasOnlySafeCharacters() {
        val a = run("WL trigger car-near t=0", "WL p2p no-ip t=1")
        assertTrue(Regex("^[a-z0-9.-]*$").matches(a.error))
    }

    // 2026-12-17: ГУ пришла через хотспот, телефон в сети машины отверг её («subnet»), рейс не закрылся - отчёта не было
    @Test fun subnetRejectReportsEarlyOnce() {
        val c = ConnectLog()
        c.feed("WL trigger auto-start t=0", 1_000)
        c.feed("WL net car-available iface=wlan0 t=1", 2_000)
        val rej = "WL tcp reject chan=CMD port=7240 peer=10.0.0.5 why=subnet t=2"
        c.feed(rej, 3_000)
        val a = c.earlyFailure(rej, 3_000)!!
        assertTrue(a.early)
        assertTrue(a.isFailure)
        assertEquals(ConnectLog.Stage.CONNECT, a.stage)
        assertEquals("tcp.reject", a.error)
        assertNull("второй раз за попытку не шлём", c.earlyFailure(rej, 4_000))
        val end = c.finish(10 * 60_000L)!!
        assertTrue("конец рейса знает, что отчёт ушёл", end.early && end.isFailure)
    }

    @Test fun otherRejectsAreNotEarly() {
        val c = ConnectLog()
        c.feed("WL trigger auto-start t=0", 1_000)
        assertNull(c.earlyFailure("WL tcp reject chan=CMD port=7240 peer=10.0.0.5 why=dup t=1", 2_000))
        assertNull(c.earlyFailure("WL tcp reject chan=CMD port=7240 peer=10.0.0.5 why=peer t=1", 2_000))
        assertFalse(c.finish(10 * 60_000L)!!.early)
    }

    @Test fun noEarlyWithoutAttemptOrAfterVideo() {
        val rej = "WL tcp reject chan=CMD port=7240 peer=10.0.0.5 why=subnet t=2"
        assertNull("нет попытки", ConnectLog().earlyFailure(rej, 1_000))
        val c = ConnectLog()
        c.feed("WL trigger auto-start t=0", 1_000)
        c.feed("WL hs first-video t=1", 2_000)
        assertNull("видео уже было", c.earlyFailure(rej, 3_000))
    }

    @Test fun nearOnlyDoesNotLatchEarly() {
        val c = ConnectLog()
        c.feed("WL trigger car-near src=bt t=0", 1_000)       // без автостарта и коротко - не отказ
        val rej = "WL tcp reject chan=CMD port=7240 peer=10.0.0.5 why=subnet t=1"
        assertNull(c.earlyFailure(rej, 2_000))
        c.feed("WL trigger auto-start t=2", 3_000)
        assertTrue("флаг не защёлкнулся: позже отчёт возможен", c.earlyFailure(rej, 4_000)!!.early)
    }
}
