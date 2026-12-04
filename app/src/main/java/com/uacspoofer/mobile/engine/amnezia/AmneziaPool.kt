package com.uacspoofer.mobile.engine.amnezia

import android.content.Context
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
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
 * No runtime refresh: the pool is the list as it was when the app was built. Configs that stop
 * working sink to the end of «automatic» through their recorded results.
 */
object AmneziaPool {
    const val ASSET = "amnezia_pool.json"
    const val ID_PREFIX = "pool:"

    @Volatile private var cached: List<AmneziaConfig>? = null

    /** The shipped configs, read once per process. Empty (and logged) when the asset is unreadable. */
    fun load(context: Context): List<AmneziaConfig> = cached ?: synchronized(this) {
        cached ?: runCatching {
            context.applicationContext.assets.open(ASSET).bufferedReader().use { parse(it.readText()) }
        }.onSuccess {
            AppLogRepository.info(LogSource.SERVICE, "[AMNEZIA] built-in pool: ${it.size} config(s)")
        }.getOrElse {
            AppLogRepository.warning(LogSource.SERVICE, "[AMNEZIA] built-in pool not loaded", it)
            emptyList()
        }.also { cached = it }
    }

    fun isPool(id: String): Boolean = id.startsWith(ID_PREFIX)

    /** Every usable entry of [text]; an entry the parser refuses is skipped, duplicates are dropped. */
    fun parse(text: String): List<AmneziaConfig> {
        val servers = JSONObject(text).optJSONArray("servers") ?: return emptyList()
        val out = LinkedHashMap<String, AmneziaConfig>()
        for (n in 0 until servers.length()) {
            val o = servers.optJSONObject(n) ?: continue
            val raw = o.optString("r")
            if (!raw.contains("[Interface]", ignoreCase = true)) continue
            val label = o.optString("n").ifBlank { "Pool ${n + 1}" }
            val parsed = runCatching { AmneziaConfigParser.parseIni(raw, label, now = 0L) }.getOrNull() ?: continue
            val id = ID_PREFIX + digest("${parsed.endpointHost}|${parsed.endpointPort}|${parsed.publicKey}|${parsed.privateKey}")
            if (id in out) continue
            val cc = o.optString("c").uppercase().takeIf { it.length == 2 } ?: parsed.countryCode
            out[id] = parsed.copy(id = id, name = label, countryCode = cc, addedAt = 0L)
        }
        return out.values.toList()
    }

    private fun digest(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(10).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
