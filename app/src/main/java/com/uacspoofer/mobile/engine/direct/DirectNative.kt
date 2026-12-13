package com.uacspoofer.mobile.engine.direct

import android.net.VpnService

internal object DirectNative {
    private val loadError = runCatching {
        System.loadLibrary("Direct")
        System.loadLibrary("direct_jni")
    }.exceptionOrNull()

    /** False on an ABI without the Direct core (x86) or when the library failed to load. */
    val available: Boolean get() = loadError == null

    fun attach(service: VpnService) {
        check(loadError == null) { "Direct native core failed to load: ${loadError?.message}" }
        nativeAttach(service)
    }

    // Status and teardown calls also run on paths that never attached (status refresh, stop of an
    // engine that never started). Without the library they must answer "not running" instead of
    // throwing UnsatisfiedLinkError out of a stop.
    fun detach() { if (available) nativeDetach() }
    fun startProxy(config: String): Int {
        check(loadError == null) { "Direct native core failed to load: ${loadError?.message}" }
        return nativeStart(config)
    }
    fun stop(): Int = if (available) nativeStop() else 0
    fun isRunning(): Boolean = available && nativeIsRunning()
    fun isReady(): Boolean = available && nativeIsReady()
    fun lastError(): String = if (available) nativeLastError() else "Direct native core failed to load: ${loadError?.message}"
    fun lastLog(): String = if (available) nativeLastLog() else ""

    @JvmStatic private external fun nativeAttach(service: VpnService)
    @JvmStatic private external fun nativeDetach()
    @JvmStatic private external fun nativeStart(config: String): Int
    @JvmStatic private external fun nativeStop(): Int
    @JvmStatic private external fun nativeIsRunning(): Boolean
    @JvmStatic private external fun nativeIsReady(): Boolean
    @JvmStatic private external fun nativeLastError(): String
    @JvmStatic private external fun nativeLastLog(): String
}
