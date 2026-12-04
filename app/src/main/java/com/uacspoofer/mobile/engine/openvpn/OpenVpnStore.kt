package com.uacspoofer.mobile.engine.openvpn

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
 * Last real check of a profile: a request through the tunnel, then the exit country. A profile
 * whose exit is in Iran ([badExit]) goes to the end of «automatic» until the user picks it again.
 */
@Immutable
data class OpenVpnResult(
    val ok: Boolean,
    val latencyMs: Long?,
    val atMs: Long,
    val error: String = "",
    val exitCountry: String = "",
    val badExit: Boolean = false,
)

@Immutable
data class OpenVpnLibrary(
    /** The user's own imported profiles (optional; the engine runs without any). */
    val profiles: List<OpenVpnProfile> = emptyList(),
    /** Selected profile id, or null for «automatic». */
    val selectedId: String? = null,
    val results: Map<String, OpenVpnResult> = emptyMap(),
    val storageError: Boolean = false,
    /** The public VPN Gate servers ([OpenVpnGateList]); never written to the encrypted store. */
    val gate: List<OpenVpnProfile> = emptyList(),
) {
    val selected: OpenVpnProfile? get() = profiles.firstOrNull { it.id == selectedId }

    /** Nothing to run at all: no profile of the user's and no VPN Gate server. */
    val isEmpty: Boolean get() = profiles.isEmpty() && gate.isEmpty()
}

/**
 * The user's own OpenVPN profiles, encrypted at rest (they carry client keys and passwords),
 * beside the VPN Gate list ([OpenVpnGateList]). Results of both are kept here, so a server that
 * failed or came out in Iran stays at the end of «automatic» across restarts.
 */
class OpenVpnStore private constructor(private val context: Context) {
    private val secret = SecretFile(context, "openvpn-profiles.bin", KEY_ALIAS)
    private val mutable = MutableStateFlow(
        load().let { lib ->
            val gate = OpenVpnGateList.load(context)
            lib.copy(gate = gate, results = pruned(lib.results, gate))
        },
    )
    val library: StateFlow<OpenVpnLibrary> = mutable.asStateFlow()

    fun snapshot(): OpenVpnLibrary = mutable.value

    /** Imports text the user handed over; returns what was added. */
    fun importText(text: String, nameHint: String? = null): List<OpenVpnProfile> =
        OpenVpnProfileParser.parseAll(text, nameHint).also(::add)

    fun importZip(bytes: ByteArray): List<OpenVpnProfile> = OpenVpnProfileParser.parseZip(bytes).also(::add)

    @Synchronized
    fun add(items: List<OpenVpnProfile>) = change { lib ->
        // The same server + client identity is one profile: keep the old entry's added time.
        val byId = lib.profiles.associateBy { it.id }
        val merged = lib.profiles.toMutableList()
        items.forEach { p ->
            val old = byId[p.id]
            if (old != null) merged[merged.indexOf(old)] = p.copy(addedAt = old.addedAt) else merged += p
        }
        lib.copy(profiles = merged.take(OpenVpnProfileParser.MAX_PROFILES))
    }

    @Synchronized
    fun delete(ids: Set<String>) = change { lib ->
        lib.copy(
            profiles = lib.profiles.filterNot { it.id in ids },
            selectedId = lib.selectedId?.takeUnless { it in ids },
            results = lib.results - ids,
        )
    }

    /** Picking a profile clears its bad-exit mark: the user asked for exactly this one. */
    @Synchronized
    fun select(id: String?) = change { lib ->
        val valid = id?.takeIf { i -> lib.profiles.any { it.id == i } }
        val results = valid?.let { v -> lib.results[v]?.let { r -> lib.results + (v to r.copy(badExit = false)) } } ?: lib.results
        lib.copy(selectedId = valid, results = results)
    }

    @Synchronized
    fun recordResult(id: String, result: OpenVpnResult) = change { lib -> lib.copy(results = lib.results + (id to result)) }

