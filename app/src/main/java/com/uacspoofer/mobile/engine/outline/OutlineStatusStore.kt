package com.uacspoofer.mobile.engine.outline

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class OutlinePhase { IDLE, CONNECTING, HANDSHAKE, EXIT_CHECK, CONNECTED, FAILED }

@Immutable
data class OutlineStatus(
    val phase: OutlinePhase = OutlinePhase.IDLE,
    val detail: String = "",
    val keyId: String? = null,
    val keyName: String = "",
    /** Exit country measured through the tunnel (ISO code), empty until the exit check ran. */
    val countryCode: String = "",
    val latencyMs: Long? = null,
)

object OutlineStatusStore {
    private val mutable = MutableStateFlow(OutlineStatus())
    val status: StateFlow<OutlineStatus> = mutable.asStateFlow()

    /** Entry SOCKS of the running tunnel (the Iran split, or the core); 0 when none. */
    @Volatile var socksPort: Int = 0

    fun update(transform: (OutlineStatus) -> OutlineStatus) { mutable.value = transform(mutable.value) }
    fun reset() { mutable.value = OutlineStatus() }
}
