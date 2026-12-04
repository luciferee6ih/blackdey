package com.uacspoofer.mobile.engine.outline

import android.content.Context
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Outline keys that ship with the app (`assets/outline_pool.json`), so the Outline engine
 * connects on first use with nothing imported: public Shadowsocks servers listed by Shadowmere
 * (shadowmere.xyz), a site that re-checks every key it knows every 20-40 minutes and hands out
 * only the ones that passed. The asset is Shadowmere's list as it was when the app was built;
 * [OutlinePoolRefresh] takes a newer one through a running tunnel (the site is filtered in Iran)
 * and keeps it beside the app as [LIVE_FILE]. Whichever of the two is newer is the pool.
 *
 * File format (asset and live copy): `{"v":1,"built":<epoch ms>,"servers":[{"n":"Paris, France",
 * "c":"FR","u":100,"k":"ss://…"}]}`, where `k` is the key without a name, `n` the label shown in
 * the log, `c` the country Shadowmere located it in and `u` how often it passed Shadowmere's
 * checks (percent). Entries are kept in file order: most reliable first.
 *
 * Each entry gets a stable id from its server and secret ([ID_PREFIX] + the id a user import of
 * the same key would get), so its last result (kept in [OutlineStore]) survives a refresh or an
 * app update that ships the same server, and a pool key the user also imported is tried once, as
 * theirs. The pool is never written to the encrypted store, and the user's own keys are always
 * ranked before it. Servers Shadowmere located in Iran are left out: their exit would be Iranian.
 */
object OutlinePool {
    const val ASSET = "outline_pool.json"
    const val LIVE_FILE = "outline-pool-live.json"
    const val ID_PREFIX = "pool:"
    /** Shadowmere's own rounds have carried under two hundred keys; this is far beyond any. */
    const val MAX_SERVERS = 400

    /** A pool as read from a file: when its list was built and its keys. */
    data class Snapshot(val builtAt: Long, val keys: List<OutlineKey>)

    @Volatile private var cached: Snapshot? = null

    /**
     * The pool, read once per process: the live copy when it is newer than the asset, else the
     * asset. Empty (and logged) when neither is readable.
     */
    fun load(context: Context): Snapshot = cached ?: synchronized(this) {
        cached ?: run {
            val app = context.applicationContext
            val asset = runCatching { app.assets.open(ASSET).bufferedReader().use { parse(it.readText()) } }
                .onFailure { AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] built-in pool not loaded", it) }
                .getOrNull()
            val live = runCatching { liveFile(app).takeIf { it.isFile }?.readText()?.let(::parse) }
                .onFailure { AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] refreshed pool unreadable; using the built-in one", it) }
                .getOrNull()
            val chosen = listOfNotNull(asset, live).filter { it.keys.isNotEmpty() }.maxByOrNull { it.builtAt }
                ?: asset ?: Snapshot(0L, emptyList())
            AppLogRepository.info(
                LogSource.SERVICE,
                "[OUTLINE] built-in pool: ${chosen.keys.size} key(s) (${if (chosen === live) "refreshed copy" else "as built"})",
            )
            chosen.also { cached = it }
        }
    }

