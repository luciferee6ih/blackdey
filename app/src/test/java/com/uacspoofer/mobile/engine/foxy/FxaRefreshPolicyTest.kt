package com.uacspoofer.mobile.engine.foxy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FxaRefreshPolicyTest {
    @Test
    fun renewsAheadOfExpiryNotOnlyAfterIt() {
        assertFalse(FxaRefreshPolicy.needsRefresh(secondsLeft = 3 * 3600, force = false))
        assertTrue(FxaRefreshPolicy.needsRefresh(secondsLeft = 10 * 60, force = false))
        assertTrue(FxaRefreshPolicy.needsRefresh(secondsLeft = 0, force = false))
        assertTrue(FxaRefreshPolicy.needsRefresh(secondsLeft = 3 * 3600, force = true))
    }

    @Test
    fun aStillValidTokenIsKeptWhenRenewalFails() {
        assertTrue(FxaRefreshPolicy.stillUsable(10 * 60))
        assertFalse(FxaRefreshPolicy.stillUsable(30))
    }

    @Test
    fun keepAliveOnlyWithinHoursOfExpiry() {
        assertFalse(FxaRefreshPolicy.keepAliveDue(20 * 3600))
        assertTrue(FxaRefreshPolicy.keepAliveDue(5 * 3600))
        assertTrue(FxaRefreshPolicy.keepAliveDue(0))
    }

    @Test
    fun onlyMozillasJsonRevocationSignsOut() {
        assertTrue(FxaRefreshPolicy.isRevoked(400, 108, "Invalid token", fromJson = true))
        assertTrue(FxaRefreshPolicy.isRevoked(400, null, "invalid_grant", fromJson = true))
        assertTrue(FxaRefreshPolicy.isRevoked(401, null, "Unknown refresh token", fromJson = true))
        // A filter's HTML block page that says 400 and happens to contain the words.
        assertFalse(FxaRefreshPolicy.isRevoked(400, null, "<html>invalid token 108</html>", fromJson = false))
        // Throttling, server errors and bot walls are not revocations.
        assertFalse(FxaRefreshPolicy.isRevoked(429, 114, "Client has sent too many requests", fromJson = true))
        assertFalse(FxaRefreshPolicy.isRevoked(500, null, "Internal Server Error", fromJson = true))
        assertFalse(FxaRefreshPolicy.isRevoked(503, null, "invalid token", fromJson = true))
    }
}
