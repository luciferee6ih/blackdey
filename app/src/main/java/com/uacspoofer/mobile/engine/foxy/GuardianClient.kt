package com.uacspoofer.mobile.engine.foxy

import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

const val GUARDIAN_ENDPOINT_DEFAULT = "https://vpn.mozilla.org"
private const val TAG = "GuardianClient"
private val guardianUserAgent: String
    get() = FoxyRemoteConfig.current.guardian.headers["User-Agent"]
        ?: FirefoxAccountHeaders.controlPlaneUserAgent

class GuardianHttpError(
    message: String,
    val statusCode: Int? = null,
    val retryAfterMs: Long? = null,
) : Exception(message)

class QuotaExceededError(
    message: String,
    val quotaMax: Long? = null,
    val quotaRemaining: Long? = 0L,
    val quotaReset: Long? = null,
) : Exception(message)

class TokenInvalidError(message: String) : Exception(message)

data class ProxyPass(
    val token: String,
    val expiresAtEpochSeconds: Long?,
    val quotaMax: Long? = null,
    val quotaRemaining: Long? = null,
    val quotaReset: Long? = null,
    /** Allowance read from the same response's headers, when Mozilla sent them. */
    val usage: FoxyQuota? = null,
) {
    override fun toString() = "ProxyPass(expiresAtEpochSeconds=$expiresAtEpochSeconds)"
}

