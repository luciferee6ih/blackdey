package com.uacspoofer.mobile.runtime

import android.app.ActivityManager
import android.content.Context

/**
 * Go runtime knobs for every Go core the app runs: the exec'd binaries (xray, sing-box style
 * cores, add-on engines) and the gomobile libraries loaded in-process.
 *
 * Defaults of the Go runtime are tuned for servers: one OS thread per core for the scheduler
 * (8 on most phones), GC at +100% heap growth, and freed memory kept mapped (MADV_FREE) so RSS
 * looks high until the kernel is under pressure. On a phone that means extra wakeups, more RAM
 * and the app looking huge in the battery / memory screens.
 *
 * Only resource use changes here; no protocol or engine behaviour depends on these values.
 * Values already set (by a site that needs its own GOGC, or by the user) are never overridden.
 */
object GoRuntimeEnv {
    data class Profile(
        val maxProcs: Int,
        val gcPercent: Int,
        val memLimitMiB: Int,
    )

    /** Pure decision so it can be unit tested without a device. */
    fun profileFor(cores: Int, lowRamDevice: Boolean, totalMemMiB: Long): Profile {
        val lowEnd = lowRamDevice || (totalMemMiB in 1..2_048L) || cores <= 2
        val procs = if (lowEnd) 1 else 2
        // Soft limit only: the GC works harder near it, nothing is killed. Generous enough that a
        // busy tunnel never sits at the limit (which would cost CPU instead of saving RAM).
        val limit = when {
            lowEnd -> 160
            totalMemMiB in 1..4_096L -> 256
            else -> 384
        }
        return Profile(maxProcs = procs, gcPercent = 50, memLimitMiB = limit)
    }

    fun vars(profile: Profile): Map<String, String> = linkedMapOf(
        "GOMAXPROCS" to profile.maxProcs.toString(),
        "GOGC" to profile.gcPercent.toString(),
        "GOMEMLIMIT" to "${profile.memLimitMiB}MiB",
        // Return freed pages to the kernel right away so RSS drops after a burst.
        "GODEBUG" to "madvdontneed=1",
    )

    @Volatile private var cached: Profile? = null

    fun profile(context: Context?): Profile {
        cached?.let { return it }
        val cores = Runtime.getRuntime().availableProcessors()
        var lowRam = false
        var totalMiB = 0L
        if (context != null) {
            runCatching {
                val am = context.applicationContext.getSystemService(ActivityManager::class.java)
                if (am != null) {
                    lowRam = am.isLowRamDevice
                    val info = ActivityManager.MemoryInfo()
                    am.getMemoryInfo(info)
                    totalMiB = info.totalMem / (1024L * 1024L)
                }
            }
        }
        return profileFor(cores, lowRam, totalMiB).also { if (context != null) cached = it }
    }

    /**
     * Adds the Go knobs to a child process environment (ProcessBuilder.environment()).
     * Keys the caller already set win; GODEBUG is merged instead of replaced.
     */
    fun applyTo(env: MutableMap<String, String>, context: Context?) {
        merge(env, vars(profile(context)))
    }

    /** Pure merge used by [applyTo]; visible for tests. */
    internal fun merge(env: MutableMap<String, String>, wanted: Map<String, String>) {
        for ((key, value) in wanted) {
            val current = env[key]
            when {
                current.isNullOrBlank() -> env[key] = value
                key == "GODEBUG" && !current.contains("madvdontneed") -> env[key] = "$current,$value"
                else -> Unit
            }
        }
    }

    @Volatile private var installed = false

    /**
     * Sets the same knobs in this process's own environment, before any gomobile library is
     * loaded, so the in-process Go runtimes (tun2socks, the in-process core, Psiphon) start with
     * them too. Must run early (Application.attachBaseContext / onCreate). Never overwrites.
     */
    fun installInProcess(context: Context?) {
        if (installed) return
        installed = true
        val wanted = vars(profile(context))
        for ((key, value) in wanted) {
            runCatching {
                val current = android.system.Os.getenv(key)
                if (current.isNullOrBlank()) android.system.Os.setenv(key, value, false)
            }
        }
    }
}
