package com.uacspoofer.mobile.engine.v2

import com.uacspoofer.mobile.engine.v2.V2Json.bool
import com.uacspoofer.mobile.engine.v2.V2Json.int
import com.uacspoofer.mobile.engine.v2.V2Json.obj
import com.uacspoofer.mobile.engine.v2.V2Json.putIf
import com.uacspoofer.mobile.engine.v2.V2Json.str
import org.json.JSONArray
import org.json.JSONObject

/**
 * Clash-style proxy map ([V2Node.proxy]) to a sing-box 1.14 outbound (or a WireGuard endpoint).
 * Returns null for what sing-box cannot carry, so [V2Cores] hands it to mihomo instead: SSR,
 * Mieru, Snell, VLESS over XHTTP or with VLESS encryption, TCP with the HTTP header, Hysteria
 * over faketcp / wechat-video, and NaiveProxy when the core was built without it.
 */
object V2SingBox {
    /** One converted node: its main outbound (or endpoint) and the outbounds it dials through. */
    data class Out(val main: JSONObject, val extra: List<JSONObject> = emptyList(), val endpoint: Boolean = false)

    /** TCP-over-TLS protocols that can take TLS fragmentation and multiplexing. */
    private val STREAM_TYPES = setOf("vless", "vmess", "trojan", "anytls", "http", "shadowsocks")
    private val MUX_TYPES = setOf("vless", "vmess", "trojan", "shadowsocks")

    fun convertible(node: V2Node, naive: Boolean = true): Boolean =
        node.box != null || node.proxy?.let { runCatching { convert(it, "x", naive) }.getOrNull() } != null

