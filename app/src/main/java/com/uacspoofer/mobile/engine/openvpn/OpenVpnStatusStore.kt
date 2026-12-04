package com.uacspoofer.mobile.engine.openvpn

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class OpenVpnPhase { IDLE, CONNECTING, HANDSHAKE, EXIT_CHECK, CONNECTED, FAILED }

@Immutable
data class OpenVpnStatus(
    val phase: OpenVpnPhase = OpenVpnPhase.IDLE,
    val detail: String = "",
    val profileId: String? = null,
    val profileName: String = "",
    /** Exit country measured through the tunnel (ISO code), empty until the exit check ran. */
    val countryCode: String = "",
    val latencyMs: Long? = null,
)

object OpenVpnStatusStore {
    private val mutable = MutableStateFlow(OpenVpnStatus())
    val status: StateFlow<OpenVpnStatus> = mutable.asStateFlow()

    /** Entry SOCKS of the running tunnel (the Iran split, or the core); 0 when none. */
    @Volatile var socksPort: Int = 0

    fun update(transform: (OpenVpnStatus) -> OpenVpnStatus) { mutable.value = transform(mutable.value) }
    fun reset() { mutable.value = OpenVpnStatus() }
}
