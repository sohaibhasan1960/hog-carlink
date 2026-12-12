package com.yegorkapomidorka.headswap.link.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR 0040: поля сводки из строк `WL trip …` и старых WL; неизвестное пропускается; рейс переживает смерть процесса. */
class TripLogContractTest {
    private companion object { const val BASE = 1_700_000_000_000L }

    private fun run(vararg lines: Pair<Long, String>): TripLog.Trip {
        val log = TripLog()
        var out: TripLog.Trip? = null
        // время стены никогда не 0 (start == 0 у TripLog значит «рейса нет»)
        for ((t, l) in lines) log.feed(l, BASE + t)?.let { out = it }
        return out ?: log.idle(BASE + lines.last().first + TripLog.IDLE_END_MS + TripLog.AUTO_OFF_GRACE_MS + 1)!!
    }

    @Test
    fun unknownLinesIgnored() {
        val t = run(
            0L to "WL trigger car-near src=acl t=1",
            1_000L to "WL trip something-new x=1 y=\"z\" t=2",
            2_000L to "WL trip video winMs=60000 inFrames=1800 outFrames=1790 idrWaitMs=0 freezeMaxMs=40 mode=pt newKey=7 t=3",
            3_000L to "WL zzz unknown t=4",
            4_000L to "WL trip mushaf ev=teleport t=5",
            5_000L to "WL trigger auto-off stopped=true t=6",
        )
        assertEquals(1800L, t.f("video.inFrames"))
        assertNull(t.f("newKey"))
        assertNull(t.f("something-new"))
        assertEquals(0L, t.f("qualified"))
    }

    /** 10 R1 (в): режим моста - последнее значение в рейсе. */
    @Test
    fun bridgeModeField() {
        val t = run(
            0L to "WL trigger car-near src=acl t=1",
            1_000L to "WL trip bridge mode=aa t=2",
            2_000L to "WL trip bridge mode=desktop t=3",
            3_000L to "WL trigger auto-off stopped=true t=4",
        )
        assertEquals(1L, t.f("bridge.desktop"))
        val u = run(0L to "WL trigger car-near src=acl t=1", 1_000L to "WL trip bridge mode=aa t=2",
            2_000L to "WL trigger auto-off stopped=true t=3")
        assertEquals(0L, u.f("bridge.desktop"))
    }

    @Test
    fun phasesAndQualified() {
        val t = run(
            0L to "WL trigger acl-connected dev=x t=1",
            100L to "WL trigger car-near src=acl t=2",
            2_100L to "WL trip stage name=net t=3",
            5_100L to "WL tcp accept port=7240 t=4",
            9_100L to "WL tcp ready t=5",
            9_600L to "WL hs first-video bytes=1 t=6",
            60_000L to "WL trigger auto-off stopped=true t=7",
        )
        assertEquals(2_000L, t.f("conn.aclToNetMs"))
        assertEquals(3_000L, t.f("conn.netToSignalMs"))
        assertEquals(4_000L, t.f("conn.signalToSixMs"))
        assertEquals(500L, t.f("conn.sixToVideoMs"))
        assertEquals(1L, t.f("qualified"))
        assertEquals(BASE + 60_000L, t.endMs)
    }

    @Test
    fun autoOffWaitsAMinuteForTheCarToComeBack() {
        val log = TripLog()
        log.feed("WL trigger car-near src=acl t=1", 500)
        log.feed("WL link session transport=tcp6 t=2", 1_000)
        log.feed("WL link session-end transport=tcp6 aliveS=1 why=\"ошибка чтения\" t=3", 10_000)
        assertNull(log.feed("WL trigger auto-off stopped=true t=4", 11_000))
        assertNull(log.feed("WL trigger car-near src=acl t=5", 40_000))      // вернулась за 29 с
        log.feed("WL link session transport=tcp6 t=6", 45_000)
        log.feed("WL link session-end transport=tcp6 aliveS=1 why=x t=7", 100_000)
        assertNull(log.feed("WL trigger auto-off stopped=true t=8", 101_000))
        assertNull(log.idle(101_000 + TripLog.AUTO_OFF_GRACE_MS))
        val t = log.idle(101_001 + TripLog.AUTO_OFF_GRACE_MS)!!
        assertEquals(2, t.sessions)
        assertEquals(101_000L, t.endMs)
        assertEquals(1, t.drops.size)
    }

