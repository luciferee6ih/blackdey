package com.uacspoofer.mobile.engine.foxy

/**
 * When and how the Firefox account's access token is renewed. Pure, unit-tested.
 *
 * Why the account fell out after hours or days: the token was renewed only once it had already
 * expired, over the phone's own network (Blackdey keeps its control-plane calls off the tunnel),
 * in a single try. On a filtered network that one try failed, the expired token could not mint a
 * proxy pass, and the engine showed as unavailable until a sign-in. A storage read that failed
 * for a moment (Keystore locked after a reboot) was also read as "not signed in".
 *
 * Now: renew ahead of expiry, keep using a still-valid token when renewal fails, retry with a
 * short backoff on the phone's network and through the running tunnel, and treat only Mozilla's
 * own JSON "invalid grant / invalid token" answer as a revoked session.
 */
internal object FxaRefreshPolicy {
    /** Renew once less than this is left, while the old token still works. */
    const val REFRESH_AHEAD_SECONDS = 20 * 60L
    /** Below this the old token is not worth sending. */
    const val MIN_USABLE_SECONDS = 60L
    /** Waits before the 2nd and 3rd rounds (a round = phone network, then tunnel). */
    val BACKOFF_MS = longArrayOf(0L, 2_000L, 5_000L)

    /** Background renewal (while another engine's tunnel is up) starts this early. */
    const val KEEP_ALIVE_AHEAD_SECONDS = 6 * 60 * 60L

    fun keepAliveDue(secondsLeft: Long): Boolean = secondsLeft <= KEEP_ALIVE_AHEAD_SECONDS

    fun needsRefresh(secondsLeft: Long, force: Boolean): Boolean =
        force || secondsLeft <= REFRESH_AHEAD_SECONDS

    fun stillUsable(secondsLeft: Long): Boolean = secondsLeft > MIN_USABLE_SECONDS

    /**
     * Mozilla said the refresh token itself is dead. Only a JSON answer from Mozilla's OAuth
     * server counts: an HTML block page or proxy error that happens to say 400 is a network
     * problem, not a revoked account.
     */
    fun isRevoked(statusCode: Int?, errno: Int?, message: String?, fromJson: Boolean): Boolean {
        if (!fromJson) return false
        if (errno == 108) return true
        if (statusCode != 400 && statusCode != 401) return false
        val text = message.orEmpty()
        return text.contains("invalid_grant", ignoreCase = true) ||
            text.contains("invalid token", ignoreCase = true) ||
            text.contains("unknown refresh token", ignoreCase = true)
    }
}
