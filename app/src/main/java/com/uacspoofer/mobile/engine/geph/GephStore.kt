package com.uacspoofer.mobile.engine.geph

import android.content.Context
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

@Immutable
data class GephSettings(
    /** "" = automatic: fastest per-network/measured country, else Geph's own choice. */
    val countryCode: String = "",
    val city: String = "",
    /** Race a direct connection to the exit against the bridges (Geph's fastest path). */
    val allowDirect: Boolean = true,
    /** Geph + Direct split: bypass `.ir` and Iranian destinations directly via DomesticDirect. */
    val directSplit: Boolean = true,
    /**
     * Option to route Geph's own traffic through Direct engine's local SOCKS as upstream.
     * TODO(direct-upstream): inactive until `geph5-client` supports an upstream proxy field.
     */
    val directUpstream: Boolean = false,
)

/** Geph's settings, measured pings per exit country, per-network exit memory, and last exit list. */
class GephStore private constructor(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(read())
    val settings: StateFlow<GephSettings> = mutable.asStateFlow()
    private val mutablePings = MutableStateFlow(readPings())
    val pings: StateFlow<Map<String, GephPing>> = mutablePings.asStateFlow()
    private val mutableNetworkExits = MutableStateFlow(readNetworkExits())
    val networkExits: StateFlow<Map<String, Map<String, GephNetworkExitEntry>>> = mutableNetworkExits.asStateFlow()
    private val mutableExits = MutableStateFlow(readExits())
    val exits: StateFlow<List<GephExit>> = mutableExits.asStateFlow()

    fun snapshot(): GephSettings = mutable.value

    @Synchronized
    fun update(transform: (GephSettings) -> GephSettings) {
        val next = transform(mutable.value).let {
            it.copy(
                countryCode = it.countryCode.trim().uppercase().takeIf { c -> c.length == 2 }.orEmpty(),
                city = if (it.countryCode.isBlank()) "" else it.city.trim(),
            )
        }
        mutable.value = next
        prefs.edit()
            .putString(KEY_COUNTRY, next.countryCode)
            .putString(KEY_CITY, next.city)
            .putBoolean(KEY_DIRECT, next.allowDirect)
            .putBoolean(KEY_DIRECT_SPLIT, next.directSplit)
            .putBoolean(KEY_DIRECT_UPSTREAM, next.directUpstream)
            .apply()
    }

    @Synchronized
    fun recordPing(country: String, ok: Boolean, ms: Long?) {
        val code = country.trim().uppercase().takeIf { it.length == 2 } ?: return
        val next = mutablePings.value + (code to GephPing(ok, ms, System.currentTimeMillis()))
        mutablePings.value = next
        val json = JSONObject()
        next.forEach { (k, p) -> json.put(k, JSONObject().put("ok", p.ok).put("ms", p.ms ?: -1L).put("at", p.atMs)) }
        prefs.edit().putString(KEY_PINGS, json.toString()).apply()
    }

    @Synchronized
    fun recordNetworkExit(
        networkKey: String,
        country: String,
        city: String = "",
        ok: Boolean,
        ms: Long?,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val next = GephExitMemory.record(
            memory = mutableNetworkExits.value,
            networkKey = networkKey,
            country = country,
            city = city,
            ok = ok,
            ms = ms,
            nowMs = nowMs,
        )
        mutableNetworkExits.value = next
        val root = JSONObject()
        next.forEach { (net, entries) ->
            val netObj = JSONObject()
            entries.forEach { (code, e) ->
                netObj.put(
                    code,
                    JSONObject()
                        .put("city", e.city)
                        .put("ok", e.ok)
                        .put("ms", e.ms ?: -1L)
                        .put("at", e.atMs),
                )
            }
            root.put(net, netObj)
        }
        prefs.edit().putString(KEY_NET_EXITS, root.toString()).apply()
    }

    /** Keeps the network's exit list so the picker has something to show at once. */
    @Synchronized
    fun saveNetStatus(netStatus: JSONObject) {
        val list = GephExits.parse(netStatus)
        if (list.isEmpty()) return
        runCatching { exitsFile().writeText(netStatus.toString()) }
        mutableExits.value = list
    }

    private fun exitsFile() = File(File(app.noBackupFilesDir, "geph").apply { mkdirs() }, "exits.json")

    private fun read() = GephSettings(
        countryCode = prefs.getString(KEY_COUNTRY, "").orEmpty(),
        city = prefs.getString(KEY_CITY, "").orEmpty(),
        allowDirect = prefs.getBoolean(KEY_DIRECT, true),
        directSplit = prefs.getBoolean(KEY_DIRECT_SPLIT, true),
        directUpstream = prefs.getBoolean(KEY_DIRECT_UPSTREAM, false),
    )

    private fun readPings(): Map<String, GephPing> = runCatching {
        val o = JSONObject(prefs.getString(KEY_PINGS, "{}") ?: "{}")
        buildMap {
            o.keys().forEach { k ->
                val p = o.optJSONObject(k) ?: return@forEach
                put(k, GephPing(p.optBoolean("ok"), p.optLong("ms", -1L).takeIf { it >= 0 }, p.optLong("at")))
            }
        }
    }.getOrDefault(emptyMap())

    private fun readNetworkExits(): Map<String, Map<String, GephNetworkExitEntry>> = runCatching {
        val nowMs = System.currentTimeMillis()
        val root = JSONObject(prefs.getString(KEY_NET_EXITS, "{}") ?: "{}")
        buildMap {
            root.keys().forEach { net ->
                val netObj = root.optJSONObject(net) ?: return@forEach
                val entries = buildMap {
                    netObj.keys().forEach { code ->
                        val item = netObj.optJSONObject(code) ?: return@forEach
                        val atMs = item.optLong("at", 0L)
                        if (nowMs - atMs !in 0L..GephExitPlanner.EXIT_MEMORY_TTL_MS) return@forEach
                        val ok = item.optBoolean("ok", false)
                        val ms = item.optLong("ms", -1L).takeIf { it >= 0L }
                        put(
                            code,
                            GephNetworkExitEntry(
                                country = code,
                                city = item.optString("city", ""),
                                ok = ok && ms != null,
                                ms = if (ok) ms else null,
                                atMs = atMs,
                            ),
                        )
                    }
                }
                if (entries.isNotEmpty()) put(net, entries)
            }
        }
    }.getOrDefault(emptyMap())

    private fun readExits(): List<GephExit> =
        runCatching { GephExits.parse(JSONObject(exitsFile().readText())) }.getOrDefault(emptyList())

    companion object {
        private const val PREFS = "blackdey_geph_v1"
        private const val KEY_COUNTRY = "country"
        private const val KEY_CITY = "city"
        private const val KEY_DIRECT = "allow_direct"
        private const val KEY_DIRECT_SPLIT = "direct_split"
        private const val KEY_DIRECT_UPSTREAM = "direct_upstream"
        private const val KEY_PINGS = "pings"
        private const val KEY_NET_EXITS = "network_exits"

        @Volatile private var instance: GephStore? = null

        fun get(context: Context): GephStore = instance ?: synchronized(this) {
            instance ?: GephStore(context.applicationContext).also { instance = it }
        }
    }
}

enum class GephPhase { IDLE, ACCOUNT, CONNECTING, CONNECTED, FAILED }

@Immutable
data class GephStatus(
    val phase: GephPhase = GephPhase.IDLE,
    val detail: String = "",
    val countryCode: String = "",
    val latencyMs: Long? = null,
    /** 0..100 while the free account's puzzle runs. */
    val progress: Int = 0,
)

object GephStatusStore {
    private val mutable = MutableStateFlow(GephStatus())
    val status: StateFlow<GephStatus> = mutable.asStateFlow()

    /** Loopback SOCKS the TUN relay and the ping chip use (0 when none). */
    @Volatile var socksPort: Int = 0

    fun update(transform: (GephStatus) -> GephStatus) { mutable.value = transform(mutable.value) }
    fun reset() { mutable.value = GephStatus() }
}
