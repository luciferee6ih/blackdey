// Ported from MLM VPN (github.com/mlmvpn, GPL-3.0), owner's friend project. Modified for Blackdey.
package com.uacspoofer.mobile.engine.mami

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Fetches a signed catalog from the owner's own Mami service and extracts the share links.
 *
 * Blackdey build: the host comes from MamiConfig (owner's own), there is no bundled host and no
 * third-party-client impersonation header. A device registers anonymously for a bearer token,
 * then POSTs an encrypted request; the response is a signed+encrypted envelope (MamiEnvelope),
 * opened and verified against the source's trustedSigningKeys before any link is trusted.
 */
object MamiCatalog {
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).build()
    private val PAYLOAD_VERSIONS = intArrayOf(8, 7, 6, 5, 4, 3)
    private const val PREFS = "mami_state"
    private const val KEY_DEVICE = "deviceId"
    private const val KEY_TOKEN = "accessToken"
    private const val KEY_HOST = "host"

    data class Result(val links: List<String>, val host: String, val decryptMode: String)

    suspend fun fetch(ctx: Context, baseUrl: String, source: MamiConfig.Source): Result =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val host = (MamiDeadDrop.resolve(MamiConfig.deadDropSources(ctx))
                ?: prefs(ctx).getString(KEY_HOST, null)
                ?: baseUrl).trimEnd('/')
            if (host.isEmpty()) throw IllegalStateException("Mami: no host configured")
            prefs(ctx).edit().putString(KEY_HOST, host).apply()
            val trusted = source.signingKeys.associate { key ->
                key.id to java.security.KeyFactory.getInstance("EC")
                    .generatePublic(java.security.spec.X509EncodedKeySpec(key.spki))
            }
            val token = ensureToken(ctx, host)
            val recipient = MamiIdentity.freshRecipient(ctx)
            val catUrl = host + (if (source.endpoint.startsWith("/")) source.endpoint else "/" + source.endpoint)
            var lastErr: String? = null
            for (pv in PAYLOAD_VERSIONS) {
                val req = MamiEnvelope.newRequest(source.audience, 0L, pv, recipient, 0L)
                val resp = try {
                    http(catUrl, "POST", req.body, token)
                } catch (e: Exception) { lastErr = "http: ${e.message}"; continue }
                if (resp.first == 401) {
                    prefs(ctx).edit().remove(KEY_TOKEN).apply()
                    val tok2 = ensureToken(ctx, host)
                    val resp2 = runCatching { http(catUrl, "POST", req.body, tok2) }.getOrNull()
                    if (resp2 == null || resp2.first !in 200..299) { lastErr = "401 after refresh"; continue }
                    openEnvelope(resp2.second, req.ctx, trusted)?.let {
                        return@withContext Result(extractVless(String(it.plaintext, Charsets.UTF_8)), host, "v$pv")
                    }
                    continue
                }
                if (resp.first !in 200..299) { lastErr = "HTTP ${resp.first}"; continue }
                openEnvelope(resp.second, req.ctx, trusted)?.let {
                    return@withContext Result(extractVless(String(it.plaintext, Charsets.UTF_8)), host, "v$pv")
                }
                lastErr = "envelope open failed"
            }
            throw IllegalStateException("Mami catalog fetch failed (${lastErr ?: "no version matched"})")
        }

    private fun openEnvelope(body: String, rc: MamiEnvelope.RequestCtx, trusted: Map<String, java.security.PublicKey>): MamiEnvelope.Opened? =
        try { MamiEnvelope.open(body.toByteArray(Charsets.UTF_8), rc, trusted, 0L) } catch (_: Exception) { null }

    private fun ensureToken(ctx: Context, host: String): String {
        prefs(ctx).getString(KEY_TOKEN, null)?.let { return it }
        val deviceId = prefs(ctx).getString(KEY_DEVICE, null)
            ?: UUID.randomUUID().toString().also { prefs(ctx).edit().putString(KEY_DEVICE, it).apply() }
        val body = JSONObject()
            .put("deviceId", deviceId)
            .put("client", JSONObject().put("p", "android"))
            .toString()
        val (code, resp) = http("$host/api/v1/device/register", "POST", body, null)
        if (code !in 200..299) throw IllegalStateException("Mami register failed: HTTP $code")
        val access = JSONObject(resp).optString("accessToken").ifBlank { JSONObject(resp).optString("access") }
        if (access.isEmpty()) throw IllegalStateException("Mami register: no token in response")
        prefs(ctx).edit().putString(KEY_TOKEN, access).apply()
        return access
    }

    private fun http(url: String, method: String, body: String?, bearer: String?): Pair<Int, String> {
        val rb = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-store")
        if (bearer != null) rb.header("Authorization", "Bearer $bearer")
        if (body != null) rb.method(method, body.toRequestBody(JSON)) else rb.method(method, null)
        client.newCall(rb.build()).execute().use { res ->
            return res.code to (res.body?.string() ?: "")
        }
    }

    /** Parse the decrypted catalog JSON (or newline list) into share URIs. */
    fun extractVless(plaintext: String): List<String> {
        val direct = extractLinks(plaintext)
        if (direct.isNotEmpty()) return direct
        val out = mutableListOf<String>()
        try {
            val root = JSONObject(plaintext)
            val arr = root.optJSONArray("servers") ?: root.optJSONArray("configs")
            if (arr != null) for (i in 0 until arr.length()) {
                val v = arr.opt(i)
                if (v is String) extractLinks(v).let { out += it }
            }
        } catch (_: Exception) {}
        return out
    }

    fun extractLinks(text: String): List<String> {
        val prefixes = listOf("vless://", "vmess://", "trojan://", "ss://", "hysteria2://", "tuic://")
        return text.lines().map { it.trim() }.filter { l -> prefixes.any { l.startsWith(it) } }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
