package com.uacspoofer.mobile.engine.chain

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Immutable
data class ChainStatus(
    val phase: ChainPhase = ChainPhase.IDLE,
    val detail: String = "",
    /** EngineMode id of the chain this status is for; empty when idle. */
    val engineId: String = "",
    /** Exit country measured through both hops (ISO code), empty until the exit check ran. */
    val countryCode: String = "",
    val latencyMs: Long? = null,
)

object ChainStatusStore {
    private val mutable = MutableStateFlow(ChainStatus())
    val status: StateFlow<ChainStatus> = mutable.asStateFlow()

    /** Entry SOCKS of the running chain (the Iran split, or the inner core); 0 when none. */
    @Volatile var socksPort: Int = 0

    fun update(transform: (ChainStatus) -> ChainStatus) { mutable.value = transform(mutable.value) }
    fun reset() { mutable.value = ChainStatus() }
}
