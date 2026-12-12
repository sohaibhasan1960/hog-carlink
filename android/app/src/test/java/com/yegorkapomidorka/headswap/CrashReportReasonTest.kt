package com.yegorkapomidorka.headswap

import android.app.ActivityManager.RunningAppProcessInfo
import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashReportReasonTest {
    @Test fun lowMemoryKillDuringCarSessionIsReported() =
        assertTrue(CrashLog.shouldReport(ApplicationExitInfo.REASON_LOW_MEMORY, RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE))

    @Test fun lowMemoryKillInBackgroundIsNot() =
        assertFalse(CrashLog.shouldReport(ApplicationExitInfo.REASON_LOW_MEMORY, RunningAppProcessInfo.IMPORTANCE_CACHED))

    @Test fun anrIsAlwaysReported() =
        assertTrue(CrashLog.shouldReport(ApplicationExitInfo.REASON_ANR, RunningAppProcessInfo.IMPORTANCE_CACHED))

    @Test fun userStopIsNot() =
        assertFalse(CrashLog.shouldReport(ApplicationExitInfo.REASON_USER_REQUESTED, RunningAppProcessInfo.IMPORTANCE_FOREGROUND))

    // 09 R11: причины API 34 названы, а не reason=N
    @Test fun api34ReasonsAreNamed() {
        assertEquals("FREEZER", CrashLog.reasonName(14))
        assertEquals("PACKAGE_STATE_CHANGE", CrashLog.reasonName(15))
        assertEquals("PACKAGE_UPDATED", CrashLog.reasonName(16))
        assertEquals("reason=99", CrashLog.reasonName(99))
    }

    // 09 R1(ج): метка рейса - только 0/1, в пределах 128 байт, и читается обратно
    @Test fun tripMarkerRoundTripsAndStaysSmall() {
        assertEquals("1", CrashLog.tripFlag(CrashLog.tripMarker(true)))
        assertEquals("0", CrashLog.tripFlag(CrashLog.tripMarker(false)))
        assertEquals("-", CrashLog.tripFlag(null))
        assertEquals("-", CrashLog.tripFlag("junk".toByteArray()))
        assertTrue(CrashLog.tripMarker(true).size <= 128)
    }
}
