package com.uacspoofer.mobile.engine.pow

/**
 * Psiphon's own NetworkMonitor treats our VPN interface coming up as a network change and
 * kills the tunnel it has just built. Owner log 2026-12-11: Psiphon connected 19:23:16.7, our
 * TUN came up 19:23:18.0, "set current active network VPN" -> "terminated tunnel" 19:23:18.6,
 * traffic only again at 19:23:31.6 (13 s lost); at 19:24:51 the same kill never recovered and
 * ended in an auto-reconnect. The gate was only on behind WARP; it is now on whenever Psiphon
 * serves our device TUN, and real underlying network changes are passed to Psiphon by us.
 */
internal object PsiphonNetworkGate {
    /** True when Psiphon's own network-change reaction must be suppressed. */
    fun suppressOwnMonitor(hasUpstreamProxy: Boolean, servesDeviceTun: Boolean): Boolean =
        hasUpstreamProxy || servesDeviceTun
}

/**
 * Which real (non-VPN) network Psiphon is riding on, so that only the loss of that network is
 * passed on as "network changed". Network handles are plain longs so this is testable.
 */
internal class UnderlyingNetworkTracker {
    private var current: Long? = null

    @Synchronized
    fun baseline(handle: Long?) {
        current = handle
    }

    /** A network became available. Adopted as current when none is known (after a loss). */
    @Synchronized
    fun onAvailable(handle: Long) {
        if (current == null) current = handle
    }

    /** True when the lost network is the one Psiphon uses: forward a network change. */
    @Synchronized
    fun onLost(handle: Long): Boolean {
        if (current != handle) return false
        current = null
        return true
    }

    @Synchronized
    fun current(): Long? = current
}
