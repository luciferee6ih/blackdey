package com.uacspoofer.mobile.engine.amnezia

import android.content.Context
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.pool.PoolStorage
import java.security.MessageDigest
import org.json.JSONObject

/**
 * The configs that ship with the app (`assets/amnezia_pool.json`), so the Amnezia engine connects
 * on first use without anything imported: public WireGuard servers, most of them Cloudflare WARP
 * accounts, some with AmneziaWG junk settings of their own. Plain ones get the engine's usual junk
 * packets in front (see [AmneziaConfig.runtimeJson]).
 *
 * File format: `{"v":1,"servers":[{"n":"WARP 1","c":"US","r":"[Interface]…[Peer]…"}]}`, where `r`
 * is the whole config text, `n` the label shown in the log and `c` an optional country hint.
 *
 * Each entry gets a stable id from its endpoint and keys, so its last result (kept in
 * [AmneziaStore]) survives an app update that ships the same server. The pool itself is never
 * written to the encrypted store: it is read from the APK each start, and the user's own configs
 * are always ranked before it.
 *
 * When a fresh pool was downloaded by [com.uacspoofer.mobile.pool.PoolUpdater], configs from
 * [PoolStorage] are parsed and prepended before the asset fallback configs.
 */
object AmneziaPool {
    const val ASSET = "amnezia_pool.json"
    const val ID_PREFIX = "pool:"

    @Volatile private var cached: List<AmneziaConfig>? = null

    /** Invalidates in-memory cache so subsequent [load] calls re-read from storage and assets. */
    fun invalidate() {
        cached = null
    }

    /** The configs (cached dynamic pool if present, then asset configs), read once per process or until invalidated. */
    fun load(context: Context): List<AmneziaConfig> = cached ?: synchronized(this) {
        cached ?: run {
            val app = context.applicationContext
            val dynamicConfigs = runCatching {
                val cachedTexts = PoolStorage.load(app, "amnezia")
                if (!cachedTexts.isNullOrEmpty()) {
                    cachedTexts.mapIndexedNotNull { index, raw ->
                        parseConfigBlock(raw, "Pool ${index + 1}", null)
                    }
                } else {
                    emptyList()
                }
            }.getOrDefault(emptyList())

            val assetConfigs = runCatching {
                app.assets.open(ASSET).bufferedReader().use { parse(it.readText()) }
            }.onSuccess {
                AppLogRepository.info(LogSource.SERVICE, "[AMNEZIA] built-in pool: ${it.size} config(s)")
            }.getOrElse {
                AppLogRepository.warning(LogSource.SERVICE, "[AMNEZIA] built-in pool not loaded", it)
                emptyList()
            }

            val merged = LinkedHashMap<String, AmneziaConfig>()
            dynamicConfigs.forEach { cfg -> merged.putIfAbsent(cfg.id, cfg) }
            assetConfigs.forEach { cfg -> merged.putIfAbsent(cfg.id, cfg) }

            merged.values.toList().also { cached = it }
        }
    }

    fun isPool(id: String): Boolean = id.startsWith(ID_PREFIX)

    /** Parses a single config block into an [AmneziaConfig] with a stable pool ID, or null if invalid. */
    fun parseConfigBlock(raw: String, label: String, countryHint: String?): AmneziaConfig? {
        if (!raw.contains("[Interface]", ignoreCase = true)) return null
        val parsed = runCatching { AmneziaConfigParser.parseIni(raw, label, now = 0L) }.getOrNull() ?: return null
        val id = ID_PREFIX + digest("${parsed.endpointHost}|${parsed.endpointPort}|${parsed.publicKey}|${parsed.privateKey}")
        val cc = countryHint?.uppercase()?.takeIf { it.length == 2 } ?: parsed.countryCode
        return parsed.copy(id = id, name = label, countryCode = cc, addedAt = 0L)
    }

    /** Every usable entry of [text]; an entry the parser refuses is skipped, duplicates are dropped. */
    fun parse(text: String): List<AmneziaConfig> {
        val servers = JSONObject(text).optJSONArray("servers") ?: return emptyList()
        val out = LinkedHashMap<String, AmneziaConfig>()
        for (n in 0 until servers.length()) {
            val o = servers.optJSONObject(n) ?: continue
            val raw = o.optString("r")
            val label = o.optString("n").ifBlank { "Pool ${n + 1}" }
            val cc = o.optString("c").takeIf { it.isNotBlank() }
            val parsed = parseConfigBlock(raw, label, cc) ?: continue
            if (parsed.id in out) continue
            out[parsed.id] = parsed
        }
        return out.values.toList()
    }

    private fun digest(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(10).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
