package com.uacspoofer.mobile.engine.sstp

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SstpPhase { IDLE, CONNECTING, CONNECTED, FAILED }

@Immutable
data class SstpStatus(
    val phase: SstpPhase = SstpPhase.IDLE,
    val detail: String = "",
    val serverLabel: String = "",
    val latencyMs: Long? = null,
)

object SstpStatusStore {
    private val mutable = MutableStateFlow(SstpStatus())
    val status: StateFlow<SstpStatus> = mutable.asStateFlow()

    @Volatile var socksPort: Int = 0

    fun update(transform: (SstpStatus) -> SstpStatus) {
        mutable.value = transform(mutable.value)
    }

    fun reset() {
        mutable.value = SstpStatus()
    }
}

