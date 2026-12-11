package com.uacspoofer.mobile.v2free

import android.content.Context
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.vpn.TunnelHttp
import java.io.File
import java.net.URI
import org.json.JSONObject

/**
 * The one place the free Xray config feeds are listed. The list is read, in order, from:
 *  1. the remote copy at [REMOTE_LIST_URL] last fetched through the tunnel (cached in files/),
 *  2. the bundled `assets/v2free/sources.json`.
 * To add or drop a source, edit the remote JSON (no app update) or the bundled file. Format:
 * `{"version":1,"feeds":[{"id","name","path":"owner/repo/branch/file","fallbacks":[...],"iran":bool,"default_on":bool,"max_bytes":int}]}`.
 */
object FreeConfigSources {
    /**
     * Remote list. Placeholder until the owner's own host is set; a `.invalid` host is never
     * fetched, so the bundled list is used as is.
     */
    const val REMOTE_LIST_URL = "https://free-sources.blackdey.invalid/v2free/sources.json"

    const val ASSET_PATH = "v2free/sources.json"
    /** The remote list is asked for at most this often, and only from a connected session. */
    const val EVERY_MS: Long = 6 * 3600_000L
    private const val RETRY_MS: Long = 60 * 60_000L
    private const val CACHE_FILE = "v2free_sources.json"
    private const val PREFS = "v2free_sources"
    private const val KEY_OK = "list_ok"
    private const val KEY_TRY = "list_try"
    private const val MAX_BYTES = 64 * 1024

    @Volatile private var memo: List<FreeConfigFeeds.Feed>? = null

    fun remoteConfigured(url: String = REMOTE_LIST_URL): Boolean =
        runCatching { URI(url).host }.getOrNull()?.let { it.isNotBlank() && !it.endsWith(".invalid") } == true

    /** The feeds to show and fetch. Never empty unless the bundled file is missing too. */
    fun feeds(context: Context): List<FreeConfigFeeds.Feed> {
        memo?.let { return it }
        val app = context.applicationContext
        val cached = runCatching { File(app.filesDir, CACHE_FILE).takeIf { it.exists() }?.readText() }.getOrNull()
        val list = cached?.let { runCatching { parse(it) }.getOrNull() }?.takeIf { it.isNotEmpty() }
            ?: runCatching { app.assets.open(ASSET_PATH).bufferedReader().use { parse(it.readText()) } }.getOrNull()
            ?: emptyList()
        if (list.isNotEmpty()) memo = list
        return list
    }

    fun parse(text: String): List<FreeConfigFeeds.Feed> {
        val arr = JSONObject(text).optJSONArray("feeds") ?: return emptyList()
        val out = ArrayList<FreeConfigFeeds.Feed>()
        val ids = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            val path = o.optString("path").trim().removePrefix("https://raw.githubusercontent.com/")
            if (id.isEmpty() || path.count { it == '/' } < 3 || !ids.add(id)) continue
            val fb = o.optJSONArray("fallbacks")
            val fallbacks = (0 until (fb?.length() ?: 0)).mapNotNull { j ->
                fb?.optString(j)?.trim()?.removePrefix("https://raw.githubusercontent.com/")?.takeIf { it.count { c -> c == '/' } >= 3 }
            }
            out += FreeConfigFeeds.Feed(
                id = id,
                name = o.optString("name").ifBlank { id },
                path = path,
                iranFocused = o.optBoolean("iran", false),
                maxBytes = o.optInt("max_bytes", 600_000).coerceIn(16_000, 2_000_000),
                fallbacks = fallbacks,
                defaultOn = o.optBoolean("default_on", false),
            )
        }
        return out
    }

    fun due(now: Long, lastOk: Long, lastTry: Long): Boolean = now - lastTry >= RETRY_MS && now - lastOk >= EVERY_MS

    /** Fetches the remote list through the connected tunnel when due. Blocking; call on IO. */
    fun refreshListIfDue(context: Context, socksPort: Int): Boolean {
        if (socksPort <= 0 || !remoteConfigured()) return false
        val app = context.applicationContext
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!due(now, p.getLong(KEY_OK, 0L), p.getLong(KEY_TRY, 0L))) return false
        p.edit().putLong(KEY_TRY, now).apply()
        val body = runCatching { TunnelHttp.get(REMOTE_LIST_URL, "127.0.0.1", socksPort, 20_000, MAX_BYTES, "Blackdey") }.getOrNull()
        val list = body?.let { runCatching { parse(it) }.getOrNull() }
        if (list.isNullOrEmpty()) {
            AppLogRepository.warning(LogSource.SERVICE, "[POOL] free-config source list not updated")
            return false
        }
        runCatching { File(app.filesDir, CACHE_FILE).writeText(body) }
        p.edit().putLong(KEY_OK, now).apply()
        memo = list
        AppLogRepository.info(LogSource.SERVICE, "[POOL] free-config source list: ${list.size} feed(s)")
        return true
    }
}
