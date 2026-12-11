package com.uacspoofer.mobile.simorgh.auto

import com.uacspoofer.mobile.core.ConnectionState

/**
 * Tells "the running engine died on its own" apart from everything else that ends a session.
 * Pure; fed every connection state. A session that was connected and then lands in ERROR —
 * directly, or after the service's own in-place recovery went back to connecting and failed —
 * is a death. A user disconnect (DISCONNECTING / DISCONNECTED), an Auto run (it walks its own
 * list), and Blackdey's own reconnect (it calls failover itself when it fails) are not.
 */
class FailoverTracker {
    private var live = false

    @Synchronized
    fun onState(now: ConnectionState, autoRunning: Boolean, ownRecovery: Boolean): Boolean = when (now) {
        ConnectionState.CONNECTED -> { live = true; false }
        ConnectionState.CONNECTING -> false
        ConnectionState.DISCONNECTING, ConnectionState.DISCONNECTED -> { live = false; false }
        ConnectionState.ERROR -> {
            val died = live && !autoRunning && !ownRecovery
            live = false
            died
        }
    }
}

object FailoverPolicy {
    /** Whether to try another engine now. [underLimit] is ReconnectPolicy's window cap. */
    fun shouldFailover(enabled: Boolean, autoRunning: Boolean, underLimit: Boolean, vpnPermission: Boolean): Boolean =
        enabled && !autoRunning && underLimit && vpnPermission
}
