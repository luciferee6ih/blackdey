package com.uacspoofer.mobile.engine.chain

import android.content.Context
import androidx.compose.runtime.Immutable
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.wireguard.SecretFile
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** What the user (or the owner, through a setting) gave one single-core engine. */
@Immutable
data class CoreInputs(
    /** Configs, links or bridge lines, one entry each, in the order they were added. */
    val items: List<CoreItem> = emptyList(),
    /** Named settings: a server domain, a public key, a source URL. */
    val fields: Map<String, String> = emptyMap(),
) {
    fun field(name: String): String = fields[name].orEmpty().trim()
}

@Immutable
data class CoreItem(val id: String, val name: String, val text: String, val addedAt: Long)

/**
 * The single-core engines' inputs, encrypted at rest (configs carry passwords and keys), one
 * section per engine id. Nothing here ships with the app: every entry is something the user
 * imported or typed, or a source URL the owner or the user set.
 */
class CoreInputStore private constructor(context: Context) {
    private val secret = SecretFile(context, "core-inputs.bin", KEY_ALIAS)
    /** Declared before [mutable]: [load] sets it while the store is built. */
    @Volatile var storageError: Boolean = false
        private set
    private val mutable = MutableStateFlow(load())
    val all: StateFlow<Map<String, CoreInputs>> = mutable.asStateFlow()

    fun of(mode: EngineMode): CoreInputs = mutable.value[mode.id] ?: CoreInputs()

    /** Adds [items] (text, display name) to [mode]; an entry with the same text is kept once. Returns how many were new. */
    @Synchronized
    fun add(mode: EngineMode, items: List<Pair<String, String>>, max: Int = MAX_ITEMS): Int {
        var added = 0
        change(mode) { inputs ->
            val have = inputs.items.map { it.text }.toHashSet()
            val now = System.currentTimeMillis()
            val fresh = items.filter { (text, _) -> text.isNotBlank() && have.add(text) }.map { (text, name) ->
                CoreItem(idOf(text), name.ifBlank { text.take(32) }, text, now)
            }
            added = fresh.size
            inputs.copy(items = (inputs.items + fresh).takeLast(max))
        }
        return added
    }

    @Synchronized
    fun remove(mode: EngineMode, ids: Set<String>) = change(mode) { it.copy(items = it.items.filterNot { item -> item.id in ids }) }

    @Synchronized
    fun clearItems(mode: EngineMode) = change(mode) { it.copy(items = emptyList()) }

    @Synchronized
    fun setField(mode: EngineMode, name: String, value: String) = change(mode) {
        it.copy(fields = if (value.isBlank()) it.fields - name else it.fields + (name to value.trim()))
    }

    /** Forget everything (also clears the storage error after a Keystore reset). */
    @Synchronized
    fun wipe() {
        secret.delete()
        storageError = false
        mutable.value = emptyMap()
    }

    private inline fun change(mode: EngineMode, block: (CoreInputs) -> CoreInputs) {
        check(!storageError) { "فضای امن تنظیمات این موتور در دسترس نیست" }
        val current = mutable.value
        val next = current + (mode.id to block(current[mode.id] ?: CoreInputs()))
        secret.write(encode(next))
        mutable.value = next
    }

    private fun load(): Map<String, CoreInputs> = runCatching {
        decode(secret.read() ?: return emptyMap())
    }.getOrElse {
        AppLogRepository.warning(LogSource.SERVICE, "core input store unreadable", it)
        storageError = true
        emptyMap()
    }

    companion object {
        private const val KEY_ALIAS = "simorgh_core_inputs_v1"
        const val MAX_ITEMS = 400

        internal fun idOf(text: String): String {
            val md = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            return md.take(8).joinToString("") { "%02x".format(it) }
        }

        internal fun encode(map: Map<String, CoreInputs>): String {
            val root = JSONObject()
            map.forEach { (id, inputs) ->
                val items = JSONArray()
                inputs.items.forEach { items.put(JSONObject().put("id", it.id).put("n", it.name).put("t", it.text).put("at", it.addedAt)) }
                val fields = JSONObject()
                inputs.fields.forEach { (k, v) -> fields.put(k, v) }
                root.put(id, JSONObject().put("items", items).put("fields", fields))
            }
            return root.toString()
        }

        internal fun decode(raw: String): Map<String, CoreInputs> {
            val root = JSONObject(raw)
            return root.keys().asSequence().associateWith { id ->
                val o = root.getJSONObject(id)
                val arr = o.optJSONArray("items") ?: JSONArray()
                val items = (0 until arr.length()).map { i ->
                    val it = arr.getJSONObject(i)
                    CoreItem(it.getString("id"), it.optString("n"), it.getString("t"), it.optLong("at"))
                }
                val f = o.optJSONObject("fields") ?: JSONObject()
                CoreInputs(items, f.keys().asSequence().associateWith { k -> f.getString(k) })
            }
        }

        @Volatile private var instance: CoreInputStore? = null

        fun get(context: Context): CoreInputStore = instance ?: synchronized(this) {
            instance ?: CoreInputStore(context.applicationContext).also { instance = it }
        }
    }
}