    /** Picks up a refreshed VPN Gate list; results of servers no longer listed are dropped. */
    @Synchronized
    fun reloadGateList() {
        val gate = OpenVpnGateList.load(context)
        val current = mutable.value
        val next = current.copy(gate = gate, results = pruned(current.results, gate))
        if (!current.storageError) runCatching { secret.write(encode(next)) }
        mutable.value = next
    }

    private inline fun change(block: (OpenVpnLibrary) -> OpenVpnLibrary) {
        val current = mutable.value
        if (current.storageError) throw IllegalStateException("فضای امن پروفایل‌های OpenVPN در دسترس نیست")
        val next = block(current)
        secret.write(encode(next))
        mutable.value = next
    }

    private fun load(): OpenVpnLibrary = runCatching {
        decode(secret.read() ?: return OpenVpnLibrary())
    }.getOrElse {
        AppLogRepository.warning(LogSource.SERVICE, "[OPENVPN] profile store unreadable", it)
        OpenVpnLibrary(storageError = true)
    }

    /** Forget everything (also clears the storage error after a Keystore reset). */
    @Synchronized
    fun wipe() {
        secret.delete()
        mutable.value = OpenVpnLibrary(gate = OpenVpnGateList.load(context))
    }

    companion object {
        private const val KEY_ALIAS = "simorgh_openvpn_v1"

        @Volatile private var instance: OpenVpnStore? = null

        fun get(context: Context): OpenVpnStore = instance ?: synchronized(this) {
            instance ?: OpenVpnStore(context.applicationContext).also { instance = it }
        }

        /** Results of VPN Gate servers no longer listed are forgotten; the user's stay. */
        internal fun pruned(results: Map<String, OpenVpnResult>, gate: List<OpenVpnProfile>): Map<String, OpenVpnResult> {
            val listed = gate.mapTo(HashSet()) { it.id }
            return results.filterKeys { !OpenVpnGateList.isGate(it) || it in listed }
        }

        internal fun encode(lib: OpenVpnLibrary): String {
            val arr = JSONArray()
            lib.profiles.forEach { p ->
                arr.put(
                    JSONObject().put("id", p.id).put("name", p.name).put("host", p.remoteHost).put("port", p.port)
                        .put("proto", p.proto).put("ca", p.ca).put("cert", p.cert).put("key", p.key)
                        .put("user", p.username).put("pass", p.password).put("cipher", p.cipher).put("auth", p.auth)
                        .put("compress", p.compress).put("cc", p.countryCode ?: "").put("at", p.addedAt),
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
            return JSONObject().put("v", 1).put("profiles", arr).put("selected", lib.selectedId ?: "")
                .put("results", res).toString()
        }

        internal fun decode(raw: String): OpenVpnLibrary {
            val root = JSONObject(raw)
            val profiles = root.optJSONArray("profiles")?.let { arr ->
                (0 until arr.length()).mapNotNull { n ->
                    val o = arr.optJSONObject(n) ?: return@mapNotNull null
                    runCatching {
                        OpenVpnProfile(
                            id = o.getString("id"), name = o.optString("name"), remoteHost = o.getString("host"),
                            port = o.getInt("port"), proto = o.optString("proto", "udp"), ca = o.getString("ca"),
                            cert = o.optString("cert"), key = o.optString("key"),
                            username = o.optString("user"), password = o.optString("pass"),
                            cipher = o.optString("cipher", OpenVpnProfile.DEFAULT_CIPHER),
                            auth = o.optString("auth", OpenVpnProfile.DEFAULT_AUTH),
                            compress = o.optString("compress"),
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
                        OpenVpnResult(
                            o.optBoolean("ok"), o.optLong("ms", -1).takeIf { it >= 0 }, o.optLong("at"), o.optString("err"),
                            o.optString("exit"), o.optBoolean("bad"),
                        ),
                    )
                }
            }
            return OpenVpnLibrary(
                profiles = profiles,
                selectedId = root.optString("selected").takeIf { id -> profiles.any { it.id == id } },
                results = results,
            )
        }
    }
}
