package com.uacspoofer.mobile.engine.outline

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
 * Last real check of a key: a request through the tunnel, then the exit country. A key whose
 * exit is in Iran ([badExit]) is skipped by «automatic» until the user picks it again.
 */
@Immutable
data class OutlineResult(
    val ok: Boolean,
    val latencyMs: Long?,
    val atMs: Long,
    val error: String = "",
    val exitCountry: String = "",
    val badExit: Boolean = false,
)

@Immutable
data class OutlineLibrary(
    val keys: List<OutlineKey> = emptyList(),
    /** Selected key id, or null for «automatic» (the best measured one first). */
    val selectedId: String? = null,
    val results: Map<String, OutlineResult> = emptyMap(),
    val storageError: Boolean = false,
    /**
     * The keys shipped with the app or refreshed from Shadowmere ([OutlinePool]): never written
     * to the encrypted store. «Automatic» tries them after the user's own keys.
     */
    val pool: List<OutlineKey> = emptyList(),
) {
    val selected: OutlineKey? get() = keys.firstOrNull { it.id == selectedId }

    /** Nothing to run at all: no key of the user's and no built-in pool. */
    val isEmpty: Boolean get() = keys.isEmpty() && pool.isEmpty()
}

/**
 * The user's Outline access keys, encrypted at rest (they carry the server secrets), beside the
 * built-in pool ([OutlinePool]). Results of both are kept here, so a pool key that failed or came
 * out in Iran stays at the end of «automatic» across restarts.
 */
class OutlineStore private constructor(context: Context) {
    private val secret = SecretFile(context, "outline-keys.bin", KEY_ALIAS)
    @Volatile private var poolKeys: List<OutlineKey> = OutlinePool.load(context).keys
    private val mutable = MutableStateFlow(load().let { lib -> lib.copy(pool = poolKeys, results = pruned(lib.results, poolKeys)) })
    val library: StateFlow<OutlineLibrary> = mutable.asStateFlow()

    fun snapshot(): OutlineLibrary = mutable.value

    /**
     * Imports text the user handed over; returns what was added. Dynamic (`ssconf://`) keys are
     * fetched here, so call it off the main thread. A dynamic key that does not answer is not
     * added, and its reason is thrown when nothing else in the text was usable.
     */
    fun importText(text: String, nameHint: String? = null): List<OutlineKey> {
        val parsed = OutlineKeyParser.parseAll(text, nameHint)
        val out = parsed.keys.toMutableList()
        var firstError: Throwable? = null
        parsed.dynamic.forEach { (url, name) ->
            runCatching { OutlineDynamicKey.fetch(url, name) }
                .onSuccess { out += it }
                .onFailure { firstError = firstError ?: it }
        }
        if (out.isEmpty()) throw firstError ?: OutlineParseException("هیچ کلید Outline پیدا نشد")
        add(out)
        return out
    }

    @Synchronized
    fun add(items: List<OutlineKey>) = change { lib ->
        // The same server + secret (or the same dynamic address) is one key: keep the old id and results.
        val byId = lib.keys.associateBy { it.id }
        val merged = lib.keys.toMutableList()
        items.forEach { k ->
            val old = byId[k.id]
            if (old != null) merged[merged.indexOf(old)] = k.copy(addedAt = old.addedAt) else merged += k
        }
        lib.copy(keys = merged.take(OutlineKeyParser.MAX_KEYS))
    }

    /** A dynamic key fetched again: same row, new server; its old results no longer apply. */
    @Synchronized
    fun replace(key: OutlineKey) = change { lib ->
        val old = lib.keys.firstOrNull { it.id == key.id } ?: return@change lib
        val moved = old.endpoint != key.endpoint || old.secret != key.secret || old.method != key.method
        lib.copy(
            keys = lib.keys.map { if (it.id == key.id) key.copy(addedAt = old.addedAt) else it },
            results = if (moved) lib.results - key.id else lib.results,
        )
    }

    @Synchronized
    fun delete(ids: Set<String>) = change { lib ->
        lib.copy(
            keys = lib.keys.filterNot { it.id in ids },
            selectedId = lib.selectedId?.takeUnless { it in ids },
            results = lib.results - ids,
        )
    }

