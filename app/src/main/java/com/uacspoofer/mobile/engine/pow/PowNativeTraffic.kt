package com.uacspoofer.mobile.engine.pow

/**
 * Turns the native core's traffic ticks into one session total.
 *
 * The core reports running totals per tunnel instance; a reconnect inside the core (or a fresh
 * outer leg after a rebuild) starts again from zero. A drop is therefore a new instance, not
 * negative traffic: the previous instance's last totals are banked and counting continues.
 */
internal class PowNativeTraffic {
    private var bankedTx = 0L
    private var bankedRx = 0L
    private var lastTx = 0L
    private var lastRx = 0L

    @Synchronized
    fun reset() {
        bankedTx = 0L
        bankedRx = 0L
        lastTx = 0L
        lastRx = 0L
    }

    /** Returns the session totals (tx, rx) after this tick. Negative input is ignored. */
    @Synchronized
    fun update(tx: Long, rx: Long): Pair<Long, Long> {
        if (tx < 0L || rx < 0L) return (bankedTx + lastTx) to (bankedRx + lastRx)
        if (tx < lastTx || rx < lastRx) {
            bankedTx += lastTx
            bankedRx += lastRx
        }
        lastTx = tx
        lastRx = rx
        return (bankedTx + lastTx) to (bankedRx + lastRx)
    }
}
