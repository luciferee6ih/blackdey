package com.uacspoofer.mobile.engine.chain

import android.content.Context
import com.uacspoofer.mobile.engine.EngineMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Auto-rotate exit: the setting (off by default) and each engine's scored pool of exits
 * ([ExitPool]). Holds no secrets (keys are strategy names, bridge host names and server labels),
 * so it lives in plain app-private preferences.
 */
class ExitRotationStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val enabledFlow = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
    val enabled: StateFlow<Boolean> = enabledFlow.asStateFlow()

    fun isEnabled(): Boolean = enabledFlow.value

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        enabledFlow.value = value
    }

    fun pool(mode: EngineMode): ExitPool = ExitPool.decode(prefs.getString(POOL + mode.id, null))

    @Synchronized
    fun update(mode: EngineMode, transform: (ExitPool) -> ExitPool) {
        prefs.edit().putString(POOL + mode.id, transform(pool(mode)).encode()).apply()
    }

    companion object {
        private const val PREFS = "exit_rotation_v1"
        private const val KEY_ENABLED = "enabled"
        private const val POOL = "pool_"

        @Volatile private var instance: ExitRotationStore? = null

        fun get(context: Context): ExitRotationStore = instance ?: synchronized(this) {
            instance ?: ExitRotationStore(context.applicationContext).also { instance = it }
        }
    }
}
