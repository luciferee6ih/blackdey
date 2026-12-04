package com.uacspoofer.mobile.engine.amnezia

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AmneziaPhase { IDLE, CONNECTING, HANDSHAKE, EXIT_CHECK, CONNECTED, FAILED }

@Immutable
data class AmneziaStatus(
    val phase: AmneziaPhase = AmneziaPhase.IDLE,
    val detail: String = "",
    val configId: String? = null,
    val configName: String = "",
    /** Exit country measured through the tunnel (ISO code), empty until the exit check ran. */
    val countryCode: String = "",
    val latencyMs: Long? = null,
)

object AmneziaStatusStore {
    private val mutable = MutableStateFlow(AmneziaStatus())
    val status: StateFlow<AmneziaStatus> = mutable.asStateFlow()

    /** Entry SOCKS of the running tunnel (the Iran split, or the core); 0 when none. */
    @Volatile var socksPort: Int = 0

    fun update(transform: (AmneziaStatus) -> AmneziaStatus) { mutable.value = transform(mutable.value) }
    fun reset() { mutable.value = AmneziaStatus() }
}
