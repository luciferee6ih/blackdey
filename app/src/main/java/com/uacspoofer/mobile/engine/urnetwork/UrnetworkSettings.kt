package com.uacspoofer.mobile.engine.urnetwork

/**
 * URnetwork engine settings. The core is URnetwork's own SOCKS5 proxy (urnetwork/proxy ./socks,
 * MPL-2.0) run as liburnetwork.so; it signs in to the user's own URnetwork account and serves a
 * loopback SOCKS5. Sign-in is one of: account (email or phone) + password, an auth code, or a
 * network JWT. Nothing ships with the app. Its servers are often slow or unreachable from Iran,
 * so the engine can also ride on DIRECT UAC (the URnetwork row's «از روی DIRECT» option).
 */
object UrnetworkSettings {
    const val LIB = "liburnetwork.so"
    const val FIELD_USER = "user"
    const val FIELD_PASSWORD = "password"
    const val FIELD_AUTH_CODE = "auth_code"
    const val FIELD_JWT = "jwt"
    const val FIELD_COUNTRY = "country"

    /** Null when usable, else what is missing (Persian, shown on the page and in the log). */
    fun problem(user: String, password: String, authCode: String, jwt: String): String? = when {
        jwt.isNotBlank() || authCode.isNotBlank() -> null
        user.isBlank() && password.isBlank() -> "حساب URnetwork خودتان را وارد کنید (ایمیل و رمز، یا کد ورود)"
        user.isBlank() -> "ایمیل یا شمارهٔ حساب URnetwork را وارد کنید"
        password.isBlank() -> "رمز حساب URnetwork را وارد کنید"
        else -> null
    }

    /**
     * Command line for the core: the SOCKS5 address and one way of signing in (JWT, then auth
     * code, then account + password), plus an optional exit country. Secrets go in [env], never
     * argv, so they do not show in the process list or the live log.
     */
    fun args(port: Int, country: String): List<String> = buildList {
        add("--addr=127.0.0.1:$port")
        country.trim().takeIf { it.isNotEmpty() }?.let { add("--country=$it") }
    }

    fun env(user: String, password: String, authCode: String, jwt: String, upstreamPort: Int): Map<String, String> = buildMap {
        when {
            jwt.isNotBlank() -> put("JWT", jwt.trim())
            authCode.isNotBlank() -> put("AUTH_CODE", authCode.trim())
            else -> { put("USER_AUTH", user.trim()); put("PASSWORD", password) }
        }
        // Over DIRECT UAC: Go's HTTP and WebSocket dialers honour these for the API and platform
        // connections (socks5 scheme); peer-to-peer paths that ignore them fall back to the relay.
        if (upstreamPort > 0) {
            val proxy = "socks5://127.0.0.1:$upstreamPort"
            put("HTTPS_PROXY", proxy); put("HTTP_PROXY", proxy); put("ALL_PROXY", proxy)
            put("NO_PROXY", "127.0.0.1,localhost")
        }
    }

    fun key(user: String, authCode: String, jwt: String, country: String): String =
        "urnetwork:" + (listOf(user.trim(), authCode.isNotBlank().toString(), jwt.isNotBlank().toString(), country.trim()).joinToString("|")).hashCode().toUInt().toString(16)
}