    /**
     * [p] as tag [tag]; null when sing-box has no form of it. [naive]: whether the core has the
     * NaiveProxy outbound (cgo build with cronet).
     */
    fun convert(p: JSONObject, tag: String, naive: Boolean = true): Out? {
        val type = p.str("type").lowercase()
        val server = p.str("server")
        val port = p.int("port")
        if (server.isBlank()) return null
        fun base(t: String) = JSONObject().put("type", t).put("tag", tag).put("server", server).put("server_port", port)
        return when (type) {
            "vless" -> {
                if (p.str("encryption").let { it.isNotBlank() && it != "none" }) return null
                val o = base("vless").put("uuid", p.str("uuid")).putIf("flow", p.str("flow"))
                if (!stream(o, p)) return null
                o.put("packet_encoding", p.str("packet-encoding").ifBlank { "xudp" })
                Out(o)
            }
            "vmess" -> {
                val o = base("vmess").put("uuid", p.str("uuid")).put("security", p.str("cipher").ifBlank { "auto" })
                    .putIf("alter_id", p.int("alterId"))
                if (!stream(o, p)) return null
                p.str("packet-encoding").takeIf { it.isNotBlank() }?.let { o.put("packet_encoding", it) }
                Out(o)
            }
            "trojan" -> {
                val o = base("trojan").put("password", p.str("password"))
                if (!stream(o, p, defaultTls = !p.has("tls") || p.bool("tls"))) return null
                Out(o)
            }
            "ss", "shadowsocks" -> shadowsocks(p, tag, ::base)
            "hysteria" -> {
                if (p.str("protocol").let { it.isNotBlank() && it != "udp" }) return null
                val o = base("hysteria")
                    .putIf("auth_str", p.str("auth-str").ifBlank { p.str("auth_str") })
                    .putIf("obfs", p.str("obfs"))
                    .put("up_mbps", mbps(p.str("up"), 10))
                    .put("down_mbps", mbps(p.str("down"), 50))
                hop(o, p)
                o.put("tls", tls(p, forceOn = true, alpnDefault = listOf("hysteria")))
                Out(o)
            }
            "hysteria2" -> {
                val o = base("hysteria2").putIf("password", p.str("password"))
                if (p.str("obfs").isNotBlank()) {
                    o.put("obfs", JSONObject().put("type", p.str("obfs")).put("password", p.str("obfs-password")))
                }
                mbps(p.str("up"), 0).takeIf { it > 0 }?.let { o.put("up_mbps", it) }
                mbps(p.str("down"), 0).takeIf { it > 0 }?.let { o.put("down_mbps", it) }
                hop(o, p)
                o.put("tls", tls(p, forceOn = true, alpnDefault = listOf("h3")))
                Out(o)
            }
            "tuic" -> {
                val o = base("tuic").put("uuid", p.str("uuid")).put("password", p.str("password"))
                    .put("congestion_control", p.str("congestion-controller").ifBlank { "bbr" }.let { if (it == "new-reno") "new_reno" else it })
                    .put("udp_relay_mode", p.str("udp-relay-mode").ifBlank { "native" })
                    .putIf("zero_rtt_handshake", p.bool("reduce-rtt"))
                o.put("tls", tls(p, forceOn = true, alpnDefault = listOf("h3")).apply { if (p.bool("disable-sni")) remove("server_name") })
                Out(o)
            }
            "wireguard" -> wireguard(p, tag)
            "anytls" -> {
                val o = base("anytls").put("password", p.str("password"))
                o.put("tls", tls(p, forceOn = true))
                Out(o)
            }
            "socks5", "socks" -> {
                val o = base("socks").put("version", "5").putIf("username", p.str("username")).putIf("password", p.str("password"))
                if (p.bool("tls")) return null
                Out(o)
            }
            "http" -> {
                val o = base("http").putIf("username", p.str("username")).putIf("password", p.str("password"))
                if (p.bool("tls")) o.put("tls", tls(p, forceOn = true))
                Out(o)
            }
            "ssh" -> {
                val o = base("ssh").put("user", p.str("username").ifBlank { "root" }).putIf("password", p.str("password"))
                p.str("private-key").takeIf { it.isNotBlank() }?.let { o.put("private_key", it) }
                o.putIf("private_key_passphrase", p.str("private-key-passphrase"))
                V2Json.strings(p.opt("host-key")).takeIf { it.isNotEmpty() }?.let { o.put("host_key", JSONArray(it)) }
                Out(o)
            }
            "naive" -> {
                if (!naive) return null
                val o = base("naive").putIf("username", p.str("username")).putIf("password", p.str("password"))
                if (p.bool("quic")) o.put("quic", true)
                o.put("tls", JSONObject().put("enabled", true).putIf("server_name", p.str("sni")))
                Out(o)
            }
            else -> null // ssr, mieru, snell, juicity, and anything unknown
        }
    }

    /** TLS + transport keys of VLESS / VMess / Trojan; false when the transport has no sing-box form. */
    private fun stream(o: JSONObject, p: JSONObject, defaultTls: Boolean = false): Boolean {
        val transport = when (p.str("network").lowercase().ifBlank { "tcp" }) {
            "tcp" -> null
            "ws" -> {
                val ws = p.obj("ws-opts") ?: JSONObject()
                val host = ws.obj("headers")?.str("Host").orEmpty().ifBlank { ws.obj("headers")?.str("host").orEmpty() }
                    .ifBlank { p.obj("ws-headers")?.str("Host").orEmpty() }
                if (ws.bool("v2ray-http-upgrade")) {
                    JSONObject().put("type", "httpupgrade").putIf("host", host).put("path", ws.str("path").ifBlank { "/" })
                } else {
                    JSONObject().put("type", "ws").put("path", ws.str("path").ifBlank { "/" }).apply {
                        if (host.isNotBlank()) put("headers", JSONObject().put("Host", host))
                        if (ws.int("max-early-data") > 0) {
                            put("max_early_data", ws.int("max-early-data"))
                            put("early_data_header_name", ws.str("early-data-header-name").ifBlank { "Sec-WebSocket-Protocol" })
                        }
                    }
                }
            }
            "grpc" -> JSONObject().put("type", "grpc").put("service_name", p.obj("grpc-opts")?.str("grpc-service-name").orEmpty())
            "h2" -> {
                val h2 = p.obj("h2-opts") ?: JSONObject()
                JSONObject().put("type", "http").put("path", h2.str("path").ifBlank { "/" }).apply {
                    V2Json.strings(h2.opt("host")).takeIf { it.isNotEmpty() }?.let { put("host", JSONArray(it)) }
                }
            }
            "quic" -> JSONObject().put("type", "quic")
            else -> return false // xhttp, http (TCP header), kcp…
        }
        transport?.let { o.put("transport", it) }
        if (defaultTls || p.bool("tls") || p.obj("reality-opts") != null) o.put("tls", tls(p, forceOn = true))
        return true
    }

