package com.uacspoofer.mobile.engine.softether

import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SoftEtherMissingException : IllegalStateException(SoftEtherCore.NATIVE_MISSING_MESSAGE)

enum class SoftEtherState {
    STOPPED,
    CONNECTING,
    CONNECTED,
    DISCONNECTING,
    ERROR,
}

/**
 * Lifecycle wrapper around [SoftEtherNative] for a SoftEther tunnel over an Android TUN fd.
 *
 * Mirrors [com.uacspoofer.mobile.engine.openvpn.OpenVpnCore] logging conventions while keeping
 * the app compilable and testable when `libsoftether_client.so` is not bundled.
 */
object SoftEtherCore {
    const val NATIVE_MISSING_MESSAGE = "SoftEther native library not bundled"

    private val lock = Any()
    private val mutableState = MutableStateFlow(SoftEtherState.STOPPED)
    val state: StateFlow<SoftEtherState> = mutableState.asStateFlow()

    @Volatile var lastError: String? = null
        private set

    @Volatile var activeProfile: SoftEtherProfile? = null
        private set

    fun isAvailable(): Boolean = SoftEtherNative.isAvailable()

    fun start(profile: SoftEtherProfile, tunFd: Int): Result<Unit> = synchronized(lock) {
        if (!SoftEtherNative.isAvailable()) {
            lastError = NATIVE_MISSING_MESSAGE
            mutableState.value = SoftEtherState.ERROR
            AppLogRepository.warning(LogSource.SERVICE, "[SOFTETHER] $NATIVE_MISSING_MESSAGE")
            return Result.failure(SoftEtherMissingException())
        }
        if (tunFd < 0) {
            val msg = "Invalid TUN file descriptor: $tunFd"
            lastError = msg
            mutableState.value = SoftEtherState.ERROR
            AppLogRepository.warning(LogSource.SERVICE, "[SOFTETHER] $msg")
            return Result.failure(IllegalArgumentException(msg))
        }

        lastError = null
        activeProfile = profile
        mutableState.value = SoftEtherState.CONNECTING
        AppLogRepository.info(
            LogSource.SERVICE,
            "[SOFTETHER] dial ${profile.endpoint} hub=${profile.hub} transport=${profile.transport.wireName}",
        )

        val rc = runCatching {
            SoftEtherNative.connect(
                host = profile.host,
                port = profile.port,
                hub = profile.hub,
                user = profile.username,
                pass = profile.password,
                rudp = profile.transport == SoftEtherTransport.RUDP,
                tunFd = tunFd,
            )
        }.getOrElse { err ->
            val msg = "native connect threw ${err.javaClass.simpleName}: ${err.message.orEmpty().take(160)}"
            lastError = msg
            activeProfile = null
            mutableState.value = SoftEtherState.ERROR
            AppLogRepository.error(LogSource.SERVICE, "[SOFTETHER] $msg")
            return Result.failure(IllegalStateException(msg, err))
        }

        if (rc != 0) {
            val nativeStatus = runCatching { SoftEtherNative.status() }.getOrNull().orEmpty().take(160)
            val msg = if (nativeStatus.isNotBlank()) {
                "connect failed (code $rc): $nativeStatus"
            } else {
                "connect failed (code $rc)"
            }
            lastError = msg
            activeProfile = null
            mutableState.value = SoftEtherState.ERROR
            AppLogRepository.warning(LogSource.SERVICE, "[SOFTETHER] $msg")
            return Result.failure(IllegalStateException(msg))
        }

        mutableState.value = SoftEtherState.CONNECTED
        AppLogRepository.info(LogSource.SERVICE, "[SOFTETHER] connected ${profile.endpoint}")
        Result.success(Unit)
    }

    fun stop(): Unit = synchronized(lock) {
        if (!SoftEtherNative.isAvailable()) {
            activeProfile = null
            mutableState.value = SoftEtherState.STOPPED
            return
        }
        if (mutableState.value == SoftEtherState.STOPPED) return

        mutableState.value = SoftEtherState.DISCONNECTING
        AppLogRepository.info(LogSource.SERVICE, "[SOFTETHER] stopping tunnel")
        runCatching { SoftEtherNative.disconnect() }
            .onFailure { AppLogRepository.warning(LogSource.SERVICE, "[SOFTETHER] disconnect failed", it) }
        activeProfile = null
        mutableState.value = SoftEtherState.STOPPED
    }

    fun status(): String {
        if (!SoftEtherNative.isAvailable()) return NATIVE_MISSING_MESSAGE
        return runCatching { SoftEtherNative.status() }
            .getOrElse { "error: ${it.message.orEmpty().take(160)}" }
    }
}
