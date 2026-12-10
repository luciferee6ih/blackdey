package com.uacspoofer.mobile.engine.cloudflare

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CfPhase { IDLE, CONNECTING, CONNECTED, FAILED }

@Immutable
data class CfStatus(
    val phase: CfPhase = CfPhase.IDLE,
    val detail: String = "",
    val modeLabel: String = "",
    val latencyMs: Long? = null,
)

object CfStatusStore {
    private val mutable = MutableStateFlow(CfStatus())
    val status: StateFlow<CfStatus> = mutable.asStateFlow()

    @Volatile var socksPort: Int = 0

    fun update(transform: (CfStatus) -> CfStatus) {
        mutable.value = transform(mutable.value)
    }

    fun reset() {
        mutable.value = CfStatus()
    }
}