    /** Picking a key clears its bad-exit mark: the user asked for exactly this one. */
    @Synchronized
    fun select(id: String?) = change { lib ->
        val valid = id?.takeIf { i -> lib.keys.any { it.id == i } }
        val results = valid?.let { v -> lib.results[v]?.let { r -> lib.results + (v to r.copy(badExit = false)) } } ?: lib.results
        lib.copy(selectedId = valid, results = results)
    }

    /**
     * A refreshed pool ([OutlinePoolRefresh]). Only the in-memory library changes: the pool lives
     * in its own file, and results of keys no longer listed are dropped the next time the store
     * is written.
     */
    @Synchronized
    fun setPool(keys: List<OutlineKey>) {
        poolKeys = keys
        val current = mutable.value
        mutable.value = current.copy(pool = keys, results = pruned(current.results, keys))
    }

    @Synchronized
    fun recordResult(id: String, result: OutlineResult) = change { lib -> lib.copy(results = lib.results + (id to result)) }

    private inline fun change(block: (OutlineLibrary) -> OutlineLibrary) {
        val current = mutable.value
        if (current.storageError) throw IllegalStateException("فضای امن کلیدهای Outline در دسترس نیست")
        val next = block(current)
        if (next == current) return
        secret.write(encode(next))
        mutable.value = next
    }

    private fun load(): OutlineLibrary = runCatching {
        decode(secret.read() ?: return OutlineLibrary())
    }.getOrElse {
        AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] key store unreadable", it)
        OutlineLibrary(storageError = true)
    }

    /** Forget everything (also clears the storage error after a Keystore reset). */
    @Synchronized
    fun wipe() {
        secret.delete()
        mutable.value = OutlineLibrary(pool = poolKeys)
    }

    /** Results of pool keys no longer in the pool (a refresh or an app update dropped them) are forgotten. */
    private fun pruned(results: Map<String, OutlineResult>, pool: List<OutlineKey>): Map<String, OutlineResult> {
        val listed = pool.mapTo(HashSet()) { it.id }
        return results.filterKeys { !OutlinePool.isPool(it) || it in listed }
    }

    companion object {
        private const val KEY_ALIAS = "simorgh_outline_v1"

        @Volatile private var instance: OutlineStore? = null

        fun get(context: Context): OutlineStore = instance ?: synchronized(this) {
            instance ?: OutlineStore(context.applicationContext).also { instance = it }
        }

        internal fun encode(lib: OutlineLibrary): String {
            val arr = JSONArray()
            lib.keys.forEach { k ->
                arr.put(
                    JSONObject().put("id", k.id).put("name", k.name).put("host", k.host).put("port", k.port)
                        .put("method", k.method).put("secret", k.secret)
                        // The prefix is raw bytes: kept as base64 so no JSON escaping can change it.
                        .put("prefix", k.prefixBytes()?.let { com.uacspoofer.mobile.profiles.Base64Codec.encode(it) } ?: "")
                        .put("dyn", k.dynamicUrl ?: "").put("cc", k.countryCode ?: "").put("at", k.addedAt),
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
            return JSONObject().put("v", 1).put("keys", arr).put("selected", lib.selectedId ?: "").put("results", res).toString()
        }

        internal fun decode(raw: String): OutlineLibrary {
            val root = JSONObject(raw)
            val keys = root.optJSONArray("keys")?.let { arr ->
                (0 until arr.length()).mapNotNull { n ->
                    val o = arr.optJSONObject(n) ?: return@mapNotNull null
                    runCatching {
                        val prefix = o.optString("prefix").takeIf { it.isNotEmpty() }?.let { b ->
                            com.uacspoofer.mobile.profiles.Base64Codec.decode(b).let { bytes -> String(CharArray(bytes.size) { (bytes[it].toInt() and 0xFF).toChar() }) }
                        }
                        OutlineKey(
                            id = o.getString("id"), name = o.optString("name"), host = o.getString("host"), port = o.getInt("port"),
                            method = o.getString("method"), secret = o.getString("secret"), prefix = prefix,
                            dynamicUrl = o.optString("dyn").takeIf { it.isNotBlank() },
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
                        OutlineResult(
                            o.optBoolean("ok"), o.optLong("ms", -1).takeIf { it >= 0 }, o.optLong("at"), o.optString("err"),
                            o.optString("exit"), o.optBoolean("bad"),
                        ),
                    )
                }
            }
            return OutlineLibrary(
                keys = keys,
                selectedId = root.optString("selected").takeIf { id -> keys.any { it.id == id } },
                results = results,
            )
        }
    }
}
