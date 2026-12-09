package com.uacspoofer.mobile.engine.foxy.arman

import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

class ArmanApiException(
    val httpStatus: Int,
    override val message: String,
    val errorCode: String = "",
) : IOException("HTTP $httpStatus: $message")

data class ArmanStateInfo(
    val phase: String,
    val message: String = "",
    val since: String = "",
    val retryAt: String = "",
    val code: String = "",
    val address: String = "",
)

data class ArmanProxyInfo(
    val sleepingSince: String = "",
    val upstream: String = "",
    val selectionSource: String = "",
    val wakeError: String = "",
    val wakeErrorCode: String = "",
    val wakeFailedAt: String = "",
    // TODO: confirm exact proxy.country_* and listen field names in internal/service/dashboard_api.go.
    val countryCode: String = "",
    val countryName: String = "",
    val listen: String = "",
)

data class ArmanExitMismatch(
    val chosenCountryCode: String,
    val chosenCountryName: String = "",
    val exitCountryCode: String,
    val exitCountryName: String = "",
)

data class ArmanWarpStatus(
    val available: Boolean = false,
    val on: Boolean = false,
    val only: Boolean = false,
    val chosen: Boolean = false,
    val active: Boolean = false,
    val ready: Boolean = false,
    val starting: Boolean = false,
    val ways: List<String> = emptyList(),
    val sniNames: List<String> = emptyList(),
    val sni: String = "",
)

data class ArmanStatus(
    val version: String = "",
    val canExit: Boolean = false,
    val state: ArmanStateInfo = ArmanStateInfo(phase = ""),
    val proxy: ArmanProxyInfo? = null,
    val exitMismatch: ArmanExitMismatch? = null,
    val warp: ArmanWarpStatus? = null,
    val upstreamProxy: String = "",
    val connectPending: Boolean = false,
    val connectFailure: String = "",
    val autoConnecting: Boolean = false,
    // TODO: confirm exact active_account and account_counts field names in GET /api/status in internal/service/dashboard_api.go.
    val activeAccountId: String = "",
    val activeAccountEmail: String = "",
    val readyAccountCount: Int? = null,
    val raw: JSONObject = JSONObject(),
)

data class ArmanLocation(
    val code: String,
    val name: String,
    val city: String = "",
    val server: String = "",
    val recommended: Boolean = false,
    val pingMs: Int? = null,
    val pingError: String = "",
)

data class ArmanLocationsResponse(
    val locations: List<ArmanLocation>,
    val pingedAt: String = "",
    val pingedThroughWarp: Boolean = false,
)

data class ArmanAccount(
    val id: String,
    val email: String = "",
    val status: String = "",
    val reason: String = "",
    val enabled: Boolean = true,
    val active: Boolean = false,
    val hasPassword: Boolean = false,
    // TODO: confirm exact quota/usage field names on GET /api/accounts items in internal/service/dashboard_api.go.
    val usedBytes: Long? = null,
    val limitBytes: Long? = null,
    val remainingBytes: Long? = null,
    val resetAt: String = "",
    val unlimited: Boolean = false,
)

data class ArmanSignInResponse(
    val id: String = "",
    val step: String = "",
    val message: String = "",
    val error: String = "",
    val errorCode: String = "",
    val passwordAccepted: Boolean = false,
    val captcha: String = "",
    val accountId: String = "",
)

data class ArmanTestResult(
    val ok: Boolean,
    val responseMs: Int? = null,
    val error: String = "",
    val errorCode: String = "",
    val raw: JSONObject = JSONObject(),
)

/**
 * Pure-JVM HTTP client for `arman-vpn-core` dashboard API endpoints documented in
 * `doc/DASHBOARD.md` and `doc/AUTHENTICATION.md`.
 *
 * All connections go directly via [Proxy.NO_PROXY] to a loopback base URL (`127.0.0.1` or `localhost`),
 * authenticated with `X-Local-Token`.
 */
