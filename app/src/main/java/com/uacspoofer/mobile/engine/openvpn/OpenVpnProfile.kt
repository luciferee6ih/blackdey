package com.uacspoofer.mobile.engine.openvpn

import org.json.JSONArray
import org.json.JSONObject

/**
 * One OpenVPN client profile, reduced to what the OpenVPN core runs (`core/openvpn`): the first
 * `remote`, the transport, the data-channel cipher and HMAC digest, the compression framing and the
 * inline credentials (`<ca>`, `<cert>`/`<key>` and/or `<auth-user-pass>`).
 *
 * Either one of the user's own `.ovpn` files or a server of the public VPN Gate list
 * ([OpenVpnGateList]), whose rows carry a complete inline profile each.
 */
data class OpenVpnProfile(
    val id: String,
    val name: String,
    val remoteHost: String,
    val port: Int,
    /** "tcp" or "udp". */
    val proto: String,
    val ca: String,
    val cert: String = "",
    val key: String = "",
    val username: String = "",
    val password: String = "",
    /** AES-128/192/256-CBC or -GCM. */
    val cipher: String = DEFAULT_CIPHER,
    /** SHA1, SHA256 or SHA512 (HMAC of the CBC data channel). */
    val auth: String = DEFAULT_AUTH,
    /** "" (none), "empty" (bare `compress`), "stub" or "lzo-no". */
    val compress: String = "",
    val countryCode: String? = null,
    val addedAt: Long = 0L,
) {
    val endpoint: String get() = if (remoteHost.contains(':')) "[$remoteHost]:$port" else "$remoteHost:$port"

    val usesCertificate: Boolean get() = cert.isNotBlank() && key.isNotBlank()

    /** Never print key material or the password. */
    override fun toString(): String = "OpenVpnProfile($name, $endpoint/$proto, $cipher/$auth)"

    /**
     * What the OpenVPN core runs. [remoteIp] is the server address already resolved by the app
     * (the core has no system resolver on Android).
     */
    fun runtimeJson(socksPort: Int, remoteIp: String, handshakeSeconds: Int, verbose: Boolean = false): JSONObject =
        JSONObject()
            .put("socks", "127.0.0.1:$socksPort")
            .put("remote", remoteIp)
            .put("port", port)
            .put("proto", proto)
            .put("ca", ca)
            .put("cert", cert)
            .put("key", key)
            .put("user", username)
            .put("pass", password)
            .put("cipher", cipher)
            .put("auth", auth)
            .put("compress", compress)
            .put("dns", JSONArray(DEFAULT_DNS))
            .put("mtu", DEFAULT_MTU)
            .put("handshakeSeconds", handshakeSeconds)
            .put("verbose", verbose)

    companion object {
        const val DEFAULT_CIPHER = "AES-128-CBC"
        const val DEFAULT_AUTH = "SHA1"
        /** Stack MTU inside the tunnel; leaves room for the OpenVPN framing on a 1500 link. */
        const val DEFAULT_MTU = 1400
        val DEFAULT_DNS = listOf("1.1.1.1", "8.8.8.8")
        val SUPPORTED_CIPHERS = listOf("AES-128-CBC", "AES-192-CBC", "AES-256-CBC", "AES-128-GCM", "AES-192-GCM", "AES-256-GCM")
        val SUPPORTED_AUTH = listOf("SHA1", "SHA256", "SHA512")
    }
}
