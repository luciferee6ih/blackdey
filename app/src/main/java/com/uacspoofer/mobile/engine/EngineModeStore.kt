package com.uacspoofer.mobile.engine

import android.content.Context
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.engine.tor.TorStatusStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class EngineModeStore private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mutableMode = MutableStateFlow(loadInitialMode())
    val mode: StateFlow<EngineMode> = mutableMode.asStateFlow()

    private fun loadInitialMode(): EngineMode {
        val raw = prefs.getString(KEY_MODE, null)
        val stored = EngineMode.fromStored(raw)
        val introApplied = prefs.getBoolean(EngineDirectIntro.FLAG_KEY, false)
        val resolved = EngineDirectIntro.resolve(stored, introApplied)
        // A choice saved under an engine's old id (uac_pow, uac_direct) is rewritten under its id now.
        if (EngineMode.isLegacyId(raw) && introApplied && resolved == stored) {
            prefs.edit().putString(KEY_MODE, resolved.id).commit()
        }
        if (!introApplied || resolved != stored) {
            prefs.edit()
                .putString(KEY_MODE, resolved.id)
                .putBoolean(EngineDirectIntro.FLAG_KEY, true)
                .commit()
            if (!resolved.isTor) TorStatusStore.reset()
            if (!resolved.isPow) com.uacspoofer.mobile.engine.pow.PowStatusStore.reset()
            if (!resolved.isDirect) com.uacspoofer.mobile.engine.direct.DirectStatusStore.reset()
        }
        return resolved
    }

    fun snapshot(): EngineMode = mutableMode.value

    @Synchronized
    fun setMode(mode: EngineMode): EngineModeChangeResult {
        if (mode == mutableMode.value) return EngineModeChangeResult.APPLIED
        if (!canChangeEngineMode(ConnectionStateStore.state.value)) {
            return EngineModeChangeResult.BLOCKED_WHILE_ACTIVE
        }
        prefs.edit().putString(KEY_MODE, mode.id).apply()
        mutableMode.value = mode
        if (!mode.isTor) TorStatusStore.reset()
        if (!mode.isPow) com.uacspoofer.mobile.engine.pow.PowStatusStore.reset()
        if (!mode.isDirect) com.uacspoofer.mobile.engine.direct.DirectStatusStore.reset()
        return EngineModeChangeResult.APPLIED
    }

    /**
     * Used only by Auto between attempts, when the service is stopped but the UI still shows
     * the attempt as connecting. Same side effects as [setMode] without the state check.
     */
    @Synchronized
    fun setModeForAuto(mode: EngineMode) {
        if (mode == mutableMode.value) return
        prefs.edit().putString(KEY_MODE, mode.id).apply()
        mutableMode.value = mode
        if (!mode.isTor) TorStatusStore.reset()
        if (!mode.isPow) com.uacspoofer.mobile.engine.pow.PowStatusStore.reset()
        if (!mode.isDirect) com.uacspoofer.mobile.engine.direct.DirectStatusStore.reset()
    }

    companion object {
        private const val PREFS = "connection_engine_v1"
        private const val KEY_MODE = "engine_mode"

        @Volatile private var instance: EngineModeStore? = null

        fun get(context: Context): EngineModeStore = instance ?: synchronized(this) {
            instance ?: EngineModeStore(context.applicationContext).also { instance = it }
        }
    }
}
