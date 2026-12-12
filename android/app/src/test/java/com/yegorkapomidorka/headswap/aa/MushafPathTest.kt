package com.yegorkapomidorka.headswap.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Транскодер с GL-реле для экрана пополам (FakeTranscoder пополам не умеет: setSplit(non-null) = false). */
class SplitFakeTranscoder(var splitOk: Boolean = true) : VideoTranscoder {
    val splits = CopyOnWriteArrayList<Boolean>()
    @Volatile var stops = 0
    override fun feedConfig(annexB: ByteArray) {}
    override fun feedFrame(annexB: ByteArray, ptsUs: Long) {}
    override fun resetDecoder() {}
    override fun requestSyncFrame() {}
    override fun setSplit(overlay: SplitOverlay?): Boolean {
        val ok = overlay == null || splitOk
        if (ok) splits.add(overlay != null)
        return ok
    }
    override fun statsLine() = "fake"
    override fun stop() { stops++ }
}

class SplitLink : CarlifeLink {
    var transcoder: VideoTranscoder? = SplitFakeTranscoder()
    var created = 0
    @Volatile var scene: ((android.graphics.Canvas, Int, Int) -> Unit)? = null
    override fun sendVideo(payload: ByteArray) = true
    override fun showPlaceholder(text: String) {}
    override fun hidePlaceholder() {}
    override fun showScene(scene: ((android.graphics.Canvas, Int, Int) -> Unit)?) { this.scene = scene }
    override fun sendVideoTakeover(payload: ByteArray) = true
    override fun sendAudio(channel: Int, type: Int, payload: ByteArray) = true
    override fun sendModuleStatus(module: Int, status: Int) = true
    override fun createTranscoder(out: TranscodeOutput): VideoTranscoder? {
        created++
        return transcoder
    }
}

/**
 * HOG, обзор 06 R8: характеристика пути мусхафа (пополам, раскрытая карта, возврат, GPS) по ядру с ложными часами -
 * не чистая функция mapPeekMayReturn, а parked(), возраст точки и tick. Зафиксировано поведение hog.56 + 81336073.
 */
class MushafPathTest {
    private var now = 1_000_000L
    private val logs = CopyOnWriteArrayList<String>()
    private val gps = CopyOnWriteArrayList<Boolean>()
    private val peer = FakePeer()

    private fun splitCore(passenger: Boolean = true): Pair<AaBridgeCore, SplitLink> {
        val link = SplitLink()
        val core = AaBridgeCore({ l, _ -> logs.add(l) }, { now })
        core.transcodeEnabled = true
        core.attach(link)
        core.peer = peer
        core.mushafScene = { _, _, _ -> }
        core.mushafFrame = { _, _ -> null }
        core.mushafSplitAllowed = { true }
        core.mushafWhileDriving = { passenger }
        core.gpsNeeded = { gps.add(it) }
        core.onCarlifeStart()
        return core to link
    }

    private fun tickFor(core: AaBridgeCore, ms: Long, kmh: Float? = null) {
        var left = ms
        while (left > 0) {
            val step = minOf(500L, left)
            now += step
            left -= step
            if (kmh != null) core.onPhoneSpeed(kmh)
            core.tick()
        }
    }

    /** Касание карты в полосе (справа, выше нижней панели AA): DOWN, потом остаток жеста. */
    private fun tapMap(core: AaBridgeCore) {
        core.onCarlifeTouch(0, 1000, 200)
        core.onCarlifeTouch(2, 1005, 260)
        core.onCarlifeTouch(1, 1010, 300)
    }

    @Test
    fun passengerSplitOpensWhileMovingWithNavigatorAndGps() {
        val (core, _) = splitCore()
        core.onPhoneSpeed(50f)
        assertNull(core.enterMushaf())
        assertTrue(core.mushafOn)
        assertTrue(core.mushafSplit)
        assertEquals(listOf(AaBridgeCore.KEYCODE_AA_NAVIGATION), peer.keys.toList())
        tickFor(core, 2_000, 50f)
        assertTrue(core.mushafSplit)                         // пополам в движении не убирается
        assertEquals(true, gps.last())                      // 06 R5: GPS и пополам (было: не нужен, карта видна)
    }

    @Test
    fun mapTapOpensMapFullScreenAndSwallowsRestOfGesture() {
        val (core, _) = splitCore()
        core.onPhoneSpeed(30f)
        assertNull(core.enterMushaf())
        val aaTouches = peer.touches.size
        tapMap(core)
        assertFalse(core.mushafOn)
        assertFalse(core.mushafSplit)
        assertEquals(2, peer.keys.count { it == AaBridgeCore.KEYCODE_AA_NAVIGATION })  // вход + раскрытие
        assertEquals(aaTouches, peer.touches.size)          // ни MOVE, ни UP раскрывшего жеста в AA не ушли
        now += 500
        core.onPhoneSpeed(30f)
        core.tick()
        assertEquals(true, gps.last())                      // раскрытой карте GPS нужен (81336073), со следующего tick
    }

    @Test
    fun peekDoesNotReturnWhileMoving() {
        val (core, _) = splitCore()
        core.onPhoneSpeed(30f)
        core.enterMushaf()
        tapMap(core)
        tickFor(core, 60_000, 30f)
        assertFalse(core.mushafOn)
    }

