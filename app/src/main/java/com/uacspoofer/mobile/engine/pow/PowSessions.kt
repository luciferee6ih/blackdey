package com.uacspoofer.mobile.engine.pow

import java.util.concurrent.atomic.AtomicLong

/**
 * Who owns the process-wide PoW natives right now. Each connect claims a new epoch after it
 * has cleared the previous session; a stop from an older epoch (a stuck teardown that returns
 * late, a force-release reaper) must leave the shared engine to the session that replaced it.
 */
internal object PowSessions {
    private val epoch = AtomicLong(0L)

    fun claim(): Long = epoch.incrementAndGet()

    /** True for the newest claim, and for a coordinator that never claimed (nothing newer exists to protect). */
    fun owns(token: Long): Boolean = token == 0L && epoch.get() == 0L || token == epoch.get()

    internal fun currentForTest(): Long = epoch.get()
}