    /** TLS block from Clash keys (servername / sni, skip-cert-verify, alpn, client-fingerprint, reality-opts). */
    internal fun tls(p: JSONObject, forceOn: Boolean, alpnDefault: List<String> = emptyList()): JSONObject {
        val t = JSONObject().put("enabled", forceOn || p.bool("tls"))
        t.putIf("server_name", p.str("servername").ifBlank { p.str("sni") })
        if (p.bool("skip-cert-verify")) t.put("insecure", true)
        val alpn = V2Json.strings(p.opt("alpn")).ifEmpty { alpnDefault }
        if (alpn.isNotEmpty()) t.put("alpn", JSONArray(alpn))
        val fp = p.str("client-fingerprint")
        val reality = p.obj("reality-opts")
        if (fp.isNotBlank() || reality != null) {
            t.put("utls", JSONObject().put("enabled", true).put("fingerprint", fpName(fp.ifBlank { "chrome" })))
        }
        if (reality != null) {
            t.put("reality", JSONObject().put("enabled", true).put("public_key", reality.str("public-key")).putIf("short_id", reality.str("short-id")))
        }
        return t
    }

    private fun fpName(fp: String): String = when (fp.lowercase()) {
        "chrome", "firefox", "edge", "safari", "360", "qq", "ios", "android", "random", "randomized" -> fp.lowercase()
        else -> "chrome"
    }

    private fun mbps(raw: String, default: Int): Int =
        Regex("\\d+").find(raw)?.value?.toIntOrNull()?.let { n -> if (raw.contains("gbps", ignoreCase = true)) n * 1000 else n } ?: default

    /** Hysteria port hopping: "20000-30000,443" to server_ports ["20000:30000", "443:443"]. */
    private fun hop(o: JSONObject, p: JSONObject) {
        val ports = p.str("ports")
        if (ports.isBlank()) return
        val list = ports.split(',', '/').map { it.trim() }.filter { it.isNotEmpty() }.map { r ->
            if ('-' in r) r.replace('-', ':') else "$r:$r"
        }
        o.put("server_ports", JSONArray(list))
        o.remove("server_port")
        p.str("hop-interval").takeIf { it.isNotBlank() }?.let { o.put("hop_interval", if (it.all(Char::isDigit)) "${it}s" else it) }
    }

    private fun shadowsocks(p: JSONObject, tag: String, base: (String) -> JSONObject): Out? {
        val o = base("shadowsocks").put("method", p.str("cipher")).put("password", p.str("password"))
        if (p.bool("udp-over-tcp")) o.put("udp_over_tcp", JSONObject().put("enabled", true).put("version", 2))
        val opts = p.obj("plugin-opts") ?: JSONObject()
        return when (p.str("plugin").lowercase()) {
            "" -> Out(o)
            "obfs" -> {
                o.put("plugin", "obfs-local")
                o.put("plugin_opts", "obfs=${opts.str("mode").ifBlank { "http" }}" + opts.str("host").let { if (it.isBlank()) "" else ";obfs-host=$it" })
                Out(o)
            }
            "v2ray-plugin" -> {
                if (opts.str("mode").let { it.isNotBlank() && it != "websocket" }) return null
                val parts = mutableListOf("mode=websocket")
                if (opts.bool("tls")) parts.add("tls")
                opts.str("host").takeIf { it.isNotBlank() }?.let { parts.add("host=$it") }
                opts.str("path").takeIf { it.isNotBlank() }?.let { parts.add("path=$it") }
                if (opts.bool("mux")) parts.add("mux=1")
                o.put("plugin", "v2ray-plugin").put("plugin_opts", parts.joinToString(";"))
                Out(o)
            }
            "shadow-tls" -> {
                // ShadowTLS carries the Shadowsocks stream: ss dials through a shadowtls outbound.
                val stlsTag = "$tag-stls"
                val stls = JSONObject().put("type", "shadowtls").put("tag", stlsTag)
                    .put("server", p.str("server")).put("server_port", p.int("port"))
                    .put("version", opts.int("version").takeIf { it in 1..3 } ?: 3)
                    .putIf("password", opts.str("password"))
                    .put(
                        "tls",
                        JSONObject().put("enabled", true).put("server_name", opts.str("host"))
                            .put("utls", JSONObject().put("enabled", true).put("fingerprint", fpName(p.str("client-fingerprint").ifBlank { "chrome" }))),
                    )
                o.remove("server")
                o.remove("server_port")
                o.put("detour", stlsTag)
                Out(o, listOf(stls))
            }
            else -> null
        }
    }

