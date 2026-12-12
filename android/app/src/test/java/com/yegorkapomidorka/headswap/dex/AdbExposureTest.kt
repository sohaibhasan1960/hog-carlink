package com.yegorkapomidorka.headswap.dex

import com.yegorkapomidorka.headswap.dex.AdbExposure.Notice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 10 R5: карточка, пока ADB открыт по сети (ADR 0068). */
class AdbExposureTest {
    @Test fun tcpPortProperty() {
        assertTrue(AdbExposure.tcpPortOpen("5555"))
        assertTrue(AdbExposure.tcpPortOpen(" 5555 "))
        assertFalse(AdbExposure.tcpPortOpen(null))
        assertFalse(AdbExposure.tcpPortOpen(""))
        assertFalse(AdbExposure.tcpPortOpen("0"))
        assertFalse(AdbExposure.tcpPortOpen("-1"))
    }

    @Test fun tcpOpenAlwaysShownAndNotDismissable() {
        assertEquals(Notice.TCP_OPEN, AdbExposure.notice(true, adbWifi = true, samsungA17 = true, desktopMode = true, reminderDismissed = true))
        assertEquals(Notice.TCP_OPEN, AdbExposure.notice(true, adbWifi = false, samsungA17 = false, desktopMode = false, reminderDismissed = false))
    }

    @Test fun wifiReminderOutsideSamsung17AndLauncherMode() {
        assertEquals(Notice.WIFI_REMINDER, AdbExposure.notice(false, adbWifi = true, samsungA17 = false, desktopMode = false, reminderDismissed = false))
        // Samsung 17: беспроводная отладка - условие работы лаунчера, не напоминаем
        assertEquals(Notice.NONE, AdbExposure.notice(false, adbWifi = true, samsungA17 = true, desktopMode = false, reminderDismissed = false))
        // «Свой лаунчер»: отладка нужна для повторной активации после перезагрузки
        assertEquals(Notice.NONE, AdbExposure.notice(false, adbWifi = true, samsungA17 = false, desktopMode = true, reminderDismissed = false))
        assertEquals(Notice.NONE, AdbExposure.notice(false, adbWifi = true, samsungA17 = false, desktopMode = false, reminderDismissed = true))
        assertEquals(Notice.NONE, AdbExposure.notice(false, adbWifi = false, samsungA17 = false, desktopMode = false, reminderDismissed = false))
    }
}
