package com.uacspoofer.mobile.engine.softether

/**
 * JNI bridge to `libsoftether_client.so`.
 *
 * The native library is built separately with the NDK in CI and may not be bundled in local
 * builds or JVM unit-test environments. Every caller must check [isAvailable] before invoking
 * any external JNI method.
 */
object SoftEtherNative {
    const val LIBRARY_NAME = "softether_client"

    private val loadResult: Result<Unit> = runCatching {
        System.loadLibrary(LIBRARY_NAME)
    }

    val loadError: Throwable?
        get() = loadResult.exceptionOrNull()

    fun isAvailable(): Boolean = loadResult.isSuccess

    external fun connect(
        host: String,
        port: Int,
        hub: String,
        user: String,
        pass: String,
        rudp: Boolean,
        tunFd: Int,
    ): Int

    external fun disconnect()

    external fun status(): String
}