    /** Keeps a freshly fetched pool beside the app and makes it the current one. */
    fun save(context: Context, snapshot: Snapshot) {
        val file = liveFile(context.applicationContext)
        val tmp = File(file.parentFile, "$LIVE_FILE.tmp")
        tmp.writeText(encode(snapshot))
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IllegalStateException("refreshed pool not saved")
        }
        synchronized(this) { cached = snapshot }
    }

    fun isPool(id: String): Boolean = id.startsWith(ID_PREFIX)

    /** The id the user's own import of the same server and secret has ([OutlineKeyParser.staticId]). */
    fun ownIdOf(poolId: String): String = "outline:" + poolId.removePrefix(ID_PREFIX)

    /** Every usable entry of a pool file; an entry the parser refuses is skipped, duplicates are dropped. */
    fun parse(text: String): Snapshot {
        val root = JSONObject(text)
        val servers = root.optJSONArray("servers") ?: JSONArray()
        val out = LinkedHashMap<String, OutlineKey>()
        for (n in 0 until servers.length()) {
            if (out.size >= MAX_SERVERS) break
            val o = servers.optJSONObject(n) ?: continue
            val key = entry(o.optString("k"), o.optString("n"), o.optString("c"), n) ?: continue
            out.putIfAbsent(key.id, key)
        }
        return Snapshot(root.optLong("built", 0L), out.values.toList())
    }

    internal fun encode(snapshot: Snapshot): String {
        val arr = JSONArray()
        snapshot.keys.forEach { k ->
            arr.put(
                JSONObject().put("n", k.name).put("c", k.countryCode.orEmpty())
                    .put("k", OutlineKeyParser.toLink(k).substringBefore('#')),
            )
        }
        return JSONObject().put("v", 1).put("built", snapshot.builtAt).put("servers", arr).toString()
    }

    /** One Shadowmere page parsed: its keys, how many pages the list has and how many keys in all. */
    data class Page(val keys: List<OutlineKey>, val pages: Int, val count: Int)

    /**
     * One page of Shadowmere's `/api/proxies/?is_active=true`: `{count, total_pages, results: [{url,
     * location, location_country_code, last_checked, times_checked, times_check_succeeded, …}]}`.
     * Keys come out most reliable first (share of Shadowmere's checks they passed).
     */
    fun parseShadowmerePage(json: String): Page? = runCatching {
        val o = JSONObject(json)
        val results = o.getJSONArray("results")
        val rows = ArrayList<Pair<Int, OutlineKey>>()
        for (i in 0 until results.length()) {
            val r = results.optJSONObject(i) ?: continue
            if (!r.optBoolean("is_active", true)) continue
            val key = entry(r.optString("url"), placeName(r.optString("location")), r.optString("location_country_code"), i) ?: continue
            val checked = r.optInt("times_checked")
            val passed = r.optInt("times_check_succeeded")
            rows += (if (checked > 0) (passed * 100 / checked).coerceIn(0, 100) else 0) to key
        }
        val keys = rows.sortedByDescending { it.first }.map { it.second }
        Page(keys, o.optInt("total_pages", 1).coerceAtLeast(1), o.optInt("count", keys.size))
    }.getOrNull()

    /**
     * Shadowmere's `/api/sub/`: the same keys as one SIP008 array of `{server, server_port,
     * password, method, plugin, remarks}` (remarks: "🇦🇹 Vienna, 9, Austria"), without check times.
     */
    fun parseSubscription(json: String): List<OutlineKey> = runCatching {
        val a = JSONArray(json.trim())
        val out = LinkedHashMap<String, OutlineKey>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val one = runCatching { OutlineKeyParser.parseAll(JSONArray().put(o).toString(), now = 0L).keys.firstOrNull() }.getOrNull() ?: continue
            val remarks = o.optString("remarks").takeIf { it != "null" }.orEmpty()
            val key = pooled(one, placeName(remarks), "", i) ?: continue
            out.putIfAbsent(key.id, key)
        }
        out.values.toList()
    }.getOrDefault(emptyList())

    /**
     * "Kharkiv, 63, Ukraine" -> "Kharkiv, Ukraine": the city and the country, without the region
     * codes between them ("NH", "ENG", "63") or a leading flag.
     */
    fun placeName(location: String): String {
        val noFlag = buildString { location.codePoints().forEach { if (it !in 0x1F1E6..0x1F1FF) appendCodePoint(it) } }
        val parts = noFlag.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return parts.firstOrNull().orEmpty()
        fun code(p: String) = p.all { it.isDigit() } || (p.length <= 3 && p.all { it.isUpperCase() || it.isDigit() })
        val city = parts.first().takeIf { !code(it) }
        return listOfNotNull(city, parts.last()).joinToString(", ")
    }

    private fun entry(link: String, label: String, country: String, n: Int): OutlineKey? {
        if (!link.startsWith("ss://", ignoreCase = true)) return null
        val parsed = runCatching { OutlineKeyParser.parseLink(link.substringBefore('#'), now = 0L) }.getOrNull() ?: return null
        return pooled(parsed, label, country, n)
    }

    private fun pooled(parsed: OutlineKey, label: String, country: String, n: Int): OutlineKey? {
        if (parsed.dynamic) return null
        val cc = country.trim().uppercase().takeIf { it.length == 2 && it.all(Char::isLetter) } ?: parsed.countryCode
        if (cc.equals(IRAN, ignoreCase = true)) return null
        val id = ID_PREFIX + parsed.id.removePrefix("outline:")
        return parsed.copy(id = id, name = label.trim().ifBlank { "Outline ${n + 1}" }.take(60), countryCode = cc, addedAt = 0L)
    }

    private fun liveFile(context: Context): File = File(context.filesDir, LIVE_FILE)

    private const val IRAN = "IR"
}