    @Test
    fun mushafAndOtherBuildersFields() {
        val t = run(
            0L to "WL trigger car-near src=acl t=1",
            1L to "WL link session transport=tcp6 t=2",
            2L to "WL trip mushaf ev=open mode=split auto=1 t=3",
            3L to "WL trip mushaf ev=peek t=4",
            4L to "WL trip mushaf ev=close why=peek t=5",
            5L to "WL trip mushaf ev=return src=gps t=6",
            6L to "WL trip mushaf ev=refuse why=moving t=7",
            7L to "WL trip mushaf-min splitMs=50000 fullMs=0 peekMs=10000 nospeedMs=2000 gpsAgeMaxMs=1500 fastInSplit=3 t=8",
            8L to "WL trip mushaf-min splitMs=60000 fullMs=0 peekMs=0 nospeedMs=0 gpsAgeMaxMs=900 fastInSplit=1 t=9",
            9L to "WL trip throttle cause=thermal level=HOT ms=30000 t=10",
            10L to "WL trip throttle cause=thermal level=CRITICAL ms=5000 t=11",
            11L to "WL trip adhan ev=cut kind=adhan loss=permanent huPaused=0 t=12",
            12L to "WL trip hifz ev=page-done page=12 t=13",
            13L to "WL trip hu channel=20082128 t=14",
            14L to "WL trip hu-reboot t=15",
            15L to "WL trip proc-death reason=low_memory t=16",
            16L to "WL trip video-mode to=tc why=split t=17",
            17L to "WL trigger auto-off stopped=true t=18",
        )
        assertEquals(1L, t.f("mushaf.open"))
        assertEquals(1L, t.f("mushaf.openAuto"))
        assertEquals(1L, t.f("mushaf.close.peek"))
        assertEquals(1L, t.f("mushaf.return.gps"))
        assertEquals(1L, t.f("mushaf.refuse"))
        assertEquals(110_000L, t.f("mushaf.splitMs"))
        assertEquals(1_500L, t.f("mushaf.gpsAgeMaxMs"))           // наибольшее, не сумма
        assertEquals(4L, t.f("mushaf.fastInSplit"))
        assertEquals(35_000L, t.f("throttle.thermalMs"))
        assertEquals(1L, t.f("throttle.critical"))
        assertEquals(1L, t.f("adhan.lossPermanent"))
        assertEquals(1L, t.f("hifz.pages"))
        assertEquals(20082128L, t.f("channel"))
        assertEquals(1L, t.f("huReboots"))
        assertEquals(1L, t.f("procDeaths"))
        assertEquals(1L, t.f("video.switches"))
    }

    @Test
    fun snapshotSurvivesProcessDeath() {
        val a = TripLog()
        a.feed("WL trigger car-near src=acl t=1", 1_000)
        a.feed("WL link session transport=tcp6 t=2", 10_000)
        a.feed("WL trip mushaf ev=open mode=split auto=0 t=3", 20_000)
        val snap = a.snapshot()!!
        assertFalse(snap.toString().contains("\""+ "road"))
        val b = TripLog()
        assertTrue(b.restore(org.json.JSONObject(snap.toString()), savedAt = 70_000))
        b.feed("WL trip proc-death reason=low_memory t=4", 90_000)
        b.feed("WL link session transport=tcp6 t=5", 95_000)
        val t = b.feed("WL trigger auto-off stopped=true t=6", 200_000).let { b.idle(200_001 + TripLog.AUTO_OFF_GRACE_MS)!! }
        assertEquals(1_000L, t.startMs)
        assertEquals(2, t.sessions)
        assertEquals(1L, t.f("procDeaths"))
        assertEquals(1L, t.f("mushaf.open"))
        // сессия до смерти считается до последнего сохранения (60 с), вторая - 105 с
        assertEquals(60_000L + 105_000L, t.connectedMs)
    }

    private fun openSnapshot(autoOff: Boolean): org.json.JSONObject {
        val a = TripLog()
        a.feed("WL trigger car-near src=acl t=1", 1_000)
        a.feed("WL link session transport=tcp6 t=2", 10_000)
        a.feed("WL link session-end transport=tcp6 aliveS=1 why=x t=3", 50_000)
        if (autoOff) a.feed("WL trigger auto-off stopped=true t=4", 51_000)
        return org.json.JSONObject(a.snapshot()!!.toString())
    }

