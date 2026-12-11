package com.uacspoofer.mobile.engine.v2

import org.json.JSONArray
import org.json.JSONObject

/**
 * One of the user's configs, ready for a core. Links and Clash/mihomo proxies are kept as a
 * Clash-style proxy map ([proxy], mihomo's own key names, which every protocol here has a form
 * in); two protocols mihomo does not have use the same shape with their own keys (`naive`,
 * `juicity`). A sing-box JSON import keeps its outbound as is ([box], plus the outbounds it
 * dials through in [boxDeps]). [V2Cores] decides which core runs it.
 */
data class V2Node(
    /** Stable key: the stored entry's id. */
    val id: String,
    val name: String,
    /** Clash type (vless, vmess, trojan, ss, ssr, hysteria, hysteria2, tuic, wireguard, anytls, mieru, socks5, http, ssh, snell, naive, juicity), or the sing-box type of a [box] node. */
    val type: String,
    val server: String,
    val port: Int,
    val proxy: JSONObject? = null,
    val box: JSONObject? = null,
    val boxDeps: List<JSONObject> = emptyList(),
) {
    /** Transport for display ("ws", "grpc", "xhttp", "reality"…). */
    val transport: String
        get() {
            val p = proxy ?: return box?.optJSONObject("transport")?.optString("type").orEmpty()
            val net = p.optString("network")
            val reality = p.optJSONObject("reality-opts") != null
            return listOf(net.takeIf { it.isNotBlank() && it != "tcp" }, "reality".takeIf { reality })
                .filterNotNull().joinToString("+")
        }

    /** "VLESS · ws+reality", for lists and the live log (never credentials). */
    val label: String
        get() = buildString {
            append(V2Protocols.display(type))
            val t = transport
            if (t.isNotBlank()) append(" · ").append(t)
        }

    /** The text stored for this node: a JSON envelope (see [V2Profiles]). */
    fun envelope(): String = when {
        box != null -> JSONObject().put("v2", "box").put("o", box).apply {
            if (boxDeps.isNotEmpty()) put("deps", JSONArray(boxDeps))
        }.toString()
        else -> JSONObject().put("v2", "clash").put("p", proxy).toString()
    }
}

/** Display names and the protocol list the engine claims, in one place. */
object V2Protocols {
    private val NAMES = mapOf(
        "vless" to "VLESS", "vmess" to "VMess", "trojan" to "Trojan", "ss" to "Shadowsocks",
        "shadowsocks" to "Shadowsocks", "ssr" to "ShadowsocksR", "hysteria" to "Hysteria",
        "hysteria2" to "Hysteria2", "tuic" to "TUIC", "wireguard" to "WireGuard", "anytls" to "AnyTLS",
        "shadowtls" to "ShadowTLS", "naive" to "NaiveProxy", "mieru" to "Mieru", "socks5" to "SOCKS",
        "socks" to "SOCKS", "http" to "HTTP", "ssh" to "SSH", "juicity" to "Juicity", "snell" to "Snell",
    )

    fun display(type: String): String = NAMES[type.lowercase()] ?: type.uppercase()

    /** Link schemes [V2Links] reads. */
    val SCHEMES = listOf(
        "vless", "vmess", "trojan", "ss", "ssr", "hysteria", "hysteria2", "hy2", "tuic", "wireguard", "wg",
        "anytls", "naive+https", "naive+quic", "naive", "mierus", "mieru", "socks", "socks5", "socks5h",
        "http", "https", "ssh", "juicity", "snell", "shadowtls",
    )
}

/** JSON helpers shared by the V2 builders. */
internal object V2Json {
    /** Map/List/scalar (from [V2Yaml]) to org.json. */
    fun from(value: Any?): Any? = when (value) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().also { o -> value.forEach { (k, v) -> o.put(k.toString(), from(v)) } }
        is List<*> -> JSONArray().also { a -> value.forEach { a.put(from(it)) } }
        else -> value
    }

    fun strings(value: Any?): List<String> = when (value) {
        null, JSONObject.NULL -> emptyList()
        is JSONArray -> (0 until value.length()).mapNotNull { value.opt(it)?.takeIf { v -> v != JSONObject.NULL }?.toString() }
        is List<*> -> value.mapNotNull { it?.toString() }
        else -> value.toString().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun JSONObject.str(key: String): String = opt(key)?.takeIf { it != JSONObject.NULL }?.toString()?.trim().orEmpty()

    fun JSONObject.int(key: String): Int = when (val v = opt(key)) {
        is Number -> v.toInt()
        is String -> v.trim().toIntOrNull() ?: 0
        else -> 0
    }

    fun JSONObject.bool(key: String): Boolean = when (val v = opt(key)) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> v.trim().lowercase() in setOf("1", "true", "yes", "on")
        else -> false
    }

    fun JSONObject.obj(key: String): JSONObject? = optJSONObject(key)

    /** Puts [value] unless it is blank / zero / false / empty. */
    fun JSONObject.putIf(key: String, value: Any?): JSONObject {
        when (value) {
            null -> Unit
            is String -> if (value.isNotBlank()) put(key, value)
            is Int -> if (value != 0) put(key, value)
            is Long -> if (value != 0L) put(key, value)
            is Boolean -> if (value) put(key, true)
            is JSONArray -> if (value.length() > 0) put(key, value)
            is JSONObject -> if (value.length() > 0) put(key, value)
            is List<*> -> if (value.isNotEmpty()) put(key, JSONArray(value))
            else -> put(key, value)
        }
        return this
    }
}
