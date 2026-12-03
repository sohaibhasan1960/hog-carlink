package com.yegorkapomidorka.headswap

import android.app.ActivityManager.RunningAppProcessInfo
import android.app.ApplicationExitInfo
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
}
