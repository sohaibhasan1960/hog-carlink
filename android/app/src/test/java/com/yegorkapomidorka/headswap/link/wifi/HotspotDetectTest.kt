package com.yegorkapomidorka.headswap.link.wifi

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress

class HotspotDetectTest {
    private fun v4(s: String) = InetAddress.getByName(s) as Inet4Address
    private val car = LanIface("wlan0", v4("192.168.50.20"), 24, v4("192.168.50.255"))
    private val ap = LanIface("wlan1", v4("192.168.43.1"), 24, v4("192.168.43.255"))

    // телефон в сети машины (wlan0), ГУ пришла с хотспота (wlan1) - пускаем
    @Test fun peerOnOwnHotspotIsHosted() {
        assertTrue(HotspotDetect.hostedPeer(v4("192.168.43.77"), listOf(car, ap), setOf("wlan0")))
    }

    @Test fun peerOnStaNetworkIsNotHosted() {
        assertFalse("сеть, где телефон клиент - не свой хотспот", HotspotDetect.hostedPeer(v4("192.168.50.5"), listOf(car, ap), setOf("wlan0")))
        assertFalse("wlan1 сам клиент (второй STA) - не пускаем", HotspotDetect.hostedPeer(v4("192.168.43.77"), listOf(car, ap), setOf("wlan0", "wlan1")))
    }

    @Test fun unknownStaTrustsOnlyApNames() {
        assertFalse("STA неизвестны - wlan1 не трогаем", HotspotDetect.hostedPeer(v4("192.168.43.77"), listOf(ap), null))
        val ap0 = LanIface("ap0", v4("192.168.43.1"), 24, v4("192.168.43.255"))
        assertTrue(HotspotDetect.hostedPeer(v4("192.168.43.9"), listOf(ap0), null))
    }

    @Test fun addressOutsideEveryIfaceIsNotHosted() {
        assertFalse(HotspotDetect.hostedPeer(v4("8.8.8.8"), listOf(car, ap), setOf("wlan0")))
    }
}