    @Test
    fun peekReturnsAfterRealStopAndIdle() {
        val (core, _) = splitCore()
        core.onPhoneSpeed(30f)
        core.enterMushaf()
        tapMap(core)
        val keys = peer.keys.size
        tickFor(core, 4_000, 0f)                             // стоим, но касание было < 15 с назад
        assertFalse(core.mushafOn)
        tickFor(core, 12_000, 0f)
        assertTrue(core.mushafOn)
        assertTrue(core.mushafSplit)
        assertEquals(keys, peer.keys.size)                   // при возврате NAVIGATION не шлём (openNav = !peek)
        assertTrue(logs.any { it.contains("возвращаю мусхаф пополам") && it.contains("источник GPS") })
        assertEquals(true, gps.last())                      // 06 R5: пополам GPS остаётся (было: выключался)
    }

    @Test
    fun repeatedTouchesDelayPeekReturn() {
        val (core, _) = splitCore()
        core.onPhoneSpeed(0f)
        core.enterMushaf()
        tapMap(core)
        repeat(3) {
            tickFor(core, 10_000, 0f)
            core.onCarlifeTouch(0, 500, 300)                 // водитель трогает раскрытую карту
            core.onCarlifeTouch(1, 500, 300)
            assertFalse(core.mushafOn)
        }
        tickFor(core, AaBridgeCore.MAP_PEEK_IDLE_MS + 1_000, 0f)
        assertTrue(core.mushafOn)
    }

    @Test
    fun staleGpsMeansNoReturn() {
        val (core, _) = splitCore()
        core.onPhoneSpeed(0f)
        core.enterMushaf()
        tapMap(core)
        tickFor(core, 60_000)                                // точек больше нет: возраст > SPEED_FRESH_MS
        assertFalse(core.mushafOn)
        assertFalse(core.parked(now))
    }

    @Test
    fun crawlBelowParkThresholdCountsAsStopped() {
        // характеристика hog.56: 3 км/ч - «стоим» (PHONE_PARK_KMH = 4)
        val (core, _) = splitCore()
        core.onPhoneSpeed(0f)
        core.enterMushaf()
        tapMap(core)
        tickFor(core, AaBridgeCore.MAP_PEEK_IDLE_MS + 1_000, 3f)
        assertTrue(core.mushafOn)
    }

    @Test
    fun singleMovingPointRestartsStopTimer() {
        val (core, _) = splitCore()
        core.onPhoneSpeed(0f)
        core.enterMushaf()
        tapMap(core)
        tickFor(core, 14_000, 0f)
        core.onPhoneSpeed(8f)                                // одна точка в движении
        now += 500
        core.tick()
        tickFor(core, AaBridgeCore.MAP_PEEK_PARK_MS - 1_000, 0f)
        assertFalse(core.mushafOn)                           // стоянка считается заново
        tickFor(core, 2_000, 0f)
        assertTrue(core.mushafOn)
    }

    @Test
    fun exitButtonDuringSwallowCancelsReturn() {
        val (core, _) = splitCore()
        core.onPhoneSpeed(0f)
        core.enterMushaf()
        core.onCarlifeTouch(0, 1000, 200)                    // раскрыли, жест ещё идёт
        core.exitMushaf("кнопка «خروج»")                     // «خروج» посреди проглатывания
        core.onCarlifeTouch(1, 1000, 200)
        tickFor(core, 60_000, 0f)
        assertFalse(core.mushafOn)                           // сам не возвращается
    }

    @Test
    fun transcoderErrorDropsSplitSilentlyWithoutReturn() {
        val (core, link) = splitCore()
        core.onPhoneSpeed(0f)
        core.enterMushaf()
        link.transcoder = null                               // 02 R5: пересоздание не удалось - пополам снят
        core.onTranscodeError("boom")
        assertFalse(core.mushafOn)
        assertFalse(core.mushafSplit)
        assertNull(link.scene)
        tickFor(core, 60_000, 0f)
        assertFalse(core.mushafOn)
    }

    @Test
    fun fullScreenNonPassengerResumesAfterShortStop() {
        val link = FakeLink()
        val core = AaBridgeCore({ l, _ -> logs.add(l) }, { now }).also { it.attach(link) }
        core.mushafScene = { _, _, _ -> }
        core.onCarlifeStart()
        core.onPhoneSpeed(0f)
        assertNull(core.enterMushaf())
        assertFalse(core.mushafSplit)
        core.onPhoneSpeed(20f)
        assertFalse(core.mushafOn)
        // ревью G1, п. 5: на весь экран - те же 15 с непрерывной стоянки, что и из раскрытой карты (было 3 с)
        tickFor(core, AaBridgeCore.MAP_PEEK_PARK_MS - 500, 0f)
        assertFalse(core.mushafOn)
        tickFor(core, 1_500, 0f)
        assertTrue(core.mushafOn)
        assertTrue(link.scene != null)
    }

    @Test
    fun passthroughPassengerRefusesWhileMoving() {
        val core = AaBridgeCore({ l, _ -> logs.add(l) }, { now }).also { it.attach(FakeLink()) }
        core.mushafScene = { _, _, _ -> }
        core.mushafFrame = { _, _ -> null }
        core.mushafSplitAllowed = { true }
        core.mushafWhileDriving = { true }
        core.onCarlifeStart()
        core.onPhoneSpeed(40f)
        // 06 R13б: своя причина «passthrough» (было «moving») - на телефоне «فعّل الترميز…»; карта по-прежнему не закрыта
        assertEquals("passthrough", core.enterMushaf())
        assertFalse(core.mushafOn)
    }
}
