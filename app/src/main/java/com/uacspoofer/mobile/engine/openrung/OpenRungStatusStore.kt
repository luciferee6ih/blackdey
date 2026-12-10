package com.uacspoofer.mobile.engine.openrung

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class OpenRungPhase { IDLE, CONNECTING, CONNECTED, FAILED }

@Immutable
data class OpenRungStatus(
    val phase: OpenRungPhase = OpenRungPhase.IDLE,
    val detail: String = "",
    val relayLabel: String = "",
    val latencyMs: Long? = null,
)

object OpenRungStatusStore {
    private val mutable = MutableStateFlow(OpenRungStatus())
    val status: StateFlow<OpenRungStatus> = mutable.asStateFlow()

    @Volatile var socksPort: Int = 0

    fun update(transform: (OpenRungStatus) -> OpenRungStatus) {
        mutable.value = transform(mutable.value)
    }

    fun reset() {
        mutable.value = OpenRungStatus()
    }
}

