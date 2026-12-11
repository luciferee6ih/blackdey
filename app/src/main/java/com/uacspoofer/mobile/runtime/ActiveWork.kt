package com.uacspoofer.mobile.runtime

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Job

/**
 * Counts the long-running loops (stats, notification, health, widget, ping...) that are alive
 * right now, so a debug build can show that nothing runs while disconnected and only the tunnel
 * runs with the screen off. Cheap: one map entry per loop, removed when its Job completes.
 */
object ActiveWork {
    private val counts = ConcurrentHashMap<String, AtomicInteger>()

    /** Registers [job] under [name] until it completes. Returns [job]. */
    fun track(name: String, job: Job): Job {
        counts.getOrPut(name) { AtomicInteger() }.incrementAndGet()
        job.invokeOnCompletion { release(name) }
        return job
    }

    /** For loops that are not a Job (a thread, a callback registration). Pair with [release]. */
    fun begin(name: String) {
        counts.getOrPut(name) { AtomicInteger() }.incrementAndGet()
    }

    fun release(name: String) {
        val c = counts[name] ?: return
        if (c.decrementAndGet() <= 0) counts.remove(name, c)
    }

    fun names(): List<String> = counts.entries
        .filter { it.value.get() > 0 }
        .map { if (it.value.get() > 1) "${it.key}x${it.value.get()}" else it.key }
        .sorted()

    fun count(): Int = counts.values.sumOf { it.get().coerceAtLeast(0) }

    /** One line: "jobs=2 [notif,stats] procs=1 [xray]". */
    fun summary(): String {
        val jobs = names()
        val procs = ChildProcesses.aliveNames()
        return "jobs=${count()} ${jobs.joinToString(",", "[", "]")} procs=${procs.size} ${procs.joinToString(",", "[", "]")}"
    }

    internal fun clearForTest() = counts.clear()
}