    private fun wireguard(p: JSONObject, tag: String): Out {
        val address = JSONArray()
        p.str("ip").takeIf { it.isNotBlank() }?.let { address.put(if ('/' in it) it else "$it/32") }
        p.str("ipv6").takeIf { it.isNotBlank() }?.let { address.put(if ('/' in it) it else "$it/128") }
        val peer = JSONObject()
            .put("address", p.str("server"))
            .put("port", p.int("port"))
            .put("public_key", p.str("public-key"))
            .putIf("pre_shared_key", p.str("pre-shared-key"))
            .put("allowed_ips", JSONArray(V2Json.strings(p.opt("allowed-ips")).ifEmpty { listOf("0.0.0.0/0", "::/0") }))
        p.optJSONArray("reserved")?.let { if (it.length() == 3) peer.put("reserved", it) }
        p.int("persistent-keepalive").takeIf { it > 0 }?.let { peer.put("persistent_keepalive_interval", it) }
        val e = JSONObject().put("type", "wireguard").put("tag", tag)
            .put("address", address)
            .put("private_key", p.str("private-key"))
            .put("peers", JSONArray().put(peer))
            .put("mtu", p.int("mtu").takeIf { it > 0 } ?: 1408)
        return Out(e, endpoint = true)
    }

    /** Fragment the TLS ClientHello (and/or TLS records) of a TCP+TLS outbound; Reality and QUIC are left alone. */
    fun applyFragment(o: JSONObject, mode: String, delayMs: Int) {
        if (mode == V2Settings.FRAGMENT_OFF) return
        if (o.optString("type") !in STREAM_TYPES) return
        val t = o.optJSONObject("tls") ?: return
        if (!t.optBoolean("enabled") || t.optJSONObject("reality") != null) return
        if (o.optJSONObject("transport")?.optString("type") == "quic") return
        if (mode == V2Settings.FRAGMENT_TLS || mode == V2Settings.FRAGMENT_BOTH) {
            t.put("fragment", true)
            if (delayMs > 0) t.put("fragment_fallback_delay", "${delayMs}ms")
        }
        if (mode == V2Settings.FRAGMENT_RECORD || mode == V2Settings.FRAGMENT_BOTH) t.put("record_fragment", true)
    }

    /** sing-mux on VLESS (not with a flow), VMess, Trojan and Shadowsocks; the server must run it too. */
    fun applyMux(o: JSONObject, protocol: String, maxConnections: Int, padding: Boolean) {
        if (protocol == V2Settings.MUX_OFF) return
        if (o.optString("type") !in MUX_TYPES) return
        if (o.optString("flow").isNotBlank()) return
        if (o.optJSONObject("transport")?.optString("type") == "quic") return
        o.put(
            "multiplex",
            JSONObject().put("enabled", true).put("protocol", protocol)
                .put("max_connections", maxConnections.coerceIn(1, 16)).putIf("padding", padding),
        )
    }
}
