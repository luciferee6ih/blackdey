package com.uacspoofer.mobile.core

/**
 * Small, pure rules for the connect/disconnect lifecycle. Kept free of Android so the rules
 * that decide "is this stuck", "is this a real network change" and "may we reconnect now"
 * are unit-tested on their own (see SessionLifecycleTest).
 */

/**
 * Tells a real change of the phone's network apart from our own VPN appearing.
 *
 * The default-network callback also fires when this app's TUN comes up (the app is not
 * excluded from its own VPN for engines whose helpers run in-process). Log 2026-12-11
 * 19:24:51: WARP UAC came up, Psiphon re-dialled behind the new TUN, the "network change"
 * check probed during that re-dial, declared the tunnel dead and tore down a session that
 * was recovering; that teardown then hung.
 */
class UnderlyingNetworkTracker {
    private var last: String? = null

    /**
     * Called for each new default network. True only when the underlying (non-VPN) network
     * really changed since the last one seen.
     */
    @Synchronized
    fun onDefaultNetwork(key: String, isVpn: Boolean): Boolean {
        if (isVpn) return false
        val previous = last
        last = key
        return previous != null && previous != key
    }
}

/**
 * How automatic reconnects (health check, network change) are allowed to run: never more
 * than [maxPerWindow] in [windowMs], never right after a session came up (its first seconds
 * are a re-dial, not a failure), and with a growing gap after each reconnect that did not
 * lead to a working session, so a dead network does not spin stop/start cycles.
 */
class ReconnectPolicy(
    private val maxPerWindow: Int = 3,
    private val windowMs: Long = 15 * 60_000L,
    private val connectGraceMs: Long = 30_000L,
    private val baseGapMs: Long = 20_000L,
    private val maxGapMs: Long = 5 * 60_000L,
) {
    private val times = ArrayDeque<Long>()
    private var failedInRow = 0
    private var lastAtMs = 0L

    enum class Verdict { ALLOW, TOO_SOON_AFTER_CONNECT, BACKOFF, LIMIT }

    @Synchronized
    fun check(nowMs: Long, connectedSinceMs: Long): Verdict {
        while (times.isNotEmpty() && nowMs - times.first() > windowMs) times.removeFirst()
        if (connectedSinceMs > 0L && nowMs - connectedSinceMs < connectGraceMs) return Verdict.TOO_SOON_AFTER_CONNECT
        if (times.size >= maxPerWindow) return Verdict.LIMIT
        if (failedInRow > 0 && nowMs - lastAtMs < gapMs()) return Verdict.BACKOFF
        return Verdict.ALLOW
    }

    /**
     * Whether one more attempt fits the window cap, ignoring the backoff gap. Used for the
     * failover that directly follows a failed same-engine reconnect: it is the next step of that
     * one recovery, not a new one, but it still counts against [maxPerWindow].
     */
    @Synchronized
    fun underLimit(nowMs: Long): Boolean {
        while (times.isNotEmpty() && nowMs - times.first() > windowMs) times.removeFirst()
        return times.size < maxPerWindow
    }

    @Synchronized
    fun recordAttempt(nowMs: Long) {
        times.addLast(nowMs)
        lastAtMs = nowMs
    }

    /** The reconnect ended in a working session: the backoff resets. */
    @Synchronized
    fun recordOutcome(connected: Boolean) {
        failedInRow = if (connected) 0 else failedInRow + 1
    }

    @Synchronized
    fun gapMs(): Long = if (failedInRow <= 0) 0L else
        (baseGapMs * (1L shl (failedInRow - 1).coerceAtMost(6))).coerceAtMost(maxGapMs)
}

/**
 * Upper bounds on "connecting". [hardCapMs] is the longest any engine may take in total;
 * [stallMs] is how long a connect may go without a single sign of progress (a log line from
 * the engine). A connect stuck behind a hung native call logs nothing (19:25:11 to 19:25:35
 * in the 2026-12-11 log), so the stall bound is what catches it.
 */
class ConnectWatchdog(
    val hardCapMs: Long = DEFAULT_HARD_CAP_MS,
    val stallMs: Long = DEFAULT_STALL_MS,
) {
    enum class Verdict { OK, STALLED, OVER_TIME }

    fun verdict(startedAtMs: Long, lastProgressMs: Long, nowMs: Long): Verdict {
        if (nowMs - startedAtMs >= hardCapMs) return Verdict.OVER_TIME
        val since = maxOf(startedAtMs, lastProgressMs)
        if (nowMs - since >= stallMs) return Verdict.STALLED
        return Verdict.OK
    }

    companion object {
        /** Longer than the slowest legitimate path (WARP outer ladder + Psiphon inner window). */
        const val DEFAULT_HARD_CAP_MS = 12 * 60_000L
        const val DEFAULT_STALL_MS = 75_000L
    }
}

/**
 * A session token. Each connect, disconnect or forced stop takes a new one; work that
 * belongs to an older token (a late callback, a watchdog, a reaper) must not touch the
 * session that replaced it.
 */
class SessionEpoch {
    private val counter = java.util.concurrent.atomic.AtomicLong(0L)
    val current: Long get() = counter.get()
    fun next(): Long = counter.incrementAndGet()
    fun isCurrent(token: Long): Boolean = counter.get() == token

    /** Runs [block] only when [token] is still the live session. */
    inline fun <T> ifCurrent(token: Long, block: () -> T): T? = if (isCurrent(token)) block() else null
}

/**
 * A fresh Xray core right after a reconnect can need longer than the 4 s socket timeout for its
 * first handshakes (2026-12-11: the same config connected at 19:19 with 6.6 s latency, then was
 * rejected twice at 19:21 after exactly 4.0 s with every target "Read timed out"). When every
 * target only timed out, the candidate gets one longer probe before it is written off. Any other
 * failure (refused, HTTP error, reset) is a real answer and is not retried.
 */
object ProbeWarmup {
    fun onlyTimeouts(httpSuccess: Boolean, succeededTargets: Int, detail: String): Boolean {
        if (httpSuccess || succeededTargets > 0) return false
        val parts = detail.split(" | ").map(String::trim).filter(String::isNotEmpty)
        if (parts.isEmpty()) return false
        return parts.all { part ->
            part.contains("SocketTimeoutException") || part.contains("timed out", ignoreCase = true)
        }
    }

    const val PATIENT_HTTP_TOTAL_MS = 14_000L
    const val PATIENT_SOCKET_TIMEOUT_MS = 9_000
}
