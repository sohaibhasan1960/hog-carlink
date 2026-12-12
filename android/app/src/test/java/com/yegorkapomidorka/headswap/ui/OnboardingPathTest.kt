package com.yegorkapomidorka.headswap.ui

import com.yegorkapomidorka.headswap.aa.BridgeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingPathTest {
    private val none: (StepId) -> Boolean = { false }

    @Test
    fun aaPathIsTheOldTenStepsAfterMode() {
        // HOG CarLink (обзор 12-12, 03 R4 / 03 R1): прежние десять + «как подключается машина» и «Проверить подключение»
        assertEquals(
            listOf(
                StepId.AA_DEV, StepId.AA_UNKNOWN, StepId.AUTOSTART, StepId.NOTIF, StepId.BACKGROUND, StepId.MIC,
                StepId.BLUETOOTH, StepId.LOCATION, StepId.CONN, StepId.CAR_WIFI, StepId.CAR_PICK, StepId.TRY,
            ),
            OnboardingPath.AA,
        )
        val q = OnboardingPath.queue(BridgeMode.ANDROID_AUTO, true, false, none)
        assertEquals(listOf(StepId.MODE) + OnboardingPath.AA, q)
        assertEquals(13, q.size)
    }

    @Test
    fun launcherPathSkipsAaSteps() {
        val q = OnboardingPath.queue(BridgeMode.DESKTOP, true, false, none)
        assertEquals(
            listOf(
                StepId.MODE, StepId.DEVMODE, StepId.NOTIF, StepId.ACTIVATE, StepId.BACKGROUND,
                StepId.MIC, StepId.BLUETOOTH, StepId.LOCATION, StepId.CONN, StepId.CAR_WIFI, StepId.CAR_PICK,
            ),
            q,
        )
        // у лаунчера нет сервера ГУ Android Auto: «Проверить подключение» не идёт
        for (aaOnly in listOf(StepId.AA_DEV, StepId.AA_UNKNOWN, StepId.AUTOSTART, StepId.TRY)) assertFalse(aaOnly.key, aaOnly in q)
    }

    @Test
    fun androidAutoPathHasNoLauncherSteps() {
        val q = OnboardingPath.queue(BridgeMode.ANDROID_AUTO, true, true, none)
        assertFalse(StepId.DEVMODE in q)
        assertFalse(StepId.ACTIVATE in q)
    }

    @Test
    fun noModeStepBelowAndroid13() {
        // DESKTOP там недоступен, выбирать нечего: прежние десять шагов, «из 10»
        val q = OnboardingPath.queue(BridgeMode.ANDROID_AUTO, false, false, none)
        assertEquals(OnboardingPath.AA, q)
        assertFalse(StepId.MODE in q)
    }

    @Test
    fun developerModeAlreadyOnIsSkippedOnFirstRun() {
        val q = OnboardingPath.queue(BridgeMode.DESKTOP, true, false, { it == StepId.DEVMODE })
        assertFalse(StepId.DEVMODE in q)
        assertEquals(StepId.NOTIF, q[1])
        // номер шага считается по очереди без пропущенного
        assertEquals(3 to 10, OnboardingPath.progress(q, StepId.ACTIVATE))
    }

    @Test
    fun rerunShowsDoneSteps() {
        val q = OnboardingPath.queue(BridgeMode.DESKTOP, true, true, { true })
        assertEquals(OnboardingPath.full(BridgeMode.DESKTOP, true), q)
    }

    @Test
    fun resumesAfterActivationRestart() {
        // активация перезапускает приложение: режим отмечен, режим разработчика включён, доступ есть - идём дальше
        val done = setOf(StepId.MODE, StepId.DEVMODE, StepId.NOTIF, StepId.ACTIVATE)
        val q = OnboardingPath.queue(BridgeMode.DESKTOP, true, false, { it in done })
        assertEquals(StepId.BACKGROUND, q.first())
    }

    @Test
    fun keptStepStaysEvenIfDone() {
        val q = OnboardingPath.queue(BridgeMode.DESKTOP, true, false, { true }, keep = StepId.MODE)
        assertEquals(listOf(StepId.MODE), q)
    }

    @Test
    fun launcherStepsOpenFromDebugCommandEvenWithAaStored() {
        assertEquals(BridgeMode.DESKTOP, OnboardingPath.modeFor(BridgeMode.ANDROID_AUTO, StepId.DEVMODE))
        assertEquals(BridgeMode.DESKTOP, OnboardingPath.modeFor(BridgeMode.ANDROID_AUTO, StepId.ACTIVATE))
        assertEquals(BridgeMode.ANDROID_AUTO, OnboardingPath.modeFor(BridgeMode.ANDROID_AUTO, StepId.MODE))
        assertEquals(BridgeMode.ANDROID_AUTO, OnboardingPath.modeFor(BridgeMode.ANDROID_AUTO, null))
        assertEquals(BridgeMode.DESKTOP, OnboardingPath.modeFor(BridgeMode.DESKTOP, StepId.AA_DEV))
        // и шаг не выпадает, когда он уже выполнен (режим разработчика включён на отладочном телефоне)
        val mode = OnboardingPath.modeFor(BridgeMode.ANDROID_AUTO, StepId.DEVMODE)
        val q = OnboardingPath.queue(mode, true, false, { true }, keep = StepId.DEVMODE)
        assertTrue(StepId.DEVMODE in q)
    }

    @Test
    fun progressCountsByPath() {
        val aa = OnboardingPath.full(BridgeMode.ANDROID_AUTO, true)
        val launcher = OnboardingPath.full(BridgeMode.DESKTOP, true)
        assertEquals(1 to 13, OnboardingPath.progress(aa, StepId.MODE))
        assertEquals(2 to 13, OnboardingPath.progress(aa, StepId.AA_DEV))
        assertEquals(13 to 13, OnboardingPath.progress(aa, StepId.TRY))
        assertEquals(1 to 11, OnboardingPath.progress(launcher, StepId.MODE))
        assertEquals(4 to 11, OnboardingPath.progress(launcher, StepId.ACTIVATE))
        assertEquals(11 to 11, OnboardingPath.progress(launcher, StepId.CAR_PICK))
        assertEquals(1 to 11, OnboardingPath.progress(launcher, StepId.AA_DEV))      // нет в пути - первый
    }

    @Test
    fun everyPathStepHasInfo() {
        for (mode in listOf(BridgeMode.ANDROID_AUTO, BridgeMode.DESKTOP)) for (conn in ConnKind.values())
            for (sdk in listOf(29, 37)) for (install in listOf(false, true))
                for (id in OnboardingPath.full(mode, true, conn, sdk, install)) assertNotNull(id.key, Readiness.info(id))
        // HOG CarLink (03 R3): «Какая у вас машина» - только из Настроек, вне пути
        assertEquals(setOf("mode", "devmode", "activate", "car"), Readiness.EXTRA_STEPS.map { it.id.key }.toSet())
    }

    // --- HOG CarLink (обзор 12-12): способ подключения, Android 17, режим установки ---

    @Test
    fun connectionKindPicksTheTail() {
        fun tail(c: ConnKind) = OnboardingPath.body(BridgeMode.ANDROID_AUTO, c, 29, false).dropWhile { it != StepId.CONN }.drop(1)
        assertEquals(listOf(StepId.CAR_WIFI, StepId.CAR_PICK, StepId.TRY), tail(ConnKind.CAR_WIFI))
        assertEquals(listOf(StepId.CAR_PICK, StepId.TRY), tail(ConnKind.HOTSPOT))
        assertEquals(listOf(StepId.CAR_PICK, StepId.TRY), tail(ConnKind.WIFI_DIRECT))
        // 03 R4: кабель снова со своим шагом «Первое подключение по USB», без сети машины и выбора по Bluetooth
        assertEquals(listOf(StepId.FIRST, StepId.TRY), tail(ConnKind.CABLE))
        assertEquals(ConnKind.CAR_WIFI, ConnKind.DEFAULT)
        assertEquals(ConnKind.CAR_WIFI, ConnKind.parse(null))
        assertEquals(ConnKind.CABLE, ConnKind.parse("cable"))
    }

    @Test
    fun localNetworkStepOnlyFromAndroid17AndBeforeTheCarNetwork() {
        val a16 = OnboardingPath.full(BridgeMode.ANDROID_AUTO, true, ConnKind.CAR_WIFI, 36)
        assertFalse(StepId.LOCAL_NET in a16)
        val a17 = OnboardingPath.full(BridgeMode.ANDROID_AUTO, true, ConnKind.CAR_WIFI, 37)
        assertEquals(a17.indexOf(StepId.CAR_WIFI) - 1, a17.indexOf(StepId.LOCAL_NET))
        assertTrue(StepId.LOCAL_NET in OnboardingPath.full(BridgeMode.DESKTOP, true, ConnKind.HOTSPOT, 37))
        // по кабелю локальная сеть не нужна
        assertFalse(StepId.LOCAL_NET in OnboardingPath.full(BridgeMode.ANDROID_AUTO, true, ConnKind.CABLE, 37))
    }

    @Test
    fun installModeAddsWakeTestBeforeTryForWireless() {
        val q = OnboardingPath.full(BridgeMode.ANDROID_AUTO, true, ConnKind.CAR_WIFI, 29, install = true)
        assertEquals(listOf(StepId.WAKE, StepId.TRY), q.takeLast(2))
        assertFalse(StepId.WAKE in OnboardingPath.full(BridgeMode.ANDROID_AUTO, true, ConnKind.CABLE, 29, install = true))
        assertEquals(StepId.WAKE, OnboardingPath.full(BridgeMode.DESKTOP, true, ConnKind.HOTSPOT, 29, install = true).last())
        assertFalse(StepId.WAKE in OnboardingPath.full(BridgeMode.ANDROID_AUTO, true))
    }

    @Test
    fun tryIsLastOnTheAndroidAutoPathWhateverTheConnection() {
        for (c in ConnKind.values()) for (sdk in listOf(29, 37)) {
            assertEquals(StepId.TRY, OnboardingPath.full(BridgeMode.ANDROID_AUTO, true, c, sdk).last())
            assertFalse(StepId.TRY in OnboardingPath.full(BridgeMode.DESKTOP, true, c, sdk))
        }
    }
}
