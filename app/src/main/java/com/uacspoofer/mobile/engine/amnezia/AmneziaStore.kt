package com.uacspoofer.mobile.engine.amnezia

import android.content.Context
import androidx.compose.runtime.Immutable
import com.uacspoofer.mobile.engine.wireguard.SecretFile
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Last real check of a config: a request through the tunnel, then the exit country. A config
 * whose exit is in Iran ([badExit]) is skipped by «automatic» until the user picks it again.
 */
@Immutable
data class AmneziaResult(
    val ok: Boolean,
    val latencyMs: Long?,
    val atMs: Long,
    val error: String = "",
    val exitCountry: String = "",
    val badExit: Boolean = false,
)

@Immutable
data class AmneziaLibrary(
    val configs: List<AmneziaConfig> = emptyList(),
    /** Selected config id, or null for «automatic» (the best measured one first). */
    val selectedId: String? = null,
    val results: Map<String, AmneziaResult> = emptyMap(),
    /** Junk datagrams in front of configs that have no AmneziaWG settings of their own. */
    val junkForPlain: Boolean = true,
    val storageError: Boolean = false,
    /**
     * The configs shipped with the app ([AmneziaPool]): read from the APK, never written to the
     * encrypted store. «Automatic» tries them after the user's own configs.
     */
    val pool: List<AmneziaConfig> = emptyList(),
) {
    val selected: AmneziaConfig? get() = configs.firstOrNull { it.id == selectedId }

    /** Nothing to run at all: no config of the user's and no built-in pool. */
    val isEmpty: Boolean get() = configs.isEmpty() && pool.isEmpty()
}

/**
 * The user's AmneziaWG configs, encrypted at rest (they carry private keys), beside the built-in
 * pool ([AmneziaPool]). Results of both are kept here, so a pool config that failed or came out in
 * Iran stays at the end of «automatic» across restarts.
 */
class AmneziaStore private constructor(context: Context) {
    private val secret = SecretFile(context, "amnezia-configs.bin", KEY_ALIAS)
    private val poolConfigs = AmneziaPool.load(context)
    private val mutable = MutableStateFlow(load().let { lib -> lib.copy(pool = poolConfigs, results = pruned(lib.results)) })
    val library: StateFlow<AmneziaLibrary> = mutable.asStateFlow()

    fun snapshot(): AmneziaLibrary = mutable.value

    /** Imports text the user handed over; returns what was added. */
    fun importText(text: String, nameHint: String? = null): List<AmneziaConfig> =
        AmneziaConfigParser.parseAll(text, nameHint).also(::add)

    fun importZip(bytes: ByteArray): List<AmneziaConfig> = AmneziaConfigParser.parseZip(bytes).also(::add)

    @Synchronized
    fun add(items: List<AmneziaConfig>) = change { lib ->
        // The same server + key is one config: keep the old id (and its results).
        val byKey = lib.configs.associateBy(::identity)
        val merged = lib.configs.toMutableList()
        items.forEach { c ->
            val old = byKey[identity(c)]
            if (old != null) merged[merged.indexOf(old)] = c.copy(id = old.id, addedAt = old.addedAt) else merged += c
        }
        lib.copy(configs = merged.take(AmneziaConfigParser.MAX_CONFIGS))
    }

    @Synchronized
    fun delete(ids: Set<String>) = change { lib ->
        lib.copy(
            configs = lib.configs.filterNot { it.id in ids },
            selectedId = lib.selectedId?.takeUnless { it in ids },
            results = lib.results - ids,
        )
    }

    /** Picking a config clears its bad-exit mark: the user asked for exactly this one. */
    @Synchronized
    fun select(id: String?) = change { lib ->
        val valid = id?.takeIf { i -> lib.configs.any { it.id == i } }
        val results = valid?.let { v -> lib.results[v]?.let { r -> lib.results + (v to r.copy(badExit = false)) } } ?: lib.results
        lib.copy(selectedId = valid, results = results)
    }

    @Synchronized
    fun setJunkForPlain(on: Boolean) = change { it.copy(junkForPlain = on) }

    @Synchronized
    fun recordResult(id: String, result: AmneziaResult) = change { lib -> lib.copy(results = lib.results + (id to result)) }

    private fun identity(c: AmneziaConfig) = "${c.endpoint}|${c.publicKey}|${c.privateKey.hashCode()}"

    private inline fun change(block: (AmneziaLibrary) -> AmneziaLibrary) {
        val current = mutable.value
        if (current.storageError) throw IllegalStateException("فضای امن کانفیگ‌های Amnezia در دسترس نیست")
        val next = block(current)
        secret.write(encode(next))
        mutable.value = next
    }

    private fun load(): AmneziaLibrary = runCatching {
        decode(secret.read() ?: return AmneziaLibrary())
    }.getOrElse {
        AppLogRepository.warning(LogSource.SERVICE, "[AMNEZIA] config store unreadable", it)
        AmneziaLibrary(storageError = true)
    }

    /** Forget everything (also clears the storage error after a Keystore reset). */
    @Synchronized
    fun wipe() {
        secret.delete()
        mutable.value = AmneziaLibrary(pool = poolConfigs)
    }

