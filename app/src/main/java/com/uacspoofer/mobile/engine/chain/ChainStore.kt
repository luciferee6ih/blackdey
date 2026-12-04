package com.uacspoofer.mobile.engine.chain

import android.content.Context
import com.uacspoofer.mobile.engine.EngineMode

/**
 * Per chain engine: which inner attempts came out in Iran lately and which one last worked
 * ([ChainMemory]). Holds no secrets (attempt keys are Psiphon strategy names and public bridge
 * host names), so it lives in plain app-private preferences.
 */
class ChainStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun memory(mode: EngineMode): ChainMemory = ChainMemory.decode(prefs.getString(mode.id, null))

    @Synchronized
    fun record(mode: EngineMode, key: String, result: ChainAttemptResult, nowMs: Long = System.currentTimeMillis()) {
        val now = memory(mode)
        val next = when {
            result.ok -> now.markGood(key, nowMs)
            result.badExit -> now.markBad(key, nowMs)
            else -> return
        }
        prefs.edit().putString(mode.id, next.encode()).apply()
    }

    fun forget(mode: EngineMode) {
        prefs.edit().remove(mode.id).apply()
    }

    companion object {
        private const val PREFS = "chain_engines_v1"

        @Volatile private var instance: ChainStore? = null

        fun get(context: Context): ChainStore = instance ?: synchronized(this) {
            instance ?: ChainStore(context.applicationContext).also { instance = it }
        }
    }
}
