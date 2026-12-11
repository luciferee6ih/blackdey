package com.uacspoofer.mobile.engine.direct

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Rules for DIRECT UAC's combined route, WARP (WireGuard) carried over the Direct HTTP/2
 * carrier. Two legs mean two ways to fail, and the startup check used to treat the pair like a
 * single hop.
 *
 * - Every check request crosses Xray, the WireGuard tunnel and the fragmented HTTP/2 carrier,
 *   and pays DNS + TCP + TLS inside WireGuard first. A device log showed the first round time
 *   out on all four sites at 4 s and the second pass with one site at 4054 ms: on a slower
 *   carrier the same route fails every round although it works. The combined route gets 8 s.
 * - When the WARP leg cannot come up (no carrier, WireGuard handshake, both carriers fail the
 *   check) the engine no longer fails as a whole: the Direct leg alone (serverless DPI bypass)
 *   still opens most sites, so the session drops to it and says so.
 */
internal object DirectChainPolicy {
    const val PLAIN_PROBE_TIMEOUT_MS = 4_000
    const val CHAINED_PROBE_TIMEOUT_MS = 8_000

    fun probeTimeoutMs(chained: Boolean): Int = if (chained) CHAINED_PROBE_TIMEOUT_MS else PLAIN_PROBE_TIMEOUT_MS

    fun fallsBackToPlain(chained: Boolean, error: Throwable): Boolean =
        chained && error !is CancellationException
}

/**
 * Runs the combined route; on failure of either leg, runs [connectPlain] once (Direct only).
 * A plain (not combined) connect is never retried here. The plain attempt's own failure is
 * thrown with the combined failure attached as suppressed, so the log shows both.
 */
internal suspend fun connectWithLegFallback(
    chained: Boolean,
    connectChained: suspend () -> Unit,
    connectPlain: suspend (chainedFailure: Throwable) -> Unit,
) {
    try {
        connectChained()
    } catch (error: Throwable) {
        if (!DirectChainPolicy.fallsBackToPlain(chained, error)) throw error
        currentCoroutineContext().ensureActive()
        try {
            connectPlain(error)
        } catch (plain: Throwable) {
            if (plain !== error) plain.addSuppressed(error)
            throw plain
        }
    }
}
