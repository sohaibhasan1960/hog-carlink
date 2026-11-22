package com.yegorkapomidorka.headswap.support

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkFailReportTest {
    @Test fun usbKeyIsManufacturerAndModelWithoutSerial() {
        val label = "manufacturer=\"Carbit\" model=\"DriverModelNeutral\" description=\"x\" version=\"1\" uri=\"http://t.cn\" serial=\"123\""
        assertEquals("usb:Carbit/DriverModelNeutral", AutoReport.carKey(label, "usb-aoa"))
    }

    @Test fun wirelessKeyIsTransportKind() {
        assertEquals("tcp6", AutoReport.carKey("wifi-b 10.0.0.2", "tcp6"))
    }

    @Test fun reportOnlyNewCarsOncePerVersion() {
        assertTrue(AutoReport.shouldReportLink("usb:A/B", "usb:A/B|1.0", emptySet(), emptySet()))
        assertFalse(AutoReport.shouldReportLink("usb:A/B", "usb:A/B|1.0", setOf("usb:A/B"), emptySet()))
        assertFalse(AutoReport.shouldReportLink("usb:A/B", "usb:A/B|1.0", emptySet(), setOf("usb:A/B|1.0")))
        assertTrue(AutoReport.shouldReportLink("usb:A/B", "usb:A/B|1.1", emptySet(), setOf("usb:A/B|1.0")))
    }
}
