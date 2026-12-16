package com.yegorkapomidorka.headswap.support

import com.yegorkapomidorka.headswap.link.diag.ConnectLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectIssuesTest {
    private fun attempt(video: Boolean, stage: ConnectLog.Stage = ConnectLog.Stage.CONNECT, stopped: Boolean = false) = ConnectLog.Attempt(
        stage, video, if (stopped) "" else "tcp.timeout", "network", if (stopped) 1 else 2, 125_000, "wifi", "Desay", "ID6", "2.0",
        "1920x720", stopped, true,
    )
    private val dev = ConnectIssues.Device("HONOR", "ALI-NX1", "16", 36, "4.1.1-hog.71", gms = true, activated = true, desktop = true)

    @Test fun failThenRecoveredOnce() {
        assertEquals(ConnectIssues.Kind.FAIL, ConnectIssues.decide(attempt(false), null))
        assertEquals(ConnectIssues.Kind.RECOVERED, ConnectIssues.decide(attempt(true, ConnectLog.Stage.VIDEO), "id-12345678"))
        assertNull(ConnectIssues.decide(attempt(true, ConnectLog.Stage.VIDEO), null))
        assertNull(ConnectIssues.decide(attempt(false, stopped = true), null))
    }

    @Test fun dailyLimit() {
        assertTrue(ConnectIssues.allowed(10, 10, ConnectIssues.DAY_LIMIT - 1))
        assertFalse(ConnectIssues.allowed(10, 10, ConnectIssues.DAY_LIMIT))
        assertTrue(ConnectIssues.allowed(11, 10, 99))
    }

    @Test fun fieldsAreExactlyTheRuleKeys() {
        val f = ConnectIssues.fields(ConnectIssues.Kind.FAIL, "id-12345678", attempt(false), dev)
        // плюс uid, email, at - их ставит SupportCloud; вместе ровно hasOnly из правила ADR 0093
        val rule = setOf("uid", "email", "attemptId", "kind", "stage", "error", "endClass", "attempts", "durationS", "transport",
            "phoneMaker", "phoneModel", "android", "sdk", "app", "gms", "activated", "mode", "huMaker", "huModel", "carlife",
            "huSize", "at")
        assertEquals(rule, f.keys + setOf("uid", "email", "at"))
        assertEquals("connect", f["stage"])
        assertEquals(125, f["durationS"])
        assertEquals("desktop", f["mode"])
        assertEquals(true, f["gms"])
    }

    @Test fun noNetworkOrPlaceFieldsEverLeave() {
        val f = ConnectIssues.fields(ConnectIssues.Kind.FAIL, "id-12345678", attempt(false), dev)
        val bad = Regex("ssid|bssid|pass|lat|lon|loc|street|plate|apps|ip", RegexOption.IGNORE_CASE)
        assertTrue(f.keys.none { bad.containsMatchIn(it) })
    }
}
