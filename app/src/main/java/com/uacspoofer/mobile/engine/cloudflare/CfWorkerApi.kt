package com.uacspoofer.mobile.engine.cloudflare

import android.content.Context
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class CfAccountInfo(val id: String, val name: String)
data class CfDeployedWorker(val host: String, val uuid: String, val scriptName: String, val accountId: String)

/**
 * Minimal Cloudflare REST client for deploying the bundled VLESS Worker (`assets/cloudflare/worker.js`).
 * Token is kept in memory only for the call and never logged.
 */
internal class CfWorkerApi(
    rawToken: String,
    private val proxy: Proxy = Proxy.NO_PROXY,
) {
    private val token: String = normalizeToken(rawToken)

    suspend fun accounts(): List<CfAccountInfo> = withContext(Dispatchers.IO) {
        val result = sendJson("GET", "/accounts?per_page=50") as? JSONArray ?: JSONArray()
        List(result.length()) { i ->
            val o = result.getJSONObject(i)
            CfAccountInfo(o.getString("id"), o.optString("name", o.getString("id")))
        }
    }

    suspend fun deployNewWorker(
        context: Context,
        accountId: String,
        uuid: String = UUID.randomUUID().toString(),
        proxyIps: List<String> = emptyList(),
        fallbackUrl: String = "",
    ): CfDeployedWorker = withContext(Dispatchers.IO) {
        val script = context.applicationContext.assets.open(WORKER_ASSET).bufferedReader().use { it.readText() }
        val scriptName = findFreeWorkerName(accountId)
        val subdomain = ensureSubdomain(accountId)
        val envValue = encodeEnv(uuid, proxyIps, fallbackUrl)
        uploadScript(accountId, scriptName, script, envValue)
        enableWorkersDev(accountId, scriptName)
        CfDeployedWorker(
            host = "$scriptName.$subdomain.workers.dev",
            uuid = uuid,
            scriptName = scriptName,
            accountId = accountId,
        )
    }

    private fun findFreeWorkerName(accountId: String): String {
        repeat(5) {
            val name = randomName(10)
            try {
                sendJson("GET", "/accounts/$accountId/workers/scripts/$name/settings")
            } catch (e: CfApiException) {
                if (e.isAuthError) throw e
                return name
            }
        }
        throw CfApiException("نام آزاد برای Worker پیدا نشد")
    }

    private fun ensureSubdomain(accountId: String): String {
        try {
            val res = sendJson("GET", "/accounts/$accountId/workers/subdomain") as? JSONObject
            val sub = res?.optString("subdomain").orEmpty()
            if (sub.isNotEmpty()) return sub
        } catch (e: CfApiException) {
            if (!e.message.orEmpty().contains("10007")) throw e
        }
        val res = sendJson(
            "PUT",
            "/accounts/$accountId/workers/subdomain",
            JSONObject().put("subdomain", randomName(10)),
        ) as JSONObject
        return res.getString("subdomain")
    }

    private fun uploadScript(accountId: String, scriptName: String, script: String, envValue: String) {
        val metadata = JSONObject()
            .put("main_module", "worker.js")
            .put("compatibility_date", Instant.now().toString().substring(0, 10))
            .put(
                "bindings",
                JSONArray().put(
                    JSONObject()
                        .put("type", "plain_text")
                        .put("name", "ENV")
                        .put("text", envValue),
                ),
            )
            .toString()

        val boundary = "----CfBoundary${randomName(12)}"
        val body = ByteArrayOutputStream().apply {
            write("--$boundary\r\n".toByteArray())
            write("Content-Disposition: form-data; name=\"metadata\"\r\n".toByteArray())
            write("Content-Type: application/json\r\n\r\n".toByteArray())
            write(metadata.toByteArray(Charsets.UTF_8))
            write("\r\n--$boundary\r\n".toByteArray())
            write("Content-Disposition: form-data; name=\"worker.js\"; filename=\"worker.js\"\r\n".toByteArray())
            write("Content-Type: application/javascript+module\r\n\r\n".toByteArray())
            write(script.toByteArray(Charsets.UTF_8))
            write("\r\n--$boundary--\r\n".toByteArray())
        }.toByteArray()

        sendRaw(
            method = "PUT",
            path = "/accounts/$accountId/workers/scripts/$scriptName",
            contentType = "multipart/form-data; boundary=$boundary",
            body = body,
            timeoutMs = 60_000,
        )
    }

    private fun enableWorkersDev(accountId: String, scriptName: String) {
        sendJson(
            "POST",
            "/accounts/$accountId/workers/scripts/$scriptName/subdomain",
            JSONObject().put("enabled", true).put("previews_enabled", false),
        )
    }

    private fun sendJson(method: String, path: String, json: JSONObject? = null): Any? =
        sendRaw(
            method = method,
            path = path,
            contentType = if (json != null) "application/json" else null,
            body = json?.toString()?.toByteArray(Charsets.UTF_8),
        )

    private fun sendRaw(
        method: String,
        path: String,
        contentType: String?,
        body: ByteArray?,
        timeoutMs: Int = 30_000,
    ): Any? {
        val conn = (URL("$BASE$path").openConnection(proxy) as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("Authorization", "Bearer $token")
            if (contentType != null) setRequestProperty("Content-Type", contentType)
            if (body != null) doOutput = true
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            val obj = runCatching { JSONObject(raw) }.getOrNull()
            if (obj?.optBoolean("success") == true) return obj.opt("result")
            if (obj == null && code in 200..299) return null
            val errs = obj?.optJSONArray("errors")
            val msg = if (errs != null && errs.length() > 0) {
                (0 until errs.length()).joinToString("; ") { i ->
                    val e = errs.getJSONObject(i)
                    val c = if (e.has("code")) " (${e.optInt("code")})" else ""
                    "${e.optString("message")}$c"
                }
            } else {
                "Cloudflare API error HTTP $code"
            }
            throw CfApiException(msg)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val BASE = "https://api.cloudflare.com/client/v4"
        private const val WORKER_ASSET = "cloudflare/worker.js"
        private val RNG = SecureRandom()

        fun tokenCreationUrl(): String {
            val perms = JSONArray()
                .put(JSONObject().put("key", "workers_scripts").put("type", "edit"))
                .put(JSONObject().put("key", "page").put("type", "edit"))
                .put(JSONObject().put("key", "dns").put("type", "edit"))
                .put(JSONObject().put("key", "user_details").put("type", "read"))
                .toString()
            val q = "permissionGroupKeys=${URLEncoder.encode(perms, "UTF-8")}&accountId=*&zoneId=all&name=Blackdey-CF"
            return "https://dash.cloudflare.com/profile/api-tokens?$q"
        }

        fun normalizeToken(input: String): String {
            var text = input
            val idx = text.lowercase().lastIndexOf("bearer")
            if (idx >= 0) {
                text = text.substring(idx + 6).trimStart()
                val quote = text.indexOfFirst { it == '"' || it == '\'' }
                if (quote > 0) text = text.substring(0, quote)
            }
            val cleaned = text.replace(Regex("[^A-Za-z0-9_-]"), "")
            if (cleaned.isEmpty()) throw CfApiException("توکن API کلودفلر را وارد کنید")
            if (Regex("^[0-9a-f]{37}$").matches(cleaned)) {
                throw CfApiException("این کلید Global API Key است؛ لطفاً یک API Token بسازید")
            }
            if (cleaned.length < 30) {
                throw CfApiException("فرمت توکن کلودفلر معتبر نیست")
            }
            return cleaned
        }

        fun encodeEnv(uuid: String, proxyIps: List<String>, fallbackUrl: String): String {
            val json = JSONObject()
                .put("v", 1)
                .put("id", uuid)
                .put("pips", JSONArray(proxyIps))
                .put("fb", fallbackUrl)
                .toString()
            return Base64.getEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))
        }

        private fun randomName(len: Int): String {
            val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
            return buildString(len) {
                repeat(len) { append(chars[RNG.nextInt(chars.length)]) }
            }
        }
    }
}

class CfApiException(message: String) : IllegalStateException(message) {
    val isAuthError: Boolean
        get() = message.orEmpty().let { it.contains("(10000)") || it.contains("(9109)") || it.contains("(6003)") }
}

