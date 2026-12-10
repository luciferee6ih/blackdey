package com.uacspoofer.mobile.engine.opera

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class OperaPhase { IDLE, CONNECTING, CONNECTED, FAILED }

@Immutable
data class OperaStatus(
    val phase: OperaPhase = OperaPhase.IDLE,
    val detail: String = "",
    val region: String = "",
    val latencyMs: Long? = null,
)

object OperaStatusStore {
    private val mutable = MutableStateFlow(OperaStatus())
    val status: StateFlow<OperaStatus> = mutable.asStateFlow()

    /** Entry SOCKS port of the running tunnel (Iran split or opera-proxy itself); 0 when idle. */
    @Volatile var socksPort: Int = 0

    fun update(transform: (OperaStatus) -> OperaStatus) {
        mutable.value = transform(mutable.value)
    }

    fun reset() {
        mutable.value = OperaStatus()
    }
}

