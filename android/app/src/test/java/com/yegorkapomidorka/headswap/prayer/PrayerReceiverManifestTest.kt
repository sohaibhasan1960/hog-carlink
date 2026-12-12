package com.yegorkapomidorka.headswap.prayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 04 R8: PrayerReceiver слушает снова выданное разрешение на точные будильники, и код принимает ровно действия манифеста. */
class PrayerReceiverManifestTest {
    private fun manifestActions(): Set<String> {
        val xml = File("src/main/AndroidManifest.xml").readText()
        val start = xml.indexOf("android:name=\".prayer.PrayerReceiver\"")
        assertTrue("PrayerReceiver в манифесте", start > 0)
        val block = xml.substring(start, xml.indexOf("</receiver>", start))
        return Regex("""<action android:name="([^"]+)"""").findAll(block).map { it.groupValues[1] }.toSet()
    }

    @Test fun exactAlarmGrantReschedules() {
        assertTrue("android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" in manifestActions())
    }

    @Test fun codeAcceptsManifestActions() {
        assertEquals(manifestActions(), PrayerReceiver.ACTIONS)
    }
}
