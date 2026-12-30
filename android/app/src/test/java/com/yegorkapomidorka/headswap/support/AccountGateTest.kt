package com.yegorkapomidorka.headswap.support

import com.yegorkapomidorka.headswap.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountGateTest {
    @Test
    fun emailRequiredUntilGoogleOrTypedEmailKnown() {
        assertTrue(AccountGate.signInRequired("", ""))
        assertTrue(AccountGate.signInRequired("  ", " "))
        assertFalse(AccountGate.signInRequired("driver@example.com", ""))
        assertFalse(AccountGate.signInRequired("", "driver@example.com"))
    }

    @Test
    fun everyoneNeedsAnEmailNowAlsoWithoutCredentialManager() {
        // ADR 0091: раньше Android 13 и «без Google» в сборке продавца обходились без почты
        assertTrue(AccountGate.required("", "", seller = false, licenseOk = false))
        assertFalse(AccountGate.required("", "typed@example.com", seller = false, licenseOk = false))
    }

    @Test
    fun sellerBuildAlsoNeedsALicence() {
        assertFalse(AccountGate.required("a@b.co", "", seller = false, licenseOk = false))
        assertTrue(AccountGate.required("a@b.co", "", seller = true, licenseOk = false))
        assertFalse(AccountGate.required("a@b.co", "", seller = true, licenseOk = true))
        assertFalse(AccountGate.required("", "a@b.co", seller = true, licenseOk = true))
        assertTrue(AccountGate.required("", "", seller = true, licenseOk = true))
    }

    @Test
    fun everyLicenceBlockHasItsOwnReason() {
        // CAPA-1: подписка не пускает к машине - причина названа всегда, и только когда не пускает
        for (s in Licensing.State.values()) assertEquals(s.name, s == Licensing.State.OK, AccountGate.licenceNotice(s) == null)
        assertEquals(R.string.acc_lic_expired, AccountGate.licenceNotice(Licensing.State.EXPIRED))
        assertEquals(R.string.acc_lic_suspended, AccountGate.licenceNotice(Licensing.State.SUSPENDED))
    }

    @Test
    fun emailAndOptionalPhoneChecks() {
        assertTrue(SupportCloud.emailOk("driver@example.com"))
        assertTrue(SupportCloud.emailOk("  a.b@mail.jo "))
        assertFalse(SupportCloud.emailOk(""))
        assertFalse(SupportCloud.emailOk("driver@example"))
        assertFalse(SupportCloud.emailOk("dri ver@example.com"))
        assertFalse(SupportCloud.emailOk("a@b@c.com"))
        assertTrue(SupportCloud.phoneOk(""))
        assertTrue(SupportCloud.phoneOk("+962 79 123 4567"))
        assertTrue(SupportCloud.phoneOk("0791234567"))
        assertFalse(SupportCloud.phoneOk("12345"))
        assertFalse(SupportCloud.phoneOk("07912a4567"))
        assertFalse(SupportCloud.phoneOk("+1234567890123456"))
        // арабские цифры и скобки с клавиатуры номера
        assertTrue(SupportCloud.phoneOk("٠٧٩١٢٣٤٥٦٧"))
        assertEquals("0791234567", SupportCloud.normPhone("٠٧٩١٢٣٤٥٦٧"))
        assertEquals("+962 79 1234567", SupportCloud.normPhone("+962 (79) 123.4567"))
        assertTrue(SupportCloud.phoneOk("(079) 123-4567"))
    }

    @Test
    fun licenceStates() {
        val now = 1_000_000_000_000L
        assertEquals(Licensing.State.OK, Licensing.state("active", now + 1, now))
        assertEquals(Licensing.State.EXPIRED, Licensing.state("active", now, now))
        assertEquals(Licensing.State.PENDING, Licensing.state("pending", 0, now))
        assertEquals(Licensing.State.SUSPENDED, Licensing.state("suspended", now + 1, now))
        assertEquals(Licensing.State.NONE, Licensing.state("", 0, now))
        assertEquals(now + 30 * Licensing.DAY_MS, Licensing.expiryFor(now, 30))
        assertEquals(now, Licensing.expiryFor(now, -5))
        // без сверки с сервером больше недели кэш не действует
        assertEquals(Licensing.State.OK, Licensing.cachedState("active", now + 30 * Licensing.DAY_MS, now - Licensing.DAY_MS, now))
        assertEquals(Licensing.State.NONE, Licensing.cachedState("active", now + 30 * Licensing.DAY_MS, now - 8 * Licensing.DAY_MS, now))
    }

    @Test
    fun firestoreTimesParse() {
        val t = SupportCloud.parseTime("2026-11-15T10:00:00Z")
        assertEquals(t, SupportCloud.parseTime("2026-11-15T10:00:00.123456Z"))
        assertTrue(t > 0)
        assertEquals(0L, SupportCloud.parseTime(""))
        assertEquals(SupportCloud.parseTime(SupportCloud.rfc3339(java.util.Date(t))), t)
    }
}
