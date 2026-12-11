package com.uacspoofer.mobile.simorgh.auto

import android.content.Context
import androidx.compose.runtime.Immutable
import com.uacspoofer.mobile.engine.EngineMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Last real outcome of an engine on this device: a live tunnel ping or a failure. */
@Immutable
data class EngineResult(val ok: Boolean, val latencyMs: Long?, val atMs: Long)

@Immutable
data class AutoEngineSettings(
    val enabled: Boolean = false,
    /** Fallback order, first tried first. Always holds every shipped engine exactly once. */
    val order: List<EngineMode> = DEFAULT_ORDER,
    /** Engines Auto may try. */
    val included: Set<EngineMode> = DEFAULT_ORDER.toSet() - EngineMode.UAC_DIRECT,
    /** Remember the engine that last connected on each network and try it first. */
    val networkMemory: Boolean = true,
    /** Reconnect when the tunnel's real URL test keeps failing. */
    val autoReconnect: Boolean = true,
    /**
     * Mid-session failover: when the running engine stops and its own reconnect does not bring
     * it back, try the next best engine for this network without asking (manual picks too).
     */
    val failover: Boolean = true,
    val results: Map<EngineMode, EngineResult> = emptyMap(),
    /** network key -> engine that last connected there. */
    val memory: Map<String, EngineMode> = emptyMap(),
    /** Smart Auto: race the raceable included engines in parallel before the in-order tries. */
    val smartRace: Boolean = false,
    /** Smart Auto: re-rank the order by each engine's success and latency on this device. */
    val learnOrder: Boolean = false,
    /** Long-run outcomes per engine, the input of [learnOrder]. */
    val stats: Map<EngineMode, EngineStats> = emptyMap(),
) {
    fun plan(networkKey: String?): List<EngineMode> {
        val ordered = if (learnOrder) SmartAutoOrder.learned(order, stats) else order
        val base = ordered.filter { it in included }
        val remembered = networkKey?.let { memory[it] }?.takeIf { networkMemory && it in included }
        return if (remembered == null) base else listOf(remembered) + (base - remembered)
    }

    companion object {
        val DEFAULT_ORDER = listOf(
            EngineMode.XRAY_CF,
            EngineMode.FOXY_FIREFOX,
            EngineMode.WIREGUARD,
            EngineMode.TOR_WEBTUNNEL,
            EngineMode.UAC_POW,
            // Geph right after Psiphon: no setup, the free account is made on first use.
            EngineMode.GEPH,
            EngineMode.UAC_DIRECT,
        )

        /**
         * Engines 11-18 are opt-in for Auto: they sit at the end of the order, off, until the user
         * includes them (most need servers or a domain the user or owner supplies).
         */
        val OPT_IN: Set<EngineMode> = setOf(
            EngineMode.WARP_PSIPHON, EngineMode.DIRECT_TOR, EngineMode.DIRECT_PSIPHON,
            EngineMode.SNOWFLAKE, EngineMode.LANTERN, EngineMode.UNBOUNDED,
            EngineMode.DONATED_QUIC, EngineMode.DNSTT, EngineMode.URNETWORK, EngineMode.DIRECT_URNETWORK,
        )
    }
}

class AutoEngineStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(read())
    val settings: StateFlow<AutoEngineSettings> = mutable.asStateFlow()

    fun snapshot(): AutoEngineSettings = mutable.value

    @Synchronized
    fun update(transform: (AutoEngineSettings) -> AutoEngineSettings) {
        val next = normalize(transform(mutable.value))
        mutable.value = next
        write(next)
    }

    fun recordResult(mode: EngineMode, ok: Boolean, latencyMs: Long?) = update {
        it.copy(
            results = it.results + (mode to EngineResult(ok, latencyMs, System.currentTimeMillis())),
            stats = it.stats + (mode to (it.stats[mode] ?: EngineStats()).record(ok, latencyMs)),
        )
    }

    fun rememberNetwork(networkKey: String, mode: EngineMode) = update {
        val trimmed = (it.memory - networkKey).entries.toList().takeLast(MAX_NETWORKS - 1)
            .associate { e -> e.key to e.value }
        it.copy(memory = trimmed + (networkKey to mode))
    }

    private fun normalize(value: AutoEngineSettings): AutoEngineSettings {
        val order = withGephAfterPsiphon(value.order.distinct())
            .let { (it + EngineMode.entries).distinct() }.filter { it in EngineMode.entries }
        return value.copy(order = order, included = value.included.intersect(EngineMode.entries.toSet()))
    }

    private fun read(): AutoEngineSettings = readRaw().let { s ->
        // Geph arrived in 1.0.4: include it once for existing users (it needs no setup).
        if (prefs.getBoolean(KEY_GEPH_MIGRATED, false) || !prefs.contains(KEY_INCLUDED)) s
        else s.copy(included = s.included + EngineMode.GEPH)
    }

    private fun readRaw(): AutoEngineSettings = runCatching {
        val order = prefs.getString(KEY_ORDER, null)?.split(',')?.mapNotNull(::modeOf)
            ?: AutoEngineSettings.DEFAULT_ORDER
        val storedIncluded = prefs.getString(KEY_INCLUDED, null)?.split(',')?.mapNotNull(::modeOf)?.toSet()
        // WireGuard arrived after the first Auto release: include it once for existing users
        // (Auto skips it while no tunnel is added, so this changes nothing until one is).
        val included = when {
            storedIncluded == null -> AutoEngineSettings().included
            !prefs.getBoolean(KEY_WG_MIGRATED, false) -> storedIncluded + EngineMode.WIREGUARD
            else -> storedIncluded
        }
        val results = buildMap {
            val json = JSONObject(prefs.getString(KEY_RESULTS, "{}") ?: "{}")
            json.keys().forEach { key ->
                val mode = modeOf(key) ?: return@forEach
                val o = json.optJSONObject(key) ?: return@forEach
                put(mode, EngineResult(o.optBoolean("ok"), o.optLong("ms", -1L).takeIf { it >= 0 }, o.optLong("at")))
            }
        }
        val memory = buildMap {
            val json = JSONObject(prefs.getString(KEY_MEMORY, "{}") ?: "{}")
            json.keys().forEach { key -> modeOf(json.optString(key))?.let { put(key, it) } }
        }
        normalize(
            AutoEngineSettings(
                enabled = prefs.getBoolean(KEY_ENABLED, false),
                order = order,
                included = included,
                networkMemory = prefs.getBoolean(KEY_NET_MEMORY, true),
                autoReconnect = prefs.getBoolean(KEY_RECONNECT, true),
                failover = prefs.getBoolean(KEY_FAILOVER, true),
                results = results,
                memory = memory,
                smartRace = prefs.getBoolean(KEY_SMART_RACE, false),
                learnOrder = prefs.getBoolean(KEY_LEARN_ORDER, false),
                stats = SmartAutoOrder.decode(prefs.getString(KEY_STATS, null)),
            ),
        )
    }.getOrDefault(AutoEngineSettings())

    private fun write(value: AutoEngineSettings) {
        val results = JSONObject()
        value.results.forEach { (mode, r) ->
            results.put(mode.id, JSONObject().put("ok", r.ok).put("ms", r.latencyMs ?: -1L).put("at", r.atMs))
        }
        val memory = JSONObject()
        value.memory.forEach { (k, v) -> memory.put(k, v.id) }
        prefs.edit()
            .putBoolean(KEY_ENABLED, value.enabled)
            .putString(KEY_ORDER, value.order.joinToString(",") { it.id })
            .putString(KEY_INCLUDED, value.included.joinToString(",") { it.id })
            .putBoolean(KEY_NET_MEMORY, value.networkMemory)
            .putBoolean(KEY_RECONNECT, value.autoReconnect)
            .putBoolean(KEY_FAILOVER, value.failover)
            .putString(KEY_RESULTS, results.toString())
            .putString(KEY_MEMORY, memory.toString())
            .putBoolean(KEY_SMART_RACE, value.smartRace)
            .putBoolean(KEY_LEARN_ORDER, value.learnOrder)
            .putString(KEY_STATS, SmartAutoOrder.encode(value.stats))
            .putBoolean(KEY_WG_MIGRATED, true)
            .putBoolean(KEY_GEPH_MIGRATED, true)
            .apply()
    }

    companion object {
        private const val PREFS = "simorgh_auto_engine_v1"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_ORDER = "order"
        private const val KEY_INCLUDED = "included"
        private const val KEY_NET_MEMORY = "net_memory"
        private const val KEY_RECONNECT = "auto_reconnect"
        private const val KEY_FAILOVER = "auto_failover"
        private const val KEY_RESULTS = "results"
        private const val KEY_MEMORY = "memory"
        private const val KEY_SMART_RACE = "smart_race"
        private const val KEY_LEARN_ORDER = "learn_order"
        private const val KEY_STATS = "stats"
        private const val KEY_WG_MIGRATED = "wg_migrated"
        private const val KEY_GEPH_MIGRATED = "geph_migrated"

        /** A saved order from before Geph gets it right after Psiphon (the PoW engine), not last. */
        internal fun withGephAfterPsiphon(order: List<EngineMode>): List<EngineMode> {
            if (EngineMode.GEPH in order) return order
            val at = order.indexOf(EngineMode.UAC_POW)
            return if (at < 0) order + EngineMode.GEPH else order.take(at + 1) + EngineMode.GEPH + order.drop(at + 1)
        }
        private const val MAX_NETWORKS = 24

        private fun modeOf(id: String): EngineMode? = EngineMode.byId(id)

        @Volatile private var instance: AutoEngineStore? = null

        fun get(context: Context): AutoEngineStore = instance ?: synchronized(this) {
            instance ?: AutoEngineStore(context.applicationContext).also { instance = it }
        }
    }
}
