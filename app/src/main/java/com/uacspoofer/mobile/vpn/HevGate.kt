package com.uacspoofer.mobile.vpn

import com.uacspoofer.mobile.engine.tor.HevSocks5Tunnel
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource

/**
 * The one door to the HEV tun2socks core, which is a single native instance per process.
 *
 * HEV's native stop asks its worker to quit and then joins it while holding the library's own
 * lock. On a phone whose network just changed (log 2026-12-11 19:25:06: Psiphon stopped in
 * 300 ms, then "[TUN] HEV stopped" never came) that join can sit for minutes, and every Kotlin
 * monitor held around the call (PowTun2Socks, SocksTunRelay) froze with it. The next connect,
 * even a different engine, then waited on those monitors and stayed on "connecting" forever.
 *
 * Here the native stop runs on its own thread and callers wait a bounded time. While a stop is
 * still running the core counts as [busy]: nothing calls into it (a start would block on the
 * same native lock), and a session that wanted HEV uses the other TUN backend instead.
 */
internal object HevGate {
    internal interface Native {
        fun start(configPath: String, fd: Int): Boolean
        fun stop(): Boolean
        fun isRunning(): Boolean
        fun stats(): LongArray?
    }

    private object Real : Native {
        override fun start(configPath: String, fd: Int) = HevSocks5Tunnel.TProxyStartService(configPath, fd)
        override fun stop() = HevSocks5Tunnel.TProxyStopService()
        override fun isRunning() = HevSocks5Tunnel.TProxyIsRunning()
        override fun stats(): LongArray? = HevSocks5Tunnel.TProxyGetStats()
    }

    /** Swapped by tests only. */
    @Volatile internal var native: Native = Real

    const val STOP_WAIT_MS = 3_000L

    private val lock = Any()
    @Volatile private var stopThread: Thread? = null
    @Volatile private var stopStartedAtMs = 0L
    @Volatile private var reportedStuck = false

    /** A native stop is still running; the core must not be touched until it returns. */
    val busy: Boolean get() = stopThread?.isAlive == true

    /** How long the current stop has been running, 0 when none is. */
    fun busyForMs(nowMs: Long = System.currentTimeMillis()): Long =
        if (busy) (nowMs - stopStartedAtMs).coerceAtLeast(0L) else 0L

    /**
     * Waits up to [waitMs] for an earlier stop to finish. True when the core is free.
     */
    fun awaitIdle(waitMs: Long): Boolean {
        val thread = stopThread ?: return true
        if (!thread.isAlive) return true
        runCatching { thread.join(waitMs.coerceAtLeast(1L)) }
        return !thread.isAlive
    }

    /** Starts the core. Throws [IllegalStateException] when an earlier stop still holds it. */
    fun start(configPath: String, fd: Int, waitMs: Long = STOP_WAIT_MS): Boolean {
        check(awaitIdle(waitMs)) { BUSY_MESSAGE }
        return native.start(configPath, fd)
    }

    /**
     * Stops the core and waits at most [waitMs]. True when the stop finished; false when it is
     * still running in the background (the core then stays [busy] until it returns).
     * Never starts a second native stop while one is in flight.
     */
    fun stop(waitMs: Long = STOP_WAIT_MS): Boolean {
        val thread = synchronized(lock) {
            stopThread?.takeIf { it.isAlive } ?: Thread({
                try {
                    runCatching { native.stop() }
                        .onFailure { AppLogRepository.warning(LogSource.TUN, "[TUN] HEV stop failed", it) }
                } finally {
                    if (reportedStuck) {
                        reportedStuck = false
                        AppLogRepository.info(
                            LogSource.TUN,
                            "[TUN] HEV finished stopping after ${(System.currentTimeMillis() - stopStartedAtMs) / 1000}s",
                        )
                    }
                }
            }, "uac-hev-stop").also {
                it.isDaemon = true
                stopStartedAtMs = System.currentTimeMillis()
                stopThread = it
                it.start()
            }
        }
        runCatching { thread.join(waitMs.coerceAtLeast(1L)) }
        if (!thread.isAlive) return true
        if (!reportedStuck) {
            reportedStuck = true
            AppLogRepository.warning(
                LogSource.TUN,
                "[TUN] HEV is still stopping after ${waitMs / 1000}s; continuing without waiting for it",
            )
        }
        return false
    }

    /** False while a stop is in flight (asking would block on the native lock). */
    fun isRunning(): Boolean = if (busy) false else runCatching { native.isRunning() }.getOrDefault(false)

    /** Null while a stop is in flight. */
    fun stats(): LongArray? = if (busy) null else runCatching { native.stats() }.getOrNull()

    /** Tests: forget a finished stop thread. */
    internal fun resetForTest() {
        synchronized(lock) {
            stopThread?.let { if (it.isAlive) it.interrupt() }
            stopThread = null
            reportedStuck = false
            stopStartedAtMs = 0L
        }
    }

    const val BUSY_MESSAGE = "HEV is still stopping from the previous session"
}
