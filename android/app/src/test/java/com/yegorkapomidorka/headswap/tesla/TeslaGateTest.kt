package com.yegorkapomidorka.headswap.tesla

import com.yegorkapomidorka.headswap.tesla.TeslaGate.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TeslaGateTest {
    private val key = "abcdefghjkmnpqrs"
    private val ip = "192.168.43.1"
    private val host = "$ip:8686"

    private fun route(path: String, host: String? = this.host, k: String? = key, mushaf: Boolean = true) =
        TeslaGate.route(path, host, k, key, ip, 8686, mushaf)

    @Test
    fun everyPathNeedsTheKey() {
        for (p in listOf("/", "/index.html", "/font.ttf", "/state", "/page", "/cmd", "/nope")) {
            assertEquals(p, Route.FORBIDDEN, route(p, k = null))
            assertEquals(p, Route.FORBIDDEN, route(p, k = ""))
            assertEquals(p, Route.FORBIDDEN, route(p, k = "abcdefghjkmnpqrt"))
            assertEquals(p, Route.FORBIDDEN, route(p, k = key + "x"))
        }
    }

    @Test
    fun hostMustBeThePhoneAddress() {
        // DNS rebinding: чужое имя в Host с верным ключом всё равно отказ
        assertEquals(Route.FORBIDDEN, route("/state", host = "evil.example:8686"))
        assertEquals(Route.FORBIDDEN, route("/state", host = null))
        assertEquals(Route.FORBIDDEN, route("/state", host = "192.168.43.2:8686"))
        assertEquals(Route.STATE, route("/state", host = ip))
        assertEquals(Route.STATE, route("/state"))
    }

    @Test
    fun routesWithKey() {
        assertEquals(Route.INDEX, route("/"))
        assertEquals(Route.FONT, route("/font.ttf"))
        assertEquals(Route.PAGE, route("/page"))
        assertEquals(Route.CMD, route("/cmd"))
        assertEquals(Route.NOT_FOUND, route("/x"))
    }

    @Test
    fun mushafOffHidesPageTextOnly() {
        assertEquals(Route.PAGE_HIDDEN, route("/page", mushaf = false))
        assertEquals(Route.STATE, route("/state", mushaf = false))
        assertEquals(Route.CMD, route("/cmd", mushaf = false))
    }

    @Test
    fun keyCompare() {
        assertTrue(TeslaGate.keyMatches(key, key))
        assertFalse(TeslaGate.keyMatches(null, key))
        assertFalse(TeslaGate.keyMatches("", ""))
        assertFalse(TeslaGate.keyMatches(key.uppercase(), key))
    }

    @Test
    fun onlyHotspotInterfaces() {
        val ifaces = listOf(
            "wlan0" to listOf("192.168.1.20"),   // домашний Wi-Fi телефона
            "rmnet0" to listOf("10.12.0.5"),     // сеть оператора
            "swlan0" to listOf("192.168.43.1"),  // точка доступа Samsung
        )
        assertEquals(listOf("192.168.43.1"), TeslaGate.hotspotAddresses(ifaces, setOf("wlan0")))
        // wlan1 - точка доступа Xiaomi, только когда он точно не клиент Wi-Fi
        val xiaomi = listOf("wlan0" to listOf("192.168.1.20"), "wlan1" to listOf("10.1.2.1"))
        assertEquals(listOf("10.1.2.1"), TeslaGate.hotspotAddresses(xiaomi, setOf("wlan0")))
        assertEquals(emptyList<String>(), TeslaGate.hotspotAddresses(xiaomi, null))
        assertEquals(emptyList<String>(), TeslaGate.hotspotAddresses(listOf("wlan0" to listOf("192.168.1.20")), setOf("wlan0")))
    }

    @Test
    fun acceptOnlyOnHotspotAddress() {
        assertTrue(TeslaGate.acceptsLocal("192.168.43.1", listOf("192.168.43.1")))
        assertFalse(TeslaGate.acceptsLocal("192.168.1.20", listOf("192.168.43.1")))
        // точка доступа пропала после привязки: соединение не берём
        assertFalse(TeslaGate.acceptsLocal("192.168.43.1", emptyList()))
        assertFalse(TeslaGate.acceptsLocal(null, listOf("192.168.43.1")))
    }

    /** Обзор G9 F2: ключ, стоявший в уведомлении прежней версии, заменяется один раз. */
    @Test
    fun keyRotatesOnceAfterUpgrade() {
        assertTrue(TeslaGate.keyNeedsRotation(null, 0, 16, 2))
        assertTrue(TeslaGate.keyNeedsRotation("abcdefghjkmnpqrs", 0, 16, 2)) // старый 16-значный, без версии
        assertFalse(TeslaGate.keyNeedsRotation("abcdefghjkmnpqrs", 2, 16, 2))
        assertTrue(TeslaGate.keyNeedsRotation("short", 2, 16, 2))
    }
}