    /** Results of pool configs no longer shipped (an app update dropped them) are forgotten. */
    private fun pruned(results: Map<String, AmneziaResult>): Map<String, AmneziaResult> {
        val shipped = poolConfigs.mapTo(HashSet()) { it.id }
        return results.filterKeys { !AmneziaPool.isPool(it) || it in shipped }
    }

    companion object {
        private const val KEY_ALIAS = "simorgh_amnezia_v1"

        @Volatile private var instance: AmneziaStore? = null

        fun get(context: Context): AmneziaStore = instance ?: synchronized(this) {
            instance ?: AmneziaStore(context.applicationContext).also { instance = it }
        }

        internal fun encode(lib: AmneziaLibrary): String {
            val arr = JSONArray()
            lib.configs.forEach { c ->
                arr.put(
                    JSONObject().put("id", c.id).put("name", c.name).put("priv", c.privateKey)
                        .put("addr", JSONArray(c.addresses)).put("dns", JSONArray(c.dns)).put("mtu", c.mtu ?: 0)
                        .put("jc", c.jc ?: -1).put("jmin", c.jmin ?: -1).put("jmax", c.jmax ?: -1)
                        .put("s", JSONArray(c.s.map { it ?: JSONObject.NULL }))
                        .put("h", JSONArray(c.h.map { it ?: JSONObject.NULL }))
                        .put("i", JSONArray(c.i.map { it ?: JSONObject.NULL }))
                        .put("pub", c.publicKey).put("psk", c.presharedKey ?: "")
                        .put("host", c.endpointHost).put("port", c.endpointPort).put("ka", c.keepalive ?: -1)
                        .put("cc", c.countryCode ?: "").put("at", c.addedAt),
                )
            }
            val res = JSONObject()
            lib.results.forEach { (k, r) ->
                res.put(
                    k,
                    JSONObject().put("ok", r.ok).put("ms", r.latencyMs ?: -1).put("at", r.atMs).put("err", r.error)
                        .put("exit", r.exitCountry).put("bad", r.badExit),
                )
            }
            return JSONObject().put("v", 1).put("configs", arr).put("selected", lib.selectedId ?: "")
                .put("junkForPlain", lib.junkForPlain).put("results", res).toString()
        }

        internal fun decode(raw: String): AmneziaLibrary {
            val root = JSONObject(raw)
            fun strings(a: JSONArray?) = a?.let { (0 until it.length()).map { i -> it.optString(i) } }.orEmpty()
            fun nullableStrings(a: JSONArray?, n: Int) = (0 until n).map { i ->
                a?.takeIf { i < it.length() && !it.isNull(i) }?.optString(i)?.takeIf { it.isNotBlank() }
            }
            fun nullableInts(a: JSONArray?, n: Int) = (0 until n).map { i ->
                a?.takeIf { i < it.length() && !it.isNull(i) }?.optInt(i)
            }
            fun JSONObject.optNullableInt(key: String) = optInt(key, -1).takeIf { it >= 0 }
            val configs = root.optJSONArray("configs")?.let { arr ->
                (0 until arr.length()).mapNotNull { n ->
                    val o = arr.optJSONObject(n) ?: return@mapNotNull null
                    runCatching {
                        AmneziaConfig(
                            id = o.getString("id"), name = o.optString("name"), privateKey = o.getString("priv"),
                            addresses = strings(o.optJSONArray("addr")), dns = strings(o.optJSONArray("dns")),
                            mtu = o.optInt("mtu", 0).takeIf { it > 0 },
                            jc = o.optNullableInt("jc"), jmin = o.optNullableInt("jmin"), jmax = o.optNullableInt("jmax"),
                            s = nullableInts(o.optJSONArray("s"), 4),
                            h = nullableStrings(o.optJSONArray("h"), 4),
                            i = nullableStrings(o.optJSONArray("i"), 5),
                            publicKey = o.getString("pub"), presharedKey = o.optString("psk").takeIf { it.isNotBlank() },
                            endpointHost = o.getString("host"), endpointPort = o.getInt("port"),
                            keepalive = o.optNullableInt("ka"),
                            countryCode = o.optString("cc").takeIf { it.length == 2 }, addedAt = o.optLong("at"),
                        )
                    }.getOrNull()
                }
            }.orEmpty()
            val results = buildMap {
                val r = root.optJSONObject("results") ?: JSONObject()
                r.keys().forEach { k ->
                    val o = r.optJSONObject(k) ?: return@forEach
                    put(
                        k,
                        AmneziaResult(
                            o.optBoolean("ok"), o.optLong("ms", -1).takeIf { it >= 0 }, o.optLong("at"), o.optString("err"),
                            o.optString("exit"), o.optBoolean("bad"),
                        ),
                    )
                }
            }
            return AmneziaLibrary(
                configs = configs,
                selectedId = root.optString("selected").takeIf { id -> configs.any { it.id == id } },
                results = results,
                junkForPlain = root.optBoolean("junkForPlain", true),
            )
        }
    }
}
