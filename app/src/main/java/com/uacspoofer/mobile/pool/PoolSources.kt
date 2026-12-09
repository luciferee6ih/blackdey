package com.uacspoofer.mobile.pool

import android.content.Context
import java.io.File
import org.json.JSONObject

object PoolSources {
    const val ASSET_PATH = "pools/sources.json"
    private const val PREFS = "pool_sources"
    private const val KEY_OVERRIDE_URL = "override_url"
    private const val CACHE_DIR = "pools"
    private const val CACHE_FILE = "sources.json"

    fun overrideUrl(context: Context): String? {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getString(KEY_OVERRIDE_URL, null)?.trim()?.takeIf { it.isNotBlank() }
    }

    fun setOverrideUrl(context: Context, url: String?) {
        val clean = url?.trim()?.takeIf { it.isNotBlank() }
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (clean == null) {
            p.edit().remove(KEY_OVERRIDE_URL).apply()
        } else {
            p.edit().putString(KEY_OVERRIDE_URL, clean).apply()
        }
    }

    fun cacheFile(context: Context): File {
        val dir = File(context.applicationContext.filesDir, CACHE_DIR)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, CACHE_FILE)
    }

    fun saveCached(context: Context, content: String): Boolean = runCatching {
        val file = cacheFile(context)
        file.writeText(content, Charsets.UTF_8)
        true
    }.getOrDefault(false)

    fun load(context: Context): Map<String, List<PoolSource>> {
        val app = context.applicationContext
        val cached = cacheFile(app)
        if (cached.exists()) {
            val text = runCatching { cached.readText(Charsets.UTF_8) }.getOrNull()
            if (!text.isNullOrBlank()) {
                val parsed = runCatching { parse(text) }.getOrNull()
                if (parsed != null && parsed.isNotEmpty()) return parsed
            }
        }
        return runCatching {
            app.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).use { parse(it.readText()) }
        }.getOrDefault(emptyMap())
    }

    fun parse(text: String): Map<String, List<PoolSource>> {
        val root = JSONObject(text)
        val engines = root.optJSONObject("engines") ?: return emptyMap()
        val result = LinkedHashMap<String, List<PoolSource>>()
        val keys = engines.keys()
        while (keys.hasNext()) {
            val engine = keys.next()
            val array = engines.optJSONArray(engine) ?: continue
            val list = mutableListOf<PoolSource>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                if (obj.has("telegram")) {
                    val ch = obj.optString("telegram").trim()
                    if (ch.isNotEmpty()) list.add(PoolSource.Telegram(ch))
                } else if (obj.has("raw")) {
                    val rawUrl = obj.optString("raw").trim()
                    if (rawUrl.isNotEmpty()) list.add(PoolSource.Raw(rawUrl))
                }
            }
            result[engine] = list
        }
        return result
    }
}
