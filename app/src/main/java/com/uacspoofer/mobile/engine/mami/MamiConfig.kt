// Ported from MLM VPN (github.com/mlmvpn, GPL-3.0), owner's friend project. Modified for Blackdey.
package com.uacspoofer.mobile.engine.mami

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Mami (signed-catalog) source and its persisted state.
 *
 * Blackdey build: this engine serves the OWNER'S OWN catalog service. There is no built-in
 * default host, no default source descriptor, and no third-party client impersonation. The
 * owner sets the base URL and the source descriptor (endpoint + signing keys), the same JSON
 * shape the MLM engine used:
 *
 *   {
 *     "endpoint": "/api/v1/catalog",
 *     "storage": "<base64url 32 bytes>",
 *     "audience": "com.blackdey.mami.catalog.v1",
 *     "trustedSigningKeys": [ { "id": "catalog-2026-01", "spki": "<base64 SPKI>" } ]
 *   }
 *
 * The catalog is cached after a successful fetch, so its configs survive a dead network or a
 * dead source domain (last-good-copy).
 */
object MamiConfig {

    /** No built-in host. The owner points this at their own service. */
    const val DEFAULT_BASE_URL = ""

    /** No bundled descriptor. The owner provides their own signed source. */
    const val DEFAULT_SOURCE_JSON = ""

    private const val KEY_SOURCE = "mami_source_json"
    private const val KEY_BASE_URL = "mami_base_url"
    private const val KEY_DEADDROPS = "mami_deaddrops"
    private const val KEY_CACHED_CATALOG = "mami_cached_catalog"
    private const val KEY_LAST_FETCH = "mami_last_fetch_ms"
    private const val KEY_LAST_ERROR = "mami_last_error"

    /** At most one network refresh per this window unless forced. */
    const val MIN_REFRESH_INTERVAL_MS = 30 * 60 * 1000L

    data class SigningKey(val id: String, val spki: ByteArray) {
        val kind: CatalogSignatures.Kind? get() = CatalogSignatures.classify(spki)
        override fun equals(other: Any?) = other is SigningKey && id == other.id && spki.contentEquals(other.spki)
        override fun hashCode() = id.hashCode() * 31 + spki.contentHashCode()
    }

    data class Source(
        val endpoint: String,
        val storageKey: ByteArray,
        val audience: String,
        val signingKeys: List<SigningKey>,
    )

    class SourceParseException(message: String) : Exception(message)

    /** Parse a source descriptor (tolerant: extra fields ignored, one key is enough). */
    fun parseSource(jsonText: String): Source {
        val j = try { JSONObject(jsonText.trim()) } catch (e: Exception) {
            throw SourceParseException("not valid JSON")
        }
        val endpoint = j.optString("endpoint", "").trim()
        if (endpoint.isEmpty()) throw SourceParseException("missing endpoint")
        val storageB64 = j.optString("storage", "").trim()
        val storageKey = Ed25519.b64UrlDecode(storageB64)
            ?: throw SourceParseException("storage key is not base64url")
        if (storageKey.size != 32) throw SourceParseException("storage key must be 32 bytes, is ${storageKey.size}")
        val audience = j.optString("audience", "").trim()
        val keys = mutableListOf<SigningKey>()
        val arr = j.optJSONArray("trustedSigningKeys") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val k = arr.optJSONObject(i) ?: continue
            val spki = Ed25519.b64UrlDecode(k.optString("spki", ""))
                ?: runCatching { java.util.Base64.getDecoder().decode(k.optString("spki", "")) }.getOrNull()
            if (spki != null && CatalogSignatures.classify(spki) != null) {
                keys += SigningKey(k.optString("id", "key-$i"), spki)
            }
        }
        if (keys.isEmpty()) throw SourceParseException("no usable trustedSigningKeys")
        return Source(endpoint, storageKey, audience, keys)
    }

    private fun prefs(context: Context) = context.getSharedPreferences("mami_config", Context.MODE_PRIVATE)

    fun sourceJson(context: Context): String =
        prefs(context).getString(KEY_SOURCE, DEFAULT_SOURCE_JSON) ?: DEFAULT_SOURCE_JSON

    fun isConfigured(context: Context): Boolean =
        baseUrl(context).isNotEmpty() && sourceJson(context).isNotBlank()

    fun setSourceJson(context: Context, json: String) {
        parseSource(json) // throws before anything is stored if it does not parse
        prefs(context).edit().putString(KEY_SOURCE, json).apply()
    }

    fun baseUrl(context: Context): String =
        prefs(context).getString(KEY_BASE_URL, DEFAULT_BASE_URL)?.trim()?.trimEnd('/')
            ?: DEFAULT_BASE_URL

    fun setBaseUrl(context: Context, url: String) {
        prefs(context).edit().putString(KEY_BASE_URL, url.trim().trimEnd('/')).apply()
    }

    /** Optional owner-supplied host-discovery URLs (one host per line in the body). Empty by default. */
    fun deadDropSources(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_DEADDROPS, null) ?: return emptyList()
        return try {
            val a = JSONArray(raw); (0 until a.length()).map { a.getString(it) }
        } catch (_: Exception) { emptyList() }
    }

    fun setDeadDropSources(context: Context, urls: List<String>) {
        prefs(context).edit().putString(KEY_DEADDROPS, JSONArray(urls).toString()).apply()
    }

    fun cachedCatalog(context: Context): String? =
        prefs(context).getString(KEY_CACHED_CATALOG, null)

    fun cacheCatalog(context: Context, links: List<String>) {
        prefs(context).edit()
            .putString(KEY_CACHED_CATALOG, JSONArray(links).toString())
            .putLong(KEY_LAST_FETCH, System.currentTimeMillis())
            .putString(KEY_LAST_ERROR, "")
            .apply()
    }

    fun cachedLinks(context: Context): List<String> {
        val raw = cachedCatalog(context) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { a.getString(it) }
        } catch (_: Exception) { emptyList() }
    }

    fun lastFetchMs(context: Context): Long = prefs(context).getLong(KEY_LAST_FETCH, 0L)

    fun lastError(context: Context): String? =
        prefs(context).getString(KEY_LAST_ERROR, null)?.takeIf { it.isNotEmpty() }

    fun setLastError(context: Context, error: String?) {
        prefs(context).edit().putString(KEY_LAST_ERROR, error ?: "").apply()
    }
}
