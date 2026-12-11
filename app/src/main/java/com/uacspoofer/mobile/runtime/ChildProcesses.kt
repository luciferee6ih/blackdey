package com.uacspoofer.mobile.runtime

import android.os.SystemClock

/**
 * Registry of every native core this process exec's (xray, tor, add-on engines, probes).
 *
 * The engine coordinators stop their own processes; this is the safety net for the cases they
 * miss (a stop that timed out, a forced teardown, an exception between start and bookkeeping):
 * after a user disconnect and when the service is destroyed, anything still alive that was
 * started before the teardown began is destroyed, then force-killed. Also feeds the debug
 * counters ([aliveCount]).
 */
object ChildProcesses {
    private class Entry(val name: String, val process: Process, val startedAtMs: Long)

    private val lock = Any()
    private val entries = ArrayList<Entry>()

    /** Monotonic clock used for start stamps; replaceable in tests. */
    @Volatile internal var clock: () -> Long = { SystemClock.elapsedRealtime() }

    /** Registers [process] and returns it, so a spawn site can wrap `.start()` in one call. */
    fun <P : Process> track(name: String, process: P): P {
        synchronized(lock) {
            pruneLocked()
            entries.add(Entry(name, process, clock()))
        }
        return process
    }

    fun now(): Long = clock()

    fun aliveCount(): Int = synchronized(lock) {
        pruneLocked()
        entries.size
    }

    fun aliveNames(): List<String> = synchronized(lock) {
        pruneLocked()
        entries.map { it.name }
    }

    /**
     * Destroys every tracked process started at or before [startedBeforeMs] (default: all), waits
     * up to [graceMs] for them to exit, then force-kills the rest. Returns how many were alive.
     * Blocking; call off the main thread.
     */
    fun reap(reason: String, startedBeforeMs: Long = Long.MAX_VALUE, graceMs: Long = 800L): Int {
        val victims = synchronized(lock) {
            pruneLocked()
            entries.filter { it.startedAtMs <= startedBeforeMs }
        }
        if (victims.isEmpty()) return 0
        victims.forEach { runCatching { it.process.destroy() } }
        val deadline = System.nanoTime() + graceMs * 1_000_000L
        while (victims.any { isAlive(it.process) } && System.nanoTime() < deadline) {
            runCatching { Thread.sleep(25L) }
        }
        victims.filter { isAlive(it.process) }.forEach { entry ->
            if (android.os.Build.VERSION.SDK_INT >= 26) runCatching { entry.process.destroyForcibly() }
            else runCatching { entry.process.destroy() }
        }
        victims.forEach { entry ->
            // Close our ends so reader threads blocked on the pipes finish too.
            if (!isAlive(entry.process)) {
                runCatching { entry.process.outputStream.close() }
            }
        }
        runCatching {
            com.uacspoofer.mobile.logging.AppLogRepository.warning(
                com.uacspoofer.mobile.logging.LogSource.SERVICE,
                "Reaped ${victims.size} leftover core process(es) ($reason): " +
                    victims.joinToString(",") { it.name },
            )
        }
        synchronized(lock) { pruneLocked() }
        return victims.size
    }

    private fun pruneLocked() {
        entries.removeAll { !isAlive(it.process) }
    }

    internal fun clearForTest() = synchronized(lock) { entries.clear() }

    fun isAlive(process: Process): Boolean = try {
        process.exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }
}
