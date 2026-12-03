package com.yegorkapomidorka.headswap.support

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportTokenRetryTest {
    @Test fun deadRefreshTokensStartOver() {
        assertTrue(SupportCloud.refreshIsDead(400, """{"error":{"code":400,"message":"TOKEN_EXPIRED"}}"""))
        assertTrue(SupportCloud.refreshIsDead(400, """{"error":{"message":"INVALID_REFRESH_TOKEN"}}"""))
        assertTrue(SupportCloud.refreshIsDead(400, """{"error":{"message":"USER_NOT_FOUND"}}"""))
    }

    @Test fun transientOrConfigErrorsKeepTheAccount() {
        // ограничение ключа API, отказ доступа, сбой - не повод сбрасывать владельца и лицензию
        assertFalse(SupportCloud.refreshIsDead(403, """{"error":{"message":"API key not valid"}}"""))
        assertFalse(SupportCloud.refreshIsDead(401, "unauthorized"))
        assertFalse(SupportCloud.refreshIsDead(400, """{"error":{"message":"INVALID_ARGUMENT"}}"""))
        assertFalse(SupportCloud.refreshIsDead(503, "TOKEN_EXPIRED"))
    }

    @Test fun onlyServerBusyOrErrorsAreRetried() {
        assertTrue(SupportCloud.retryable(429))
        assertTrue(SupportCloud.retryable(500))
        assertTrue(SupportCloud.retryable(503))
        assertFalse(SupportCloud.retryable(400))
        assertFalse(SupportCloud.retryable(403))
        assertFalse(SupportCloud.retryable(409))
    }
}