    @Test
    fun staleSnapshotIsClosedAsItsOwnTrip() {
        val b = TripLog()
        val t = b.restoreOrClose(openSnapshot(false), savedAt = 55_000, nowMs = 55_000 + TripLog.RESTORE_MAX_MS + 1)!!
        assertFalse(b.active)                                   // новая поездка начнётся заново со своего car-near
        assertEquals(1_000L, t.startMs)
        assertEquals(55_000L, t.endMs)
        assertNull(t.f("procDeaths"))
        b.feed("WL trigger car-near src=acl t=5", 55_000 + TripLog.RESTORE_MAX_MS + 2)
        assertTrue(b.active)
    }

    @Test
    fun snapshotAfterAutoOffIsClosedWithoutProcDeath() {
        val b = TripLog()
        val t = b.restoreOrClose(openSnapshot(true), savedAt = 52_000, nowMs = 60_000)!!
        assertEquals(51_000L, t.endMs)
        assertNull(t.f("procDeaths"))
        assertFalse(b.active)
    }

    @Test
    fun freshSnapshotContinues() {
        val b = TripLog()
        assertNull(b.restoreOrClose(openSnapshot(false), savedAt = 55_000, nowMs = 120_000))
        assertTrue(b.active)
    }

    @Test
    fun summaryIsNumbersOnly() {
        val t = run(
            0L to "WL trigger car-near src=acl t=1",
            1_000L to "WL link session transport=tcp6 t=2",
            2_000L to "WL trip hu channel=20082128 t=3",
            3_000L to "WL trigger auto-off stopped=true t=4",
        )
        val kv = TripLog.summaryKv(t)
        assertTrue(kv.all { it.second is Number })
        assertTrue(kv.any { it.first == "qualified" && it.second == 1L })
        assertTrue(kv.all { Regex("""\w+""").matches(it.first) })
    }

    @Test
    fun goodVideoNeedsAllFourConditions() {
        fun trip(idr: Long, freeze: Long, out: Long, crit: Long) = TripLog.Trip(0, 1_000_000, 0, 1, 1_000_000, true, emptyList(),
            mapOf("video.inFrames" to 1000L, "video.outFrames" to out, "video.idrWaitMs" to idr, "video.freezeMaxMs" to freeze, "throttle.critical" to crit))
        assertEquals(true, TripLog.goodVideo(trip(5_000, 2_000, 950, 0)))
        assertEquals(false, TripLog.goodVideo(trip(10_000, 2_000, 950, 0)))
        assertEquals(false, TripLog.goodVideo(trip(5_000, 3_000, 950, 0)))
        assertEquals(false, TripLog.goodVideo(trip(5_000, 2_000, 899, 0)))
        assertEquals(false, TripLog.goodVideo(trip(5_000, 2_000, 950, 1)))
        assertNull(TripLog.goodVideo(TripLog.Trip(0, 1, null, 0, 0, false, emptyList())))
    }

    /** Синтетический журнал в формате 11.12 (только числа): прогон даёт рейсы с фазами. */
    @Test
    fun replayOfSyntheticWlLog() {
        val lines = """
            21:41:12.395 WL trigger acl-connected dev=50:26:EF:xx:xx:xx t=1
            21:41:12.400 WL trigger car-near src=acl t=2
            21:41:12.410 WL trigger auto-start t=3
            21:41:20.000 WL net car-available t=4
            21:41:25.000 WL tcp accept port=7240 t=5
            21:41:31.000 WL tcp ready t=6
            21:41:31.500 WL link session transport=tcp6 t=7
            21:41:32.000 WL hs first-video bytes=14191 t=8
            22:30:00.000 WL link session-end transport=tcp6 aliveS=2908 why="tcp6 VIDEO(8240): ошибка чтения: Software caused connection abort" t=9
            22:30:01.000 WL trigger auto-off-armed ms=10000 t=10
            22:30:11.000 WL trigger auto-off stopped=true t=11
        """.trimIndent()
        val t = TripLog.replay(lines.lineSequence()).single()
        assertEquals(7_600L, t.f("conn.aclToNetMs"))
        assertEquals(5_000L, t.f("conn.netToSignalMs"))
        assertEquals(6_000L, t.f("conn.signalToSixMs"))
        assertEquals(1_000L, t.f("conn.sixToVideoMs"))
        assertTrue(t.drops.isEmpty())
    }
}