class GuardianClient(
    private val challengeSolver: FastlyChallengeSolver =
        FastlyChallengeSolver(ControlPlaneHttp.cookieJar)
) {

    suspend fun fetchProxyPass(endpoint: String, accessToken: String): ProxyPass =
        withTimeout(120_000L) {
            withContext(Dispatchers.IO) {
                val url =
                    if (endpoint == GUARDIAN_ENDPOINT_DEFAULT || endpoint.isBlank()) {
                        FoxyRemoteConfig.current.endpoints.guardian.token
                    } else {
                        "${endpoint.trimEnd('/')}/api/v1/fpn/token"
                    }
                authorizedRequest("GET", url, accessToken).use { resp ->
                    when (resp.code) {
                        401,
                        403 -> throw TokenInvalidError("access token was rejected by Guardian")
                        429 -> {
                            val remaining = resp.header("X-Quota-Remaining")?.trim()?.toLongOrNull()
                                ?: resp.header("Quota-Remaining")?.trim()?.toLongOrNull()
                            if (remaining != null && remaining <= 0L) {
                                throw QuotaExceededError(
                                    "account proxy quota exceeded",
                                    quotaMax = resp.header("X-Quota-Limit")?.trim()?.toLongOrNull()
                                        ?: resp.header("Quota-Limit")?.trim()?.toLongOrNull(),
                                    quotaRemaining = 0L,
                                    quotaReset = FoxyQuota.parseReset(
                                        resp.header("X-Quota-Reset") ?: resp.header("Quota-Reset"),
                                    ),
                                )
                            } else {
                                throw GuardianHttpError(
                                    "Guardian rate limited the request; retry later",
                                    429,
                                    retryAfterMillis(resp.header("Retry-After")),
                                )
                            }
                        }
                    }
                    val text = resp.body?.readBoundedText().orEmpty()
                    if (resp.code != 200) {
                        throw GuardianHttpError(
                            "failed to fetch proxy pass: HTTP ${resp.code}",
                            resp.code,
                            retryAfterMillis(resp.header("Retry-After")),
                        )
                    }
                    val body = JSONObject(text)
                    val token = body.optString("token", "")
                    if (token.isBlank())
                        throw GuardianHttpError("proxy pass response did not contain a valid token")
                    val expiresAt =
                        body.optLong("expires_at", 0L).takeIf { it > 0 }
                            ?: jwtExpiryEpochSeconds(token)

                    ProxyPass(
                        token = token,
                        expiresAtEpochSeconds = expiresAt,
                        quotaMax = resp.header("X-Quota-Limit")?.trim()?.toLongOrNull()
                            ?: resp.header("Quota-Limit")?.trim()?.toLongOrNull(),
                        quotaRemaining = resp.header("X-Quota-Remaining")?.trim()?.toLongOrNull()
                            ?: resp.header("Quota-Remaining")?.trim()?.toLongOrNull(),
                        quotaReset = FoxyQuota.parseReset(
                            resp.header("X-Quota-Reset") ?: resp.header("Quota-Reset"),
                        ),
                        usage = FoxyQuota.fromHeaders({ name -> resp.header(name) }, System.currentTimeMillis()),
                    )
                }
            }
        }

    /**
     * The allowance only, without minting a pass: a HEAD on the token endpoint, which answers
     * with the same quota headers (what Firefox itself does to show usage). Null when Mozilla
     * sent no usable headers or the request failed; never throws except on cancellation.
     */
    suspend fun fetchProxyUsage(endpoint: String, accessToken: String): FoxyQuota? =
        try {
            withTimeout(30_000L) {
                withContext(Dispatchers.IO) {
                    val url =
                        if (endpoint == GUARDIAN_ENDPOINT_DEFAULT || endpoint.isBlank()) {
                            FoxyRemoteConfig.current.endpoints.guardian.token
                        } else {
                            "${endpoint.trimEnd('/')}/api/v1/fpn/token"
                        }
                    authorizedRequest("HEAD", url, accessToken).use { resp ->
                        if (resp.code != 200 && resp.code != 429) null
                        else FoxyQuota.fromHeaders({ name -> resp.header(name) }, System.currentTimeMillis())
                    }
                }
            }
        } catch (cancellation: CancellationException) {
            if (cancellation is kotlinx.coroutines.TimeoutCancellationException) null else throw cancellation
        } catch (_: Exception) {
            null
        }

    suspend fun fetchUserInfo(endpoint: String, accessToken: String): Entitlement =
        withTimeout(120_000L) {
            withContext(Dispatchers.IO) {
                var pass: ProxyPass? = null
                var quotaExceeded: QuotaExceededError? = null
                var passFailure: Exception? = null
                try {
                    pass = fetchProxyPass(endpoint, accessToken)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (invalid: TokenInvalidError) {
                    try {
                        activateGuardian(endpoint, accessToken)
                        pass = fetchProxyPass(endpoint, accessToken)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Exception) {
                    }
                } catch (exceeded: QuotaExceededError) {
                    quotaExceeded = exceeded
                } catch (e: Exception) {
                    passFailure = e
                    AppLogger.w(TAG, "could not fetch proxy pass for quota", e)
                }

                val statusUrl =
                    if (endpoint == GUARDIAN_ENDPOINT_DEFAULT || endpoint.isBlank()) {
                        FoxyRemoteConfig.current.endpoints.guardian.status
                    } else {
                        "${endpoint.trimEnd('/')}/api/v1/fpn/status"
                    }
                val statusEntitlement =
                    try {
                        authorizedRequest("GET", statusUrl, accessToken).use { resp ->
                            if (resp.code == 200) {
                                val text = resp.body?.readBoundedText().orEmpty()
                                parseEntitlement(JSONObject(text))
                            } else null
                        }
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Exception) {
                        null
                    }

                val remaining =
                    pass?.quotaRemaining
                        ?: quotaExceeded?.quotaRemaining
                        ?: statusEntitlement?.quotaRemaining
                val max =
                    pass?.quotaMax
                        ?: quotaExceeded?.quotaMax
                        ?: statusEntitlement?.maxBytes

                if (pass == null && quotaExceeded == null && statusEntitlement == null) {
                    if (passFailure != null) throw passFailure
                    throw GuardianHttpError("could not obtain entitlement from Guardian")
                }

                val limited =
                    if (remaining != null || max != null) true
                    else (statusEntitlement?.limitedBandwidth ?: true)

                Entitlement(
                    maxBytes = max,
                    limitedBandwidth = limited,
                    quotaRemaining = remaining,
                )
            }
        }

    suspend fun activateGuardian(endpoint: String, accessToken: String): Entitlement =
        withTimeout(120_000L) {
            withContext(Dispatchers.IO) {
                val url =
                    if (endpoint == GUARDIAN_ENDPOINT_DEFAULT || endpoint.isBlank()) {
                        FoxyRemoteConfig.current.endpoints.guardian.activate
                    } else {
                        "${endpoint.trimEnd('/')}/api/v1/fpn/activate"
                    }
                authorizedRequest("POST", url, accessToken).use { resp ->
                    val text = resp.body?.readBoundedText().orEmpty()
                    if (resp.code != 200) {
                        throw GuardianHttpError(
                            "failed to activate guardian entitlement: HTTP ${resp.code}",
                            resp.code,
                            retryAfterMillis(resp.header("Retry-After")),
                        )
                    }
                    parseEntitlement(JSONObject(text))
                }
            }
        }

    private fun parseEntitlement(body: JSONObject): Entitlement {
        val max = when {
            body.has("maxBytes") && !body.isNull("maxBytes") -> body.optLong("maxBytes", -1L).takeIf { it >= 0 }
            body.has("max_bytes") && !body.isNull("max_bytes") -> body.optLong("max_bytes", -1L).takeIf { it >= 0 }
            body.has("quota_limit") && !body.isNull("quota_limit") -> body.optLong("quota_limit", -1L).takeIf { it >= 0 }
            else -> null
        }
        val remaining = when {
            body.has("quota_remaining") && !body.isNull("quota_remaining") -> body.optLong("quota_remaining", -1L).takeIf { it >= 0 }
            body.has("quotaRemaining") && !body.isNull("quotaRemaining") -> body.optLong("quotaRemaining", -1L).takeIf { it >= 0 }
            else -> null
        }
        val limited = body.optBoolean("limited_bandwidth", body.optBoolean("limitedBandwidth", max != null || remaining != null))
        return Entitlement(
            maxBytes = max,
            limitedBandwidth = limited,
            quotaRemaining = remaining,
        )
    }

    private suspend fun authorizedRequest(
        method: String,
        url: String,
        accessToken: String,
    ): Response {
        val origin = url.toHttpUrl().let { "${it.scheme}://${it.host}" }

        fun buildRequest(): Request {
            val builder = Request.Builder().url(url)
            val headers = FoxyRemoteConfig.current.guardian.headers
            for ((key, value) in headers) {
                builder.header(key, value)
            }
            builder.header("Authorization", "Bearer $accessToken")
            if (method == "POST") builder.post(ByteArray(0).toRequestBody(null))
            if (method == "HEAD") builder.head()
            return builder.build()
        }
        // The phone's own network first; when Mozilla is unreachable there (filtered), the same
        // request through the tunnel Blackdey has up, so a pass can still be minted and renewed.
        var http = ControlPlaneHttp.client
        var response = try {
            http.newCall(buildRequest()).awaitResponse()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (network: java.io.IOException) {
            val tunnel = ControlPlaneHttp.viaTunnel() ?: throw network
            AppLogger.w(TAG, "Guardian unreachable on the phone network; retrying through the tunnel")
            MozillaReach.invalidate()
            http = tunnel
            tunnel.newCall(buildRequest()).awaitResponse()
        }
        var attempts = 1
        while (response.code == 406 && attempts < 5) {
            val challengedBody = response.use { it.body?.readBoundedText().orEmpty() }
            try {
                challengeSolver.solveAndInstall(challengedBody, origin, guardianUserAgent)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (solveFailure: Exception) {
                AppLogger.w(TAG, "could not solve the Fastly challenge", solveFailure)
                FoxyRemoteConfig.triggerRefresh()
                throw GuardianHttpError(
                    "Mozilla's bot protection rejected this request (HTTP 406) and the challenge " +
                        "could not be solved automatically (${solveFailure.message.orEmpty()}). " +
                        "Try again later or on another network.",
                    406,
                )
            }
            response = http.newCall(buildRequest()).awaitResponse()
            attempts++
        }
        if (response.code == 406) {
            FoxyRemoteConfig.triggerRefresh()
        }
        return response
    }
}

internal fun jwtExpiryEpochSeconds(token: String, nowSeconds: Long = System.currentTimeMillis() / 1_000L): Long? {
    val parts = token.split('.')
    if (parts.size < 2) return null
    val payload =
        runCatching {
                var b64 = parts[1]
                while (b64.length % 4 != 0) b64 += "="
                String(
                    android.util.Base64.decode(
                        b64,
                        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP,
                    ),
                    Charsets.UTF_8,
                )
            }
            .getOrNull() ?: return null
    return runCatching {
        val json = JSONObject(payload)
        val exp = json.optLong("exp", 0L)
        if (exp <= 0L) return@runCatching null
        val iat = json.optLong("iat", 0L)
        val nbf = json.optLong("nbf", 0L)
        val start = when {
            nbf > 0L -> nbf
            iat > 0L -> iat
            else -> 0L
        }
        if (start > 0L && exp > start) {
            val offset = nowSeconds - start
            if (kotlin.math.abs(offset) > 60L) {
                nowSeconds + (exp - start)
            } else {
                exp
            }
        } else {
            exp
        }
    }.getOrNull()
}
