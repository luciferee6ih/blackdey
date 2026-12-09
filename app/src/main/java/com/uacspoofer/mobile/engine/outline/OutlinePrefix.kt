package com.uacspoofer.mobile.engine.outline

import android.content.Context
import org.json.JSONObject

/**
 * Client-side Outline salt prefixes used to disguise Shadowsocks AEAD streams against DPI without
 * server-side configuration. Every preset is <= 9 bytes so it fits all supported AEAD ciphers
 * (including aes-128-gcm with a 16-byte salt) while leaving >= 7 bytes of fresh salt randomness.
 * Server-response-like prefixes (such as HTTP/1.1) are excluded because client outbound traffic
 * must resemble an outbound client initiation.
 */
data class OutlinePrefixPreset(
    val id: String,
    val label: String,
    /** Raw bytes as code points 0..255 (one char per byte), matching [OutlineKey.prefix]. */
    val raw: String,
) {
    companion object {
        val NONE = OutlinePrefixPreset("none", "بدون prefix", "")
        val TLS_HELLO = OutlinePrefixPreset("tls_hello", "TLS ClientHello", "\u0016\u0003\u0001\u0000\u00A8\u0001\u0001")
        val POST = OutlinePrefixPreset("post", "HTTP POST", "POST ")
        val GET = OutlinePrefixPreset("get", "HTTP GET", "GET ")
        val SSH = OutlinePrefixPreset("ssh", "SSH-2.0", "SSH-2.0-")

        val ALL: List<OutlinePrefixPreset> = listOf(NONE, TLS_HELLO, POST, GET, SSH)

        fun byId(id: String?): OutlinePrefixPreset? =
            if (id.isNullOrBlank()) null else ALL.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
    }
}

/** One prefix attempt planned for a specific key. */
data class OutlinePrefixCandidate(
    val id: String,
    val label: String,
    val prefix: String?,
    val rememberable: Boolean,
)

/**
 * Pure per-network memory of which auto-prefix worked on a given Wi-Fi / carrier network.
 * Entries expire after [TTL_MS] so changes in ISP filtering are re-evaluated naturally.
 */
data class OutlinePrefixMemory(
    val winners: Map<String, Winner> = emptyMap(),
) {
    data class Winner(val presetId: String, val updatedAt: Long)

    fun winnerFor(networkKey: String?, nowMs: Long = System.currentTimeMillis()): OutlinePrefixPreset? {
        val key = networkKey?.trim().orEmpty()
        if (key.isEmpty()) return null
        val w = winners[key] ?: return null
        if (nowMs - w.updatedAt !in 0L..TTL_MS) return null
        return OutlinePrefixPreset.byId(w.presetId)
    }

    fun remember(networkKey: String?, presetId: String, nowMs: Long = System.currentTimeMillis()): OutlinePrefixMemory {
        val key = networkKey?.trim().orEmpty()
        if (key.isEmpty() || OutlinePrefixPreset.byId(presetId) == null) return this
        val fresh = (winners + (key to Winner(presetId, nowMs)))
            .filterValues { nowMs - it.updatedAt in 0L..TTL_MS }
            .entries
            .sortedByDescending { it.value.updatedAt }
            .take(MAX_NETWORKS)
            .associate { it.key to it.value }
        return copy(winners = fresh)
    }

    fun forget(networkKey: String?): OutlinePrefixMemory {
        val key = networkKey?.trim().orEmpty()
        if (key.isEmpty() || key !in winners) return this
        return copy(winners = winners - key)
    }

    fun encode(): String {
        val obj = JSONObject()
        winners.forEach { (net, w) ->
            obj.put(net, JSONObject().put("p", w.presetId).put("at", w.updatedAt))
        }
        return JSONObject().put("v", 1).put("w", obj).toString()
    }

    companion object {
        const val TTL_MS = 7L * 24 * 60 * 60 * 1000
        const val MAX_NETWORKS = 32

        fun decode(raw: String?): OutlinePrefixMemory {
            if (raw.isNullOrBlank()) return OutlinePrefixMemory()
            return runCatching {
                val root = JSONObject(raw)
                val w = root.optJSONObject("w") ?: return@runCatching OutlinePrefixMemory()
                val map = buildMap {
                    w.keys().forEach { net ->
                        val item = w.optJSONObject(net) ?: return@forEach
                        val id = item.optString("p")
                        val at = item.optLong("at", 0L)
                        if (net.isNotBlank() && OutlinePrefixPreset.byId(id) != null && at > 0L) {
                            put(net, Winner(id, at))
                        }
                    }
                }
                OutlinePrefixMemory(map)
            }.getOrDefault(OutlinePrefixMemory())
        }
    }
}

