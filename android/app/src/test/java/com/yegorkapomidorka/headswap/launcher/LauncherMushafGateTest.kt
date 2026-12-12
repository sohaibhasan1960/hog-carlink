package com.yegorkapomidorka.headswap.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 10 R4 (ADR 0068): мусхаф в окне лаунчера закрывает навигатор - только после стоянки 15 с по GPS телефона. */
class LauncherMushafGateTest {
    private val t0 = 1_000_000L

    @Test fun noSpeedSourceCountsAsMoving() {
        val g = LauncherMushafGate()
        assertFalse(g.allowed(-1f, 0L, t0, open = false))
        assertFalse(g.allowed(-1f, 0L, t0 + 60_000, open = false))
        // точка была, но устарела (больше 3 с) - тоже нет источника
        assertFalse(g.allowed(0f, t0, t0 + 20_000, open = false))
    }

    @Test fun movingNeverAllows() {
        val g = LauncherMushafGate()
        for (s in 0..30) assertFalse(g.allowed(30f, t0 + s * 1000L, t0 + s * 1000L, open = false))
    }

    @Test fun needsFifteenSecondsOfContinuousStop() {
        val g = LauncherMushafGate()
        for (s in 0..14) assertFalse(g.allowed(1f, t0 + s * 1000L, t0 + s * 1000L, open = false))
        assertTrue(g.allowed(1f, t0 + 15_000, t0 + 15_000, open = false))
    }

    @Test fun shortMoveRestartsTheCount() {
        val g = LauncherMushafGate()
        for (s in 0..10) g.allowed(0f, t0 + s * 1000L, t0 + s * 1000L, open = false)
        assertFalse(g.allowed(20f, t0 + 11_000, t0 + 11_000, open = false)) // светофор: тронулись
        for (s in 12..26) assertFalse(g.allowed(0f, t0 + s * 1000L, t0 + s * 1000L, open = false))
        assertTrue(g.allowed(0f, t0 + 27_000, t0 + 27_000, open = false)) // 15 с от 12-й
    }

    @Test fun openMushafClosesWhenMovingOrSourceLost() {
        val g = LauncherMushafGate()
        for (s in 0..15) g.allowed(0f, t0 + s * 1000L, t0 + s * 1000L, open = false)
        // дрожание GPS на месте (5 км/ч, ниже порога «поехали» 6) не закрывает
        assertTrue(g.allowed(5f, t0 + 16_000, t0 + 16_000, open = true))
        assertFalse(g.allowed(7f, t0 + 17_000, t0 + 17_000, open = true))
        val h = LauncherMushafGate()
        for (s in 0..15) h.allowed(0f, t0 + s * 1000L, t0 + s * 1000L, open = false)
        assertFalse(h.allowed(0f, t0 + 15_000, t0 + 30_000, open = true)) // точек нет 15 с
    }

    /** Обзор G9 M1: открыли и закрыли на стоянке, ехали, встали на светофоре - снова нужны полные 15 с. */
    @Test fun afterCloseAndDriveRedLightNeedsFullStopAgain() {
        val g = LauncherMushafGate()
        var t = t0
        for (s in 0..15) { g.allowed(0f, t, t, open = false); t += 1000 }
        assertTrue(g.allowed(0f, t, t, open = true))
        g.reset() // мусхаф закрыт
        // 10 минут езды: ворота могли и не звать (перерыв) - на светофоре 1 с стоянки не хватает
        t += 600_000
        assertFalse(g.allowed(0f, t, t, open = false))
        for (s in 1..14) { t += 1000; assertFalse(g.allowed(0f, t, t, open = false)) }
        t += 1000
        assertTrue(g.allowed(0f, t, t, open = false))
    }

    /** M1: перерыв в вызовах дольше 3 с без reset() тоже обнуляет отсчёт. */
    @Test fun gapInCallsRestartsTheCount() {
        val g = LauncherMushafGate()
        for (s in 0..10) g.allowed(0f, t0 + s * 1000L, t0 + s * 1000L, open = false)
        val t = t0 + 10_000 + 600_000
        assertFalse(g.allowed(0f, t, t, open = false))
        assertFalse(g.allowed(0f, t + 14_000, t + 14_000, open = false)) // и снова перерыв
    }

    /** M2: мусхаф плашкой «Слоёв» под теми же воротами - на ходу плашка отдаётся навигатору. */
    @Test fun mushafLayerTileYieldsToNavigatorWhileMoving() {
        val own = "com.yegorkapomidorka.headswap"
        assertFalse(LauncherMushafGate.tileShowable(own, own, mushafAllowed = false))
        assertTrue(LauncherMushafGate.tileShowable(own, own, mushafAllowed = true))
        assertTrue(LauncherMushafGate.tileShowable("com.google.android.youtube", own, mushafAllowed = false))
        for (layout in HomeLayout.entries) {
            val t = HomeTilesLogic.normalize(HomeTiles(CardView.APP, CardView.MUSIC, own), layout,
                LauncherMushafGate.tileShowable(own, own, mushafAllowed = false))
            assertFalse("$layout", CardView.APP in listOf(t.big, t.small))
        }
    }

    /**
     * Обзор G9-2, B1: в режиме чужого лаунчера мусхаф открыли отложенно и закрыли на ходу; `area` осталась App(мусхаф),
     * а на экране снова чужой лаунчер. Окна мусхафа нет - home()/refresh не зовём, GPS лаунчеру не нужен.
     */
    @Test fun foreignModeStaleAreaIsNotAMushafWindow() {
        val window = MushafWatchLogic.window(foreign = true, areaIsMushaf = true, appKeyIsMushaf = false)
        assertFalse(window)
        assertFalse(MushafWatchLogic.gpsNeeded(window, tile = false, pending = false))
        // открытое из чужого лаунчера приложение (навигатор) - тоже не мусхаф: остаётся впереди
        assertFalse(MushafWatchLogic.window(foreign = true, areaIsMushaf = false, appKeyIsMushaf = false))
        // мусхаф в чужом лаунчере - по appKey; в своём - по area
        assertTrue(MushafWatchLogic.window(foreign = true, areaIsMushaf = false, appKeyIsMushaf = true))
        assertTrue(MushafWatchLogic.window(foreign = false, areaIsMushaf = true, appKeyIsMushaf = false))
        assertFalse(MushafWatchLogic.window(foreign = false, areaIsMushaf = false, appKeyIsMushaf = true))
    }

    /** F2: отложенное открытие снимается, если пользователь открыл другое или вышел срок; иначе ждёт. */
    @Test fun deferredOpenCancelledByOtherActionOrTimeout() {
        assertTrue(MushafWatchLogic.pendingAlive("null|Home|x", "null|Home|x", now = 10, until = 60))
        assertFalse(MushafWatchLogic.pendingAlive("null|Home|x", "null|Navigator|x", now = 10, until = 60))
        assertFalse(MushafWatchLogic.pendingAlive("f|Home|a", "f|Home|b", now = 10, until = 60))
        assertFalse(MushafWatchLogic.pendingAlive("null|Home|x", "null|Home|x", now = 60, until = 60))
        assertTrue(MushafWatchLogic.gpsNeeded(window = false, tile = false, pending = true))
    }
}
