package com.uacspoofer.mobile.vpn

import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/**
 * One thread per relayed connection, with a hard cap: past [MAX_LIVE] live sessions new
 * ones are refused, so stuck connections can't pile up threads until the phone kills the app.
 * A failure inside a session closes that session only.
 */
internal object RelaySessions {
    const val MAX_LIVE = 384
    private val live = AtomicInteger(0)
    @Volatile private var lastWarnMs = 0L

    fun liveCount(): Int = live.get()

    fun spawn(name: String, client: Socket, priority: Int = Thread.NORM_PRIORITY, body: () -> Unit) {
        if (live.incrementAndGet() > MAX_LIVE) {
            live.decrementAndGet()
            runCatching { client.close() }
            val now = System.currentTimeMillis()
            if (now - lastWarnMs > 30_000L) {
                lastWarnMs = now
                AppLogRepository.warning(LogSource.SERVICE, "اتصال‌های باز زیاد شد ($MAX_LIVE)، اتصال تازه رد شد")
            }
            return
        }
        runCatching { client.keepAlive = true }
        val thread = Thread({
            try {
                body()
            } catch (_: Throwable) {
                runCatching { client.close() }
            } finally {
                live.decrementAndGet()
            }
        }, name)
        thread.isDaemon = true
        thread.priority = priority
        try {
            thread.start()
        } catch (_: Throwable) {
            // Out of threads: drop this connection, keep the app alive.
            live.decrementAndGet()
            runCatching { client.close() }
        }
    }
}
