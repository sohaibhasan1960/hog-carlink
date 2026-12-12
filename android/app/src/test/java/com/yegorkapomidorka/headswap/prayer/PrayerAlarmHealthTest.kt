package com.yegorkapomidorka.headswap.prayer

import com.yegorkapomidorka.headswap.prayer.PrayerAlarmHealth.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 04 R7 «صحة التنبيه» и 04 R11 (громкость медиа 0 вне машины). */
class PrayerAlarmHealthTest {
    private fun status(
        last: PrayerAlarmHealth.Last = PrayerAlarmHealth.Last.SET,
        exact: Boolean? = true, notif: Boolean = true, always: Boolean = false, vol: Int = 7,
    ) = PrayerAlarmHealth.Status(last, PrayerPlan.Kind.ADHAN, Prayer.ASR, 1L, exact, notif, always, vol)

    @Test fun allGood() {
        val i = PrayerAlarmHealth.items(status())
        assertEquals(listOf(Key.LAST_SET, Key.EXACT_OK, Key.NOTIF_OK, Key.OUTSIDE_NONE), i.map { it.key })
        assertTrue(i.all { it.ok })
    }

    @Test fun failuresAreVisible() {
        val i = PrayerAlarmHealth.items(status(last = PrayerAlarmHealth.Last.FAILED, exact = false, notif = false))
        assertEquals(listOf(Key.LAST_FAILED, Key.EXACT_NO, Key.NOTIF_NO, Key.OUTSIDE_NONE), i.map { it.key })
        assertEquals(3, i.count { !it.ok })
    }

    @Test fun noExactRowWhenNotNeeded() {
        assertFalse(PrayerAlarmHealth.items(status(exact = null)).any { it.key == Key.EXACT_OK || it.key == Key.EXACT_NO })
    }

    @Test fun outsideStates() {
        assertEquals(Key.LAST_OUTSIDE, PrayerAlarmHealth.items(status(last = PrayerAlarmHealth.Last.OUTSIDE))[0].key)
        assertEquals(Key.LAST_NONE, PrayerAlarmHealth.items(status(last = PrayerAlarmHealth.Last.NONE))[0].key)
        assertTrue(PrayerAlarmHealth.items(status(always = true)).any { it.key == Key.OUTSIDE_SOUND })
    }

    @Test fun mutedMediaWarnsOnlyWithSoundAlwaysOutsideCar() {
        assertTrue(PrayerAlarmHealth.items(status(always = true, vol = 0)).any { it.key == Key.MEDIA_MUTED && !it.ok })
        assertFalse(PrayerAlarmHealth.items(status(always = false, vol = 0)).any { it.key == Key.MEDIA_MUTED })
        assertTrue(PrayerAlarmHealth.mutedOutside(inCar = false, soundAlways = true, volume = 0))
        assertFalse("в машине громкость - у ГУ", PrayerAlarmHealth.mutedOutside(inCar = true, soundAlways = true, volume = 0))
        assertFalse("неизвестно - не предупреждаем", PrayerAlarmHealth.mutedOutside(inCar = false, soundAlways = true, volume = -1))
    }
}
