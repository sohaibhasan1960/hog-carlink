package com.yegorkapomidorka.headswap.aa

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Обзор G9 F4: мост AA и лаунчер не гасят GPS друг друга. */
class GpsClaimsTest {
    @Test fun oneOwnerDoesNotStopTheOther() {
        val c = GpsClaims()
        c.set(GpsClaims.AA, true)
        c.set(GpsClaims.LAUNCHER, true)
        c.set(GpsClaims.LAUNCHER, false)
        assertTrue(c.active)
        c.set(GpsClaims.AA, false)
        assertFalse(c.active)
        c.set(GpsClaims.LAUNCHER, false) // повторное «не нужно» ничего не ломает
        assertFalse(c.active)
    }
}
