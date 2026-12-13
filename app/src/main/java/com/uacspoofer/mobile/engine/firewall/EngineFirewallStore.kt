package com.uacspoofer.mobile.engine.firewall

import android.content.Context
import com.uacspoofer.mobile.engine.pow.MasqueOverrideRuntime
import com.uacspoofer.mobile.engine.pow.MasqueOverrides
import com.uacspoofer.mobile.engine.pow.PowEngineStore
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manual firewall settings of every engine but MASQUE, one `key=value` text per engine (the
 * [MasqueOverrides] format) in their own preference file. MASQUE stays in the WARP settings,
 * read and written through [PowEngineStore] exactly as before.
 */
class EngineFirewallStore private constructor(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(readAll())
    val all: StateFlow<Map<FirewallEngine, FirewallOverrides>> = mutable.asStateFlow()

    fun get(engine: FirewallEngine): FirewallOverrides =
        if (engine == FirewallEngine.MASQUE) PowEngineStore.get(app).snapshot().validated().masqueOverrides
        else mutable.value[engine] ?: MasqueOverrides.DEFAULT

    fun save(engine: FirewallEngine, overrides: FirewallOverrides) {
        val valid = overrides.validated()
        if (engine == FirewallEngine.MASQUE) {
            val pow = PowEngineStore.get(app)
            pow.save(pow.snapshot().copy(masqueOverrides = valid))
            return
        }
        prefs.edit().apply {
            if (valid == MasqueOverrides.DEFAULT) remove(engine.prefKey) else putString(engine.prefKey, valid.encode())
        }.apply()
        mutable.value = mutable.value + (engine to valid)
    }

    private fun readAll(): Map<FirewallEngine, FirewallOverrides> =
        FirewallEngine.entries.filter { it != FirewallEngine.MASQUE }
            .associateWith { MasqueOverrides.decode(prefs.getString(it.prefKey, null)) }

    companion object {
        private const val PREFS = "engine_firewall_overrides"

        @Volatile private var instance: EngineFirewallStore? = null

        fun get(context: Context): EngineFirewallStore =
            instance ?: synchronized(this) { instance ?: EngineFirewallStore(context).also { instance = it } }
    }
}

/** Reads the setting at connect time, logs one `[FW]` line, and hands each engine its edit. */
object EngineFirewallRuntime {
    /** The override for [engine] now, or null (nothing set: the engine runs as before). */
    fun applied(context: Context, engine: FirewallEngine, log: ((String) -> Unit)? = null): FirewallApplied? {
        val overrides = runCatching { EngineFirewallStore.get(context).get(engine) }.getOrNull() ?: return null
        val a = ManualFirewall.applied(engine, overrides) { MasqueOverrideRuntime.detectOperator(context) } ?: return null
        val line = a.logLine()
        if (log != null) log(line) else AppLogRepository.info(LogSource.SERVICE, line)
        return a
    }

    /** sing-box outbound for Hysteria2/TUIC and Lantern; unchanged when nothing is set. */
    fun singBoxOutbound(context: Context, engine: FirewallEngine, outbound: org.json.JSONObject, log: (String) -> Unit): org.json.JSONObject {
        val a = applied(context, engine, log) ?: return outbound
        return ManualFirewallInject.singBoxOutbound(outbound, a)
    }
}
