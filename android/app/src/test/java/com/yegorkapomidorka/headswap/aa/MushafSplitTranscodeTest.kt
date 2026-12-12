package com.yegorkapomidorka.headswap.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * HOG: перекодирование на время мусхафа пополам в пробросе (06 R13б, ADR 0042), сообщение и повтор после снятия
 * пополам (06 R12), одно пересоздание транскодера (02 R5), разгрузка своего IDR на HOT (02 R2).
 */
class MushafSplitTranscodeTest {
    private var now = 1_000_000L
    private val logs = CopyOnWriteArrayList<String>()
    private val notices = CopyOnWriteArrayList<String>()
    private val peer = FakePeer()

    private fun core(link: CarlifeLink, transcode: Boolean = false, live: Boolean = true, mode: VideoGeometry = VideoMode.R720): AaBridgeCore {
        val c = AaBridgeCore({ l, _ -> logs.add(l) }, { now })
        c.videoMode = mode
        c.transcodeEnabled = transcode
        c.splitTranscodeLive = live
        c.attach(link)
        c.peer = peer
        c.mushafScene = { _, _, _ -> }
        c.mushafFrame = { _, _ -> null }
        c.mushafSplitAllowed = { true }
        c.mushafWhileDriving = { true }
        c.mushafNotice = { notices.add(it) }
        c.onCarlifeStart()
        return c
    }

    private fun tickFor(c: AaBridgeCore, ms: Long, kmh: Float) {
        var left = ms
        while (left > 0) {
            val step = minOf(500L, left)
            now += step
            left -= step
            c.onPhoneSpeed(kmh)
            c.tick()
        }
    }

    @Test
    fun switchIsOffByDefaultAndRefusalSaysEnableTranscode() {
        assertFalse(AaBridgeCore.SPLIT_TRANSCODE_LIVE_ENABLED)
        val link = SplitLink()
        val c = core(link, live = AaBridgeCore.SPLIT_TRANSCODE_LIVE_ENABLED)
        c.onPhoneSpeed(40f)
        assertEquals("passthrough", c.enterMushaf())
        assertFalse(c.mushafOn)
        assertNull(link.scene)                                 // карта на ходу не закрыта (ADR 0039)
        assertEquals(0, link.created)
    }

    @Test
    fun passthroughOpensSplitWithOwnTranscoderAndReturnsToPassthroughAfterExit() {
        val link = SplitLink()
        val c = core(link)
        c.onPhoneSpeed(40f)
        assertFalse(c.isTranscoding)
        assertNull(c.enterMushaf())
        assertTrue(c.mushafSplit)
        assertTrue(c.isTranscoding)
        assertTrue(c.transcodeEnabled)
        assertTrue(c.splitTranscodeOwned)
        assertNull(link.scene)                                 // пополам, не на весь экран
        c.exitMushaf("кнопка «خروج»")
        tickFor(c, 500, 40f)
        assertFalse(c.splitTranscodeOwned)
        assertFalse(c.transcodeEnabled)
        assertFalse(c.isTranscoding)
        assertTrue(logs.any { it.contains("перекодирование -> passthrough после мусхафа") })
    }

    @Test
    fun mapPeekKeepsTranscodeUntilMushafCloses() {
        val link = SplitLink()
        val c = core(link)
        c.onPhoneSpeed(40f)
        c.enterMushaf()
        c.onCarlifeTouch(0, 1000, 200)                         // карта на весь экран
        c.onCarlifeTouch(1, 1000, 200)
        tickFor(c, 10_000, 40f)
        assertFalse(c.mushafOn)
        assertTrue(c.isTranscoding)                            // ждёт возврата - не дёргаем видео дважды
        tickFor(c, 25_000, 0f)                                 // стоянка: мусхаф вернулся пополам
        assertTrue(c.mushafSplit)
        assertEquals(1, link.created)
    }

    @Test
    fun noTranscoderMeansRefusalNotFullScreen() {
        val link = SplitLink().apply { transcoder = null }
        val c = core(link)
        c.onPhoneSpeed(40f)
        assertEquals("passthrough", c.enterMushaf())
        assertFalse(c.transcodeEnabled)
        assertFalse(c.splitTranscodeOwned)
        assertNull(link.scene)
    }

    @Test
    fun noGlRelayRefusesAndGoesBackToPassthrough() {
        val link = SplitLink().apply { transcoder = SplitFakeTranscoder(splitOk = false) }
        val c = core(link)
        c.onPhoneSpeed(40f)
        assertEquals("transcode", c.enterMushaf())
        assertFalse(c.mushafOn)
        assertFalse(c.splitTranscodeOwned)
        assertFalse(c.transcodeEnabled)
        assertNull(link.scene)
    }