class ArmanApi(
    baseUrl: String,
    private val tokenProvider: () -> String,
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 15_000,
) {
    val baseUrl: String = baseUrl.trimEnd('/')

    init {
        val uri = URI(this.baseUrl)
        val host = uri.host?.lowercase().orEmpty()
        require(uri.scheme == "http" && (host == "127.0.0.1" || host == "localhost")) {
            "ArmanApi must bind strictly to loopback (127.0.0.1 or localhost), got $baseUrl"
        }
    }

    fun status(): ArmanStatus = parseStatus(getJson("/api/status"))

    fun setPower(on: Boolean, auto: Boolean? = null) {
        val body = JSONObject().put("on", on)
        if (auto != null) body.put("auto", auto)
        requestJson("POST", "/api/power", body)
    }

    fun restartProxy() {
        requestJson("POST", "/api/proxy/restart", JSONObject())
    }

    fun exitApp() {
        requestJson("POST", "/api/app/exit", JSONObject())
    }

    fun retryNow() {
        requestJson("POST", "/api/retry", JSONObject())
    }

    fun testConnection(timeoutMs: Int = 45_000): ArmanTestResult {
        val json = requestJson("POST", "/api/test", JSONObject(), readTimeoutOverrideMs = timeoutMs)
        return parseTestResult(json)
    }

    fun refreshDelay() {
        requestRaw("POST", "/api/delay", JSONObject().toString(), readTimeoutMs)
    }

    fun locations(): ArmanLocationsResponse = parseLocations(requestRaw("GET", "/api/locations", null, readTimeoutMs))

    fun pingLocations(
        codes: List<String>? = null,
        fresh: Boolean = false,
        timeoutMs: Int = 130_000,
    ): ArmanLocationsResponse {
        val body = JSONObject()
        if (!codes.isNullOrEmpty()) body.put("codes", JSONArray(codes))
        if (fresh) body.put("fresh", true)
        body.put("stream", false)
        val raw = requestRaw("POST", "/api/locations/ping", body.toString(), timeoutMs)
        return parseLocations(raw)
    }

    /**
     * `country` may be a country code, `"fastest"`, `""` (recommended), or `"warp"`.
     */
    fun setLocation(country: String) {
        requestJson("POST", "/api/location", JSONObject().put("country", country))
    }

    fun accounts(): List<ArmanAccount> = parseAccounts(requestRaw("GET", "/api/accounts", null, readTimeoutMs))

    fun setAccountsOrder(ids: List<String>) {
        requestJson("POST", "/api/accounts/order", JSONObject().put("ids", JSONArray(ids)))
    }

    fun activateAccount(id: String) {
        requestJson("POST", "/api/accounts/${encodeSegment(id)}/activate", JSONObject())
    }

    fun setAccountEnabled(id: String, enabled: Boolean) {
        requestJson("POST", "/api/accounts/${encodeSegment(id)}/enabled", JSONObject().put("enabled", enabled))
    }

    fun refreshAccountQuota(id: String) {
        requestJson("POST", "/api/accounts/${encodeSegment(id)}/refresh", JSONObject())
    }

    fun removeAccount(id: String) {
        requestJson("DELETE", "/api/accounts/${encodeSegment(id)}", null)
    }

    fun startSignIn(email: String, password: String): ArmanSignInResponse {
        val body = JSONObject().put("email", email).put("password", password)
        return parseSignIn(requestJson("POST", "/api/signin", body))
    }

    fun startReauthSignIn(accountId: String): ArmanSignInResponse {
        val body = JSONObject().put("account_id", accountId)
        return parseSignIn(requestJson("POST", "/api/signin", body))
    }

    fun startBrowserSignIn(email: String, sessionToken: String): ArmanSignInResponse {
        val body = JSONObject().put("email", email).put("session_token", sessionToken)
        return parseSignIn(requestJson("POST", "/api/signin/browser", body))
    }

    fun startBrowserSignInProxy(port: Int = 0): String {
        val json = requestJson("POST", "/api/signin/browser/proxy", JSONObject().put("port", port))
        return json.optString("address", "")
    }

    fun stopBrowserSignInProxy() {
        requestJson("DELETE", "/api/signin/browser/proxy", null)
    }

    fun getSignIn(id: String): ArmanSignInResponse {
        val json = getJson("/api/signin/${encodeSegment(id)}")
        return parseSignIn(json, fallbackId = id)
    }

    fun submitSignIn(id: String, value: String): ArmanSignInResponse? {
        val raw = requestRaw(
            "POST",
            "/api/signin/${encodeSegment(id)}",
            JSONObject().put("value", value).toString(),
            readTimeoutMs,
        ).trim()
        if (raw.isEmpty()) return null
        return parseSignIn(JSONObject(raw), fallbackId = id)
    }

    fun cancelSignIn(id: String) {
        requestRaw("DELETE", "/api/signin/${encodeSegment(id)}", null, readTimeoutMs)
    }

    fun getSettings(): JSONObject = getJson("/api/settings")

    fun putSettings(config: JSONObject, dashboardPassword: String? = null): JSONObject {
        val body = JSONObject().put("config", config)
        if (dashboardPassword != null) body.put("dashboard_password", dashboardPassword)
        return requestJson("PUT", "/api/settings", body)
    }

    private fun getJson(path: String): JSONObject {
        val raw = requestRaw("GET", path, null, readTimeoutMs).trim()
        return if (raw.isEmpty()) JSONObject() else JSONObject(raw)
    }

    private fun requestJson(
        method: String,
        path: String,
        body: JSONObject?,
        readTimeoutOverrideMs: Int = readTimeoutMs,
    ): JSONObject {
        val raw = requestRaw(method, path, body?.toString(), readTimeoutOverrideMs).trim()
        return if (raw.isEmpty()) JSONObject() else JSONObject(raw)
    }

    private fun requestRaw(
        method: String,
        path: String,
        bodyJson: String?,
        readTimeoutOverrideMs: Int,
    ): String {
        val conn = (URL(baseUrl + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutOverrideMs
            useCaches = false
            setRequestProperty("Accept", "application/json")
            val token = tokenProvider().trim()
            if (token.isNotEmpty()) {
                setRequestProperty("X-Local-Token", token)
            }
            if (method == "POST" || method == "PUT" || method == "DELETE") {
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            if (bodyJson != null) {
                doOutput = true
                outputStream.use { it.write(bodyJson.toByteArray(Charsets.UTF_8)) }
            }
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw parseError(code, text)
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun encodeSegment(segment: String): String =
        URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

    companion object {
        internal fun parseError(httpStatus: Int, rawBody: String): ArmanApiException {
            val trimmed = rawBody.trim()
            if (trimmed.startsWith("{")) {
                val obj = runCatching { JSONObject(trimmed) }.getOrNull()
                if (obj != null) {
                    val msg = obj.optString("error", "").ifBlank { trimmed }
                    val code = obj.optString("error_code", "")
                    return ArmanApiException(httpStatus, msg, code)
                }
            }
            return ArmanApiException(httpStatus, trimmed.ifBlank { "HTTP $httpStatus" })
        }

        internal fun parseStatus(json: JSONObject): ArmanStatus {
            val stateObj = json.optJSONObject("state") ?: JSONObject()
            val state = ArmanStateInfo(
                phase = stateObj.optString("phase", ""),
                message = stateObj.optString("message", ""),
                since = stateObj.optString("since", ""),
                retryAt = stateObj.optString("retry_at", ""),
                code = stateObj.optString("code", ""),
                address = stateObj.optString("address", ""),
            )
            val proxyObj = json.optJSONObject("proxy")
            val proxy = proxyObj?.let { p ->
                ArmanProxyInfo(
                    sleepingSince = p.optString("sleeping_since", ""),
                    upstream = p.optString("upstream", ""),
                    selectionSource = p.optString("selection_source", ""),
                    wakeError = p.optString("wake_error", ""),
                    wakeErrorCode = p.optString("wake_error_code", ""),
                    wakeFailedAt = p.optString("wake_failed_at", ""),
                    // TODO: confirm proxy.country_code / proxy.country_name / proxy.listen keys in internal/service/dashboard_api.go.
                    countryCode = p.optString("country_code", ""),
                    countryName = p.optString("country_name", ""),
                    listen = p.optString("listen", ""),
                )
            }
            val mismatchObj = json.optJSONObject("exit_mismatch")
            val mismatch = mismatchObj?.let { m ->
                ArmanExitMismatch(
                    chosenCountryCode = m.optString("chosen_country_code", ""),
                    chosenCountryName = m.optString("chosen_country_name", ""),
                    exitCountryCode = m.optString("exit_country_code", ""),
                    exitCountryName = m.optString("exit_country_name", ""),
                )
            }
            val warpObj = json.optJSONObject("warp")
            val warp = warpObj?.let { w ->
                ArmanWarpStatus(
                    available = w.optBoolean("available", false),
                    on = w.optBoolean("on", false),
                    only = w.optBoolean("only", false),
                    chosen = w.optBoolean("chosen", false),
                    active = w.optBoolean("active", false),
                    ready = w.optBoolean("ready", false),
                    starting = w.optBoolean("starting", false),
                    ways = w.optJSONArray("ways").toStringList(),
                    sniNames = w.optJSONArray("sni_names").toStringList(),
                    sni = w.optString("sni", ""),
                )
            }
            // TODO: confirm active_account and account_counts keys in GET /api/status in internal/service/dashboard_api.go.
            val activeObj = json.optJSONObject("active_account")
            val activeAccountId = activeObj?.optString("id", "").orEmpty()
                .ifBlank { json.optString("active_account_id", "") }
            val activeAccountEmail = activeObj?.optString("email", "").orEmpty()
                .ifBlank { json.optString("active_account_email", "") }
            val countsObj = json.optJSONObject("account_counts")
            val readyCount = when {
                countsObj != null && countsObj.has("ready") && !countsObj.isNull("ready") ->
                    countsObj.optInt("ready")
                json.has("ready_accounts") && !json.isNull("ready_accounts") ->
                    json.optInt("ready_accounts")
                else -> null
            }
            return ArmanStatus(
                version = json.optString("version", ""),
                canExit = json.optBoolean("can_exit", false),
                state = state,
                proxy = proxy,
                exitMismatch = mismatch,
                warp = warp,
                upstreamProxy = json.optString("upstream_proxy", ""),
                connectPending = json.optBoolean("connect_pending", false),
                connectFailure = json.optString("connect_failure", ""),
                autoConnecting = json.optBoolean("auto_connecting", false),
                activeAccountId = activeAccountId,
                activeAccountEmail = activeAccountEmail,
                readyAccountCount = readyCount,
                raw = json,
            )
        }

        internal fun parseLocations(rawBody: String): ArmanLocationsResponse {
            val trimmed = rawBody.trim()
            if (trimmed.isEmpty()) return ArmanLocationsResponse(emptyList())
            val array: JSONArray
            val pingedAt: String
            val pingedThroughWarp: Boolean
            if (trimmed.startsWith("[")) {
                array = JSONArray(trimmed)
                pingedAt = ""
                pingedThroughWarp = false
            } else {
                val obj = JSONObject(trimmed)
                // TODO: confirm top-level array key in GET /api/locations ("locations" vs bare array).
                array = obj.optJSONArray("locations") ?: JSONArray()
                pingedAt = obj.optString("pinged_at", "")
                pingedThroughWarp = obj.optBoolean("pinged_through_warp", false)
            }
            val list = buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val pingMs = if (item.has("ping_ms") && !item.isNull("ping_ms")) {
                        item.optInt("ping_ms")
                    } else null
                    add(
                        ArmanLocation(
                            code = item.optString("code", ""),
                            name = item.optString("name", ""),
                            city = item.optString("city", ""),
                            server = item.optString("server", ""),
                            recommended = item.optBoolean("recommended", false),
                            pingMs = pingMs,
                            pingError = item.optString("ping_error", ""),
                        ),
                    )
                }
            }
            return ArmanLocationsResponse(
                locations = list,
                pingedAt = pingedAt,
                pingedThroughWarp = pingedThroughWarp,
            )
        }

        internal fun parseAccounts(rawBody: String): List<ArmanAccount> {
            val trimmed = rawBody.trim()
            if (trimmed.isEmpty()) return emptyList()
            val array = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                // TODO: confirm top-level wrapper key ("accounts") and per-account keys in GET /api/accounts.
                JSONObject(trimmed).optJSONArray("accounts") ?: JSONArray()
            }
            return buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    // TODO: confirm exact quota/usage object & field names on GET /api/accounts in internal/service/dashboard_api.go.
                    val usage = item.optJSONObject("usage") ?: item.optJSONObject("quota") ?: item
                    val usedBytes = usage.optLongOrNull("used_bytes", "used")
                    val limitBytes = usage.optLongOrNull("limit_bytes", "limit")
                    val remainingBytes = usage.optLongOrNull("remaining_bytes", "remaining")
                    val resetAt = usage.optString("reset_at", "").ifBlank {
                        usage.optString("reset", "")
                    }
                    val unlimited = usage.optBoolean("unlimited", false)
                    add(
                        ArmanAccount(
                            id = item.optString("id", ""),
                            email = item.optString("email", ""),
                            status = item.optString("status", ""),
                            reason = item.optString("reason", ""),
                            enabled = item.optBoolean("enabled", true),
                            active = item.optBoolean("active", false),
                            hasPassword = item.optBoolean("has_password", false),
                            usedBytes = usedBytes,
                            limitBytes = limitBytes,
                            remainingBytes = remainingBytes,
                            resetAt = resetAt,
                            unlimited = unlimited,
                        ),
                    )
                }
            }
        }

        internal fun parseSignIn(json: JSONObject, fallbackId: String = ""): ArmanSignInResponse {
            return ArmanSignInResponse(
                // TODO: confirm whether POST /api/signin returns {"id": ...} or full sign-in state object.
                id = json.optString("id", "").ifBlank { fallbackId },
                step = json.optString("step", ""),
                message = json.optString("message", ""),
                error = json.optString("error", ""),
                errorCode = json.optString("error_code", ""),
                passwordAccepted = json.optBoolean("password_accepted", false),
                captcha = json.optString("captcha", ""),
                accountId = json.optString("account_id", ""),
            )
        }

        internal fun parseTestResult(json: JSONObject): ArmanTestResult {
            val error = json.optString("error", "")
            val errorCode = json.optString("error_code", "")
            // TODO: confirm exact boolean/stage field names (e.g. "ok") on POST /api/test in internal/service/dashboard_api.go.
            val ok = if (json.has("ok")) json.optBoolean("ok", false) else error.isBlank() && errorCode.isBlank()
            val responseMs = if (json.has("response_ms") && !json.isNull("response_ms")) {
                json.optInt("response_ms")
            } else null
            return ArmanTestResult(
                ok = ok,
                responseMs = responseMs,
                error = error,
                errorCode = errorCode,
                raw = json,
            )
        }

        private fun JSONObject.optLongOrNull(vararg keys: String): Long? {
            for (key in keys) {
                if (has(key) && !isNull(key)) {
                    return optLong(key)
                }
            }
            return null
        }

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            return buildList(length()) {
                for (i in 0 until length()) {
                    val v = optString(i, "")
                    if (v.isNotEmpty()) add(v)
                }
            }
        }
    }
}