/** Pure planner for prefix candidates of an [OutlineKey] on a network. */
object OutlinePrefixPolicy {
    const val EXPLICIT_ID = "explicit"
    /** Keep at least 7 bytes of random salt entropy even on 16-byte aes-128-gcm salts. */
    const val MIN_RANDOM_SALT_BYTES = 7

    /**
     * Auto-prefix fallback only runs when [key] comes from the built-in pool or has previously
     * succeeded at least once ([priorResult]?.ok == true). Unverified/broken user keys fail fast
     * without spending time probing multiple prefixes.
     */
    fun allowsAutoFallback(key: OutlineKey, priorResult: OutlineResult?): Boolean =
        OutlinePool.isPool(key.id) || priorResult?.ok == true

    fun planFor(
        key: OutlineKey,
        networkKey: String?,
        memory: OutlinePrefixMemory,
        priorResult: OutlineResult? = null,
        nowMs: Long = System.currentTimeMillis(),
        maxAutoPresets: Int = OutlinePrefixPreset.ALL.size,
    ): List<OutlinePrefixCandidate> {
        if (!key.prefix.isNullOrEmpty()) {
            return listOf(
                OutlinePrefixCandidate(
                    id = EXPLICIT_ID,
                    label = "کلید",
                    prefix = key.prefix,
                    rememberable = false,
                ),
            )
        }
        val saltLen = OutlineKeyParser.CIPHERS[key.method] ?: 16
        val maxPrefixLen = (saltLen - MIN_RANDOM_SALT_BYTES).coerceAtLeast(0)
        val allowed = OutlinePrefixPreset.ALL.filter { it.raw.length <= maxPrefixLen }
        val remembered = memory.winnerFor(networkKey, nowMs)?.takeIf { it in allowed }
        val primaryPreset = remembered ?: OutlinePrefixPreset.NONE
        val primaryCandidate = OutlinePrefixCandidate(
            id = primaryPreset.id,
            label = primaryPreset.label,
            prefix = primaryPreset.raw.ifEmpty { null },
            rememberable = true,
        )
        if (!allowsAutoFallback(key, priorResult)) {
            return listOf(primaryCandidate)
        }
        val ordered = buildList {
            add(primaryPreset)
            allowed.forEach { preset ->
                if (preset !in this) add(preset)
            }
        }
        return ordered.take(maxAutoPresets.coerceAtLeast(1)).map { preset ->
            OutlinePrefixCandidate(
                id = preset.id,
                label = preset.label,
                prefix = preset.raw.ifEmpty { null },
                rememberable = true,
            )
        }
    }
}

/** Persisted per-network winning prefix store. Holds no secrets (network key -> preset id). */
internal class OutlinePrefixStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    @Volatile private var memory: OutlinePrefixMemory = OutlinePrefixMemory.decode(prefs.getString(KEY_DATA, null))

    fun snapshot(): OutlinePrefixMemory = memory

    fun winnerPreset(networkKey: String?, nowMs: Long = System.currentTimeMillis()): OutlinePrefixPreset? =
        memory.winnerFor(networkKey, nowMs)

    @Synchronized
    fun recordWinner(networkKey: String?, presetId: String, nowMs: Long = System.currentTimeMillis()) {
        val next = memory.remember(networkKey, presetId, nowMs)
        if (next == memory) return
        memory = next
        prefs.edit().putString(KEY_DATA, next.encode()).apply()
    }

    @Synchronized
    fun forget(networkKey: String?) {
        val next = memory.forget(networkKey)
        if (next == memory) return
        memory = next
        prefs.edit().putString(KEY_DATA, next.encode()).apply()
    }

    @Synchronized
    fun clear() {
        memory = OutlinePrefixMemory()
        prefs.edit().remove(KEY_DATA).apply()
    }

    companion object {
        private const val PREFS = "outline_prefix_v1"
        private const val KEY_DATA = "memory"

        @Volatile private var instance: OutlinePrefixStore? = null

        fun get(context: Context): OutlinePrefixStore = instance ?: synchronized(this) {
            instance ?: OutlinePrefixStore(context.applicationContext).also { instance = it }
        }
    }
}

