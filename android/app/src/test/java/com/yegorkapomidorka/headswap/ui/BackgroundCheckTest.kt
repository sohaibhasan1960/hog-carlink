package com.yegorkapomidorka.headswap.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundCheckTest {
    private fun st(restricted: Boolean = false, bucket: Int = 10, battery: Boolean = true) =
        BackgroundCheck.State(batteryExempt = battery, restricted = restricted, bucket = bucket, cdm = true)

    @Test
    fun restrictedFlagOrBucketIsLimited() {
        // 01 R4: «Ограничено» - флаг isBackgroundRestricted или корзина RESTRICTED (45)
        assertTrue(BackgroundCheck.limited(st(restricted = true)))
        assertTrue(BackgroundCheck.limited(st(bucket = 45)))
        assertFalse(BackgroundCheck.limited(st(bucket = 40)))
        // не исключено из оптимизации батареи - ещё не «ограничено»: это видно в WL и чеклисте, уведомления нет
        assertFalse(BackgroundCheck.limited(st(battery = false)))
    }

    @Test
    fun notifiesOncePerRestriction() {
        assertTrue(BackgroundCheck.shouldNotify(st(restricted = true), notified = false))
        assertFalse(BackgroundCheck.shouldNotify(st(restricted = true), notified = true))
        assertFalse(BackgroundCheck.shouldNotify(st(), notified = false))
    }

    @Test
    fun bucketNamesForTheLog() {
        assertEquals("active", BackgroundCheck.bucketName(10))
        assertEquals("rare", BackgroundCheck.bucketName(40))
        assertEquals("restricted", BackgroundCheck.bucketName(45))
        assertEquals("exempted", BackgroundCheck.bucketName(5))
        assertEquals("unknown", BackgroundCheck.bucketName(0))
    }
}
