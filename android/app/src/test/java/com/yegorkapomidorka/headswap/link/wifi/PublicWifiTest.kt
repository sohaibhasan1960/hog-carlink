package com.yegorkapomidorka.headswap.link.wifi

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicWifiTest {
    @Test fun openCafeNetworkIsSkipped() = assertTrue(PublicWifi.untrusted(open = true, captive = false))

    @Test fun guestNetworkWithLoginPageIsSkipped() = assertTrue(PublicWifi.untrusted(open = false, captive = true))

    @Test fun homeNetworkWithPasswordStays() = assertFalse(PublicWifi.untrusted(open = false, captive = false))

    @Test fun unknownSecurityOnOldAndroidStays() = assertFalse(PublicWifi.untrusted(open = null, captive = false))
}
