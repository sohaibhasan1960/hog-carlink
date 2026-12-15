package com.yegorkapomidorka.headswap.link.car

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR 0085: пауза звука машины при закрытии сессии по воздуху, продолжение Корана после обрыва, отбой ручного ожидания. */
class CarExitAudioTest {
    @Test
    fun pausesOnlyWirelessSessionsThatReachedTheCarAndNotOnStop() {
        assertTrue(CarExitAudio.pauseOnClose(wireless = true, everStarted = true, stopRequested = false))
        assertFalse(CarExitAudio.pauseOnClose(wireless = false, everStarted = true, stopRequested = false))   // кабель: свой путь
        assertFalse(CarExitAudio.pauseOnClose(wireless = true, everStarted = false, stopRequested = false))   // машина экран не приняла
        assertFalse(CarExitAudio.pauseOnClose(wireless = true, everStarted = true, stopRequested = true))     // «Стоп» у телефона
    }

    @Test
    fun resumesQuranAfterAShortDropOnlyIfWePausedItAndItIsStillPaused() {
        val at = 100_000L
        // обрыв из лога 2026-12-14: 23:45:23 -> 23:45:45
        assertTrue(CarExitAudio.resumeQuran(at, at + 22_000L, quranActive = true, pausedNow = true))
        assertTrue(CarExitAudio.resumeQuran(at, at + CarExitAudio.RESUME_WINDOW_MS, quranActive = true, pausedNow = true))
        assertFalse(CarExitAudio.resumeQuran(at, at + CarExitAudio.RESUME_WINDOW_MS + 1, quranActive = true, pausedNow = true))
        assertFalse(CarExitAudio.resumeQuran(0L, at, quranActive = true, pausedNow = true))        // не мы ставили паузу
        assertFalse(CarExitAudio.resumeQuran(at, at + 1_000L, quranActive = false, pausedNow = true))   // суру остановили
        assertFalse(CarExitAudio.resumeQuran(at, at + 1_000L, quranActive = true, pausedNow = false))   // уже играет
        assertFalse(CarExitAudio.resumeQuran(at, at - 1L, quranActive = true, pausedNow = true))        // часы назад
    }

    @Test
    fun carLeavingStopsAManualWaitOnlyAfterASessionWithTheCar() {
        assertTrue(AutoOffPolicy.stopsWait(autoStarted = true, hadSession = false))
        // лог 2026-12-14 06:42 и 16:20: запуск кнопкой, поездка, выход - раньше слушали ещё 600 с
        assertTrue(AutoOffPolicy.stopsWait(autoStarted = false, hadSession = true))
        // ручное ожидание машины, сессии ещё не было: мигание BT его не гасит, как раньше
        assertFalse(AutoOffPolicy.stopsWait(autoStarted = false, hadSession = false))
    }

    @Test
    fun sessionCloseRearmsAManualWaitUnlessTheCarLeftDuringTheSession() {
        // ручной запуск, сессия была, BT машины на месте: обрыв посреди поездки - снова ждём машину
        assertFalse(AutoOffPolicy.stopAfterSession(autoStarted = false, autoMode = false, hadSession = true, btLeftDuringSession = false))
        // ручной запуск, отбой по BT пришёл во время сессии (Wi-Fi ГУ пережил Bluetooth): не ждём
        assertTrue(AutoOffPolicy.stopAfterSession(autoStarted = false, autoMode = false, hadSession = true, btLeftDuringSession = true))
        // авторежим: как раньше - не ждём только после отбоя (autoMode снят)
        assertTrue(AutoOffPolicy.stopAfterSession(autoStarted = true, autoMode = false, hadSession = true, btLeftDuringSession = true))
        assertFalse(AutoOffPolicy.stopAfterSession(autoStarted = true, autoMode = true, hadSession = true, btLeftDuringSession = false))
    }
}
