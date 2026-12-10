package com.uacspoofer.mobile.runtime

import android.content.Context

/**
 * Starts a native core with the mobile Go runtime knobs ([GoRuntimeEnv]) and registers it in
 * [ChildProcesses], so it can be counted and reaped if its owner forgets to stop it.
 * Drop-in for `ProcessBuilder.start()`.
 */
fun ProcessBuilder.startTracked(name: String, context: Context? = null): Process {
    GoRuntimeEnv.applyTo(environment(), context)
    return ChildProcesses.track(name, start())
}
