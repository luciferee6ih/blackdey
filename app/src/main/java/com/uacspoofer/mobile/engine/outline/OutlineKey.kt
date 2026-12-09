package com.uacspoofer.mobile.engine.outline

import com.uacspoofer.mobile.profiles.Base64Codec
import org.json.JSONObject

/**
 * One Outline access key: a Shadowsocks server (AEAD cipher and secret), plus the optional salt
 * prefix Outline keys can carry (`prefix=`, a disguise for the first bytes of each connection).
 *
 * Either one of the user's own keys (an `ss://` key, an Outline `ssconf://` dynamic key, a QR
 * code, a `.txt`/`.json` file or text they pasted) or one of the built-in pool ([OutlinePool]).
 *
 * A dynamic key ([dynamicUrl]) is re-fetched before each connect, so the server behind it can
 * change without the user importing anything again; the fields here are its last fetched copy.
 */
data class OutlineKey(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    /** Lower-case AEAD method, one of [OutlineKeyParser.CIPHERS]. */
    val method: String,
    val secret: String,
    /** Salt prefix as code points 0..255 (one char per byte), or null. */
    val prefix: String? = null,
    /** The `https://` address an `ssconf://` key stands for; null for a static key. */
    val dynamicUrl: String? = null,
    val countryCode: String? = null,
    val addedAt: Long = 0L,
    /** Optional user-chosen origin label (for example [SOURCE_BEEPASS]). */
    val sourceLabel: String? = null,
) {
    val dynamic: Boolean get() = dynamicUrl != null

    val endpoint: String get() = if (host.contains(':')) "[$host]:$port" else "$host:$port"

    /** Never print the secret. */
    override fun toString(): String = "OutlineKey($name, $endpoint, $method, prefix=${prefix != null}, dynamic=$dynamic)"

    fun prefixBytes(): ByteArray? = prefix?.let { p -> ByteArray(p.length) { p[it].code.toByte() } }

    /**
     * What the Outline core runs (`core/outline`): the SOCKS address, the server as `ip:port`
     * ([serverIp] already resolved by the app: the core has no system resolver on Android), the
     * cipher, the secret and the prefix (base64).
     */
    fun runtimeJson(socksPort: Int, serverIp: String): JSONObject {
        val server = if (serverIp.contains(':')) "[$serverIp]:$port" else "$serverIp:$port"
        return JSONObject()
            .put("socks", "127.0.0.1:$socksPort")
            .put("server", server)
            .put("cipher", method)
            .put("secret", secret)
            .put("prefix", prefixBytes()?.let { Base64Codec.encode(it) } ?: "")
    }

    companion object {
        const val SOURCE_BEEPASS = "BeePass"
    }
}
