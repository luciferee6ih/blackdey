package com.uacspoofer.mobile.engine.amnezia

import com.uacspoofer.mobile.profiles.Base64Codec
import org.json.JSONArray
import org.json.JSONObject

/**
 * One AmneziaWG tunnel: a WireGuard config with the AmneziaWG obfuscation settings it carries
 * (junk packets Jc/Jmin/Jmax, padding S1..S4, header ranges H1..H4, signature packets I1..I5).
 *
 * Either one of the user's own configs (a `.conf`, a `wireguard://` link, an Amnezia `vpn://` key,
 * a QR code or a zip of `.conf` files they picked) or one of the built-in pool ([AmneziaPool]).
 */
data class AmneziaConfig(
    val id: String,
    val name: String,
    val privateKey: String,
    /** Interface addresses with prefix, e.g. 10.8.0.2/32. */
    val addresses: List<String>,
    val dns: List<String> = emptyList(),
    val mtu: Int? = null,
    val jc: Int? = null,
    val jmin: Int? = null,
    val jmax: Int? = null,
    /** S1..S4 as numbers (S3/S4 are AmneziaWG 2). */
    val s: List<Int?> = listOf(null, null, null, null),
    /** H1..H4 as written: a number, or a range `a-b` in AmneziaWG 2. */
    val h: List<String?> = listOf(null, null, null, null),
    /** I1..I5 signature packets, as written (`<b 0x…><r 16>…`). */
    val i: List<String?> = listOf(null, null, null, null, null),
    val publicKey: String,
    val presharedKey: String? = null,
    val endpointHost: String,
    val endpointPort: Int,
    val keepalive: Int? = null,
    val countryCode: String? = null,
    val addedAt: Long = 0L,
) {
    /** Any AmneziaWG setting at all (otherwise this is plain WireGuard). */
    val hasObfuscation: Boolean
        get() = (jc ?: 0) > 0 || s.any { (it ?: 0) != 0 } ||
            h.withIndex().any { (n, v) -> v != null && v.trim() != (n + 1).toString() } ||
            i.any { !it.isNullOrBlank() }

    val endpoint: String get() = if (endpointHost.contains(':')) "[$endpointHost]:$endpointPort" else "$endpointHost:$endpointPort"

    /** Never print the private key. */
    override fun toString(): String = "AmneziaConfig($name, $endpoint, obfuscated=$hasObfuscation)"

    /**
     * What the Amnezia core runs (`core/amnezia`): the SOCKS address, the interface and the device
     * in UAPI form with hex keys. [endpointIp] is the server's address, already resolved by the
     * app (the core has no system resolver on Android).
     *
     * @param junkForPlain junk datagrams in front of a config without any AmneziaWG setting. A plain
     *   WireGuard server drops them unread (they are not WireGuard messages), so it is safe against
     *   any server, and the handshake stops looking like WireGuard to a filter. A config with
     *   AmneziaWG settings of its own keeps them untouched.
     * @param ipv4Only IPv6 inside the tunnel blackholes on many networks; without an IPv6 interface
     *   address the core dials IPv4 only.
     */
    fun runtimeJson(socksPort: Int, endpointIp: String, junkForPlain: Boolean, ipv4Only: Boolean): JSONObject {
        val addrs = addresses.let { a -> if (ipv4Only && a.any { !it.contains(':') }) a.filter { !it.contains(':') } else a }
        val resolvers = dns.ifEmpty { DEFAULT_DNS }.filter { !it.contains(':') }.ifEmpty { DEFAULT_DNS }
        val uapi = StringBuilder()
        uapi.append("private_key=").append(hex(privateKey)).append('\n')
        if (hasObfuscation) {
            jc?.let { uapi.append("jc=").append(it).append('\n') }
            jmin?.let { uapi.append("jmin=").append(it).append('\n') }
            jmax?.let { uapi.append("jmax=").append(it).append('\n') }
            s.forEachIndexed { n, v -> if (v != null) uapi.append("s").append(n + 1).append('=').append(v).append('\n') }
            h.forEachIndexed { n, v -> if (v != null) uapi.append("h").append(n + 1).append('=').append(v.trim()).append('\n') }
            i.forEachIndexed { n, v -> if (!v.isNullOrBlank()) uapi.append("i").append(n + 1).append('=').append(v.trim()).append('\n') }
        } else if (junkForPlain) {
            uapi.append("jc=").append(DEFAULT_JC).append('\n')
            uapi.append("jmin=").append(DEFAULT_JMIN).append('\n')
            uapi.append("jmax=").append(DEFAULT_JMAX).append('\n')
        }
        uapi.append("public_key=").append(hex(publicKey)).append('\n')
        presharedKey?.let { uapi.append("preshared_key=").append(hex(it)).append('\n') }
        val ep = if (endpointIp.contains(':')) "[$endpointIp]:$endpointPort" else "$endpointIp:$endpointPort"
        uapi.append("endpoint=").append(ep).append('\n')
        uapi.append("persistent_keepalive_interval=").append(keepalive?.coerceIn(0, 3600) ?: DEFAULT_KEEPALIVE).append('\n')
        // Everything goes through the tunnel: what stays outside (Iranian sites, LAN) is decided
        // by the app's split in front of the core, never by AllowedIPs.
        uapi.append("allowed_ip=0.0.0.0/0\n")
        if (addrs.any { it.contains(':') }) uapi.append("allowed_ip=::/0\n")
        return JSONObject()
            .put("socks", "127.0.0.1:$socksPort")
            .put("addresses", JSONArray(addrs))
            .put("dns", JSONArray(resolvers))
            .put("mtu", mtu ?: DEFAULT_MTU)
            .put("uapi", uapi.toString())
    }

    companion object {
        const val DEFAULT_MTU = 1280
        const val DEFAULT_KEEPALIVE = 25
        const val DEFAULT_JC = 4
        const val DEFAULT_JMIN = 40
        const val DEFAULT_JMAX = 70
        val DEFAULT_DNS = listOf("1.1.1.1", "8.8.8.8")

        /** A 32-byte WireGuard key (base64) as the lowercase hex UAPI wants. */
        fun hex(keyB64: String): String = Base64Codec.decode(keyB64.trim()).also {
            require(it.size == 32) { "key is not 32 bytes" }
        }.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        fun validKey(k: String?): Boolean = k != null && runCatching { Base64Codec.decode(k.trim()).size == 32 }.getOrDefault(false)
    }
}
