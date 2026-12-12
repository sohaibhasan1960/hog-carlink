package com.yegorkapomidorka.headswap.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** HOG: уведомления (ADR 0066) и скрытие Яндекса/Алисы (ADR 0067). */
class LauncherHogDefaultsTest {
    private val e = NotifEntry("k", "com.whatsapp", "Ahmad", "the code is 123456", 1L, 3)

    @Test fun senderOnlyHidesText() {
        assertEquals("Ahmad" to "WhatsApp", NotificationsLogic.shown(e, "WhatsApp", showText = false))
        assertEquals("Ahmad" to "the code is 123456", NotificationsLogic.shown(e, "WhatsApp", showText = true))
        assertEquals("Ahmad · WhatsApp", NotificationsLogic.tongue(e, "WhatsApp", showText = false))
        assertEquals("WhatsApp", NotificationsLogic.tongue(e.copy(who = "WhatsApp"), "WhatsApp", showText = false))
        assertFalse(NotificationsLogic.tongue(e, "WhatsApp", false).contains("123456"))
    }

    @Test fun headsUpStillFiresForNewMessageInSenderOnly() {
        // текст скрывается только при показе: новое сообщение того же чата снова выпускает язычок
        assertTrue(NotificationsLogic.shouldHeadsUp(e, e.copy(text = "second"), initial = false, shadeOpen = false))
    }

    @Test fun consentOnlyWhenShowingMore() {
        assertTrue(NotificationsLogic.needsConsent(NotifMode.OFF, NotifMode.SENDER))
        assertTrue(NotificationsLogic.needsConsent(NotifMode.OFF, NotifMode.FULL))
        assertTrue(NotificationsLogic.needsConsent(NotifMode.SENDER, NotifMode.FULL))
        assertFalse(NotificationsLogic.needsConsent(NotifMode.FULL, NotifMode.SENDER))
        assertFalse(NotificationsLogic.needsConsent(NotifMode.SENDER, NotifMode.OFF))
        assertEquals(NotifMode.OFF, NotifMode.of(on = false, text = true))
        assertEquals(NotifMode.SENDER, NotifMode.of(on = true, text = false))
        assertEquals(NotifMode.FULL, NotifMode.of(on = true, text = true))
    }

    @Test fun repoOffUntilConfigured() {
        // слушатель может прислать уведомление раньше, чем лаунчер прочитал настройки: по умолчанию не копим
        assertFalse(NotificationsRepo.enabled)
        assertFalse(NotificationsRepo.showText)
    }

    @Test fun navigatorTilesHideYandexWhenNotInstalled() {
        assertEquals(listOf(NavigatorPick.GOOGLE_MAPS, NavigatorPick.WAZE), NavigatorPick.tiles(emptySet()))
        assertEquals(listOf(NavigatorPick.GOOGLE_MAPS, NavigatorPick.WAZE, NavigatorPick.YANDEX_NAVI),
            NavigatorPick.tiles(setOf(NavigatorPick.YANDEX_NAVI, "other")))
        assertEquals(4, NavigatorPick.tiles(NavigatorPick.KNOWN.toSet()).size)
        assertEquals(NavigatorPick.GOOGLE_MAPS, NavigatorPick.defaultFor(NavigatorPick.KNOWN.toSet()))
    }

    @Test fun assistantIsGeminiWithoutYandex() {
        assertTrue(AssistantPick.gemini(aliceInstalled = false))
        assertFalse(AssistantPick.gemini(aliceInstalled = true))
        // музыка после Gemini: выбранный плеер или ничего, Яндекс Музыка сама не подставляется
        assertNull(AssistantPick.geminiMusicTarget(null, null))
        assertEquals("com.aimp", AssistantPick.geminiMusicTarget(null, "com.aimp"))
        assertEquals(PlayerChip.YT_MUSIC, PlayerChip.ONLINE.first())
    }
}
