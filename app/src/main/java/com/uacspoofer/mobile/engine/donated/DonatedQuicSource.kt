package com.uacspoofer.mobile.engine.donated

import android.content.Context
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.chain.CoreInputStore
import com.uacspoofer.mobile.engine.chain.legs.SingBoxCandidate

/** What the Hysteria2/TUIC engine may try: nothing until the warning was accepted, then the user's links. */
internal object DonatedQuicSource {
    fun accepted(context: Context): Boolean =
        CoreInputStore.get(context).of(EngineMode.DONATED_QUIC).field(DonatedQuic.FIELD_ACCEPTED) == "1"

    fun candidates(context: Context): List<SingBoxCandidate> {
        if (!accepted(context)) return emptyList()
        return DonatedQuic.candidates(CoreInputStore.get(context).of(EngineMode.DONATED_QUIC).items)
    }
}
