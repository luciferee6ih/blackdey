package com.uacspoofer.mobile.engine.fluxcore

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class FluxcorePhase { IDLE, CONNECTING, CONNECTED, FAILED }

@Immutable
data class FluxcoreStatus(
    val phase: FluxcorePhase = FluxcorePhase.IDLE,
    val detail: String = "",
    val transport: String = "",
    val latencyMs: Long? = null,
)

object FluxcoreStatusStore {
    private val mutable = MutableStateFlow(FluxcoreStatus())
    val status: StateFlow<FluxcoreStatus> = mutable.asStateFlow()

    @Volatile var socksPort: Int = 0

    fun update(transform: (FluxcoreStatus) -> FluxcoreStatus) {
        mutable.value = transform(mutable.value)
    }

    fun reset() {
        mutable.value = FluxcoreStatus()
    }
}