    @Test
    fun geometryGate() {
        // ID6 (800x480 масштабом) в пробросе не та картинка, что у энкодера - не переключаем
        val c1 = core(SplitLink(), mode = VideoMode.ID6)
        c1.onPhoneSpeed(40f)
        assertEquals("passthrough", c1.enterMushaf())
        // ID6_HD: SPS-кроп даёт ГУ те же 1280x688 - можно
        val c2 = core(SplitLink(), mode = VideoMode.ID6_HD)
        c2.onPhoneSpeed(40f)
        assertNull(c2.enterMushaf())
        assertTrue(c2.splitTranscodeOwned)
    }

    @Test
    fun attachDropsOwnership() {
        val link = SplitLink()
        val c = core(link)
        c.onPhoneSpeed(40f)
        c.enterMushaf()
        assertTrue(c.splitTranscodeOwned)
        c.attach(SplitLink())
        assertFalse(c.splitTranscodeOwned)
    }

    @Test
    fun parkedPassthroughWithSwitchOffStillFullScreen() {
        val link = SplitLink()
        val c = core(link, live = false)
        c.onPhoneSpeed(0f)
        assertNull(c.enterMushaf())                            // стоянка: как раньше, на весь экран
        assertFalse(c.mushafSplit)
        c.onPhoneSpeed(30f)
        assertFalse(c.mushafOn)
    }

    @Test
    fun transcoderErrorRecreatesOnceThenDropsWithNoticeAndRetriesOnce() {
        val link = SplitLink()
        val c = core(link, transcode = true, live = false)
        c.onPhoneSpeed(40f)
        assertNull(c.enterMushaf())
        c.onTranscodeError("boom")                             // 02 R5: пересоздан, пополам остаётся
        assertEquals(2, link.created)
        assertTrue(c.mushafSplit)
        assertTrue(notices.isEmpty())
        c.onTranscodeError("boom again")                       // второй раз - откат, пополам снят, сообщение
        assertFalse(c.mushafOn)
        assertEquals(listOf("split-error"), notices.toList())
        tickFor(c, AaBridgeCore.SPLIT_RETRY_MS - 1_000, 40f)
        assertFalse(c.mushafOn)
        tickFor(c, 2_000, 40f)                                 // 06 R12: одна попытка
        assertTrue(c.mushafSplit)
        assertEquals(listOf("split-error", "split-back"), notices.toList())
        c.onTranscodeError("third")
        tickFor(c, AaBridgeCore.SPLIT_RETRY_MS * 2, 40f)
        assertFalse(c.mushafOn)                                // больше не повторяем
    }

    @Test
    fun exitButtonCancelsRetry() {
        val link = SplitLink()
        val c = core(link, transcode = true, live = false)
        c.onPhoneSpeed(40f)
        c.enterMushaf()
        c.onTranscodeError("a")
        c.onTranscodeError("b")
        c.exitMushaf("кнопка «خروج»")
        tickFor(c, AaBridgeCore.SPLIT_RETRY_MS * 2, 40f)
        assertFalse(c.mushafOn)
    }

    @Test
    fun thermalDropRetriesOnlyAfterCooling() {
        val link = SplitLink()
        val c = core(link, transcode = true, live = false)
        c.onPhoneSpeed(40f)
        c.enterMushaf()
        c.onThermalLevel(ThermalLevel.HOT)
        assertTrue(c.thermalPassthrough("тест"))
        assertFalse(c.mushafOn)
        assertEquals(listOf("split-thermal"), notices.toList())
        tickFor(c, AaBridgeCore.SPLIT_RETRY_MS * 2, 40f)
        assertFalse(c.mushafOn)                                // ещё горячо
        c.onThermalLevel(ThermalLevel.NORMAL)
        tickFor(c, 1_000, 40f)
        assertTrue(c.mushafSplit)
        assertTrue(c.transcodeEnabled)
    }

    @Test
    fun hotThermalPausesOwnIdrInPassthrough() {
        val c = core(FakeLink(), live = false)
        c.spliceMs = 2_000
        c.onThermalLevel(ThermalLevel.WARM)
        assertFalse(logs.any { it.contains("выключен на ступени") })
        c.onThermalLevel(ThermalLevel.HOT)
        assertTrue(logs.any { it.contains("выключен на ступени HOT") })
        c.onThermalLevel(ThermalLevel.NORMAL)
        assertTrue(logs.any { it.contains("снова включён") })
        c.attach(FakeLink())
        assertEquals(ThermalLevel.NORMAL, c.thermalLevel)
    }
}
