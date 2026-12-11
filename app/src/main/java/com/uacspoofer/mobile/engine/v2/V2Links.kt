package com.uacspoofer.mobile.engine.v2

import com.uacspoofer.mobile.engine.v2.V2Json.putIf
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * Share links to a Clash-style proxy map ([V2Node.proxy]). One function per scheme; every
 * scheme the V2 engine lists in [V2Protocols.SCHEMES] is read here:
 *
 * vless:// (tcp, ws, grpc, h2, httpupgrade, xhttp/splithttp, tls, reality), vmess:// (base64 JSON
 * and the URI form), trojan://, ss:// (SIP002 and legacy base64, 2022 ciphers, obfs / v2ray-plugin /
 * shadow-tls plugins), ssr://, hysteria://, hysteria2:// and hy2:// (port hopping, salamander),
 * tuic://, wireguard:// and wg://, anytls://, naive+https:// and naive+quic://, mierus://,
 * socks:// socks5://, http:// https:// (a proxy, not a subscription URL), ssh://, juicity://.
 */
object V2Links {
    /** The node for one link; null when the text is not a link this engine reads. */
    fun parse(raw: String, id: String = ""): V2Node? = runCatching { parseOrThrow(raw, id) }.getOrNull()

    /** Like [parse], with the reason when it fails. */
    fun parseOrThrow(raw: String, id: String = ""): V2Node {
        val text = raw.trim()
        val scheme = text.substringBefore("://", "").lowercase()
        require(scheme.isNotEmpty()) { "not a link" }
        val p: JSONObject = when (scheme) {
            "vless" -> vless(text)
            "vmess" -> vmess(text)
            "trojan" -> trojan(text)
            "ss" -> shadowsocks(text)
            "ssr" -> ssr(text)
            "hysteria" -> hysteria(text)
            "hysteria2", "hy2" -> hysteria2(text)
            "tuic" -> tuic(text)
            "wireguard", "wg" -> wireguard(text)
            "anytls" -> anytls(text)
            "naive+https", "naive+quic", "naive" -> naive(text)
            "mierus" -> mieru(text)
            "socks", "socks5", "socks5h" -> socks(text)
            "http", "https" -> http(text)
            "ssh" -> ssh(text)
            "juicity" -> juicity(text)
            else -> throw IllegalArgumentException("unsupported scheme $scheme")
        }
        return V2Profiles.nodeFromProxy(p, id) ?: throw IllegalArgumentException("incomplete $scheme link")
    }

    /** Every link in [text] (one per line or separated by spaces), in order. */
    fun extract(text: String): List<String> = LINK.findAll(text).map { it.value.trimEnd(')', ',', ';', '"', '\'') }.toList()

    private val LINK = Regex(
        "(?i)\\b(?:vless|vmess|trojan|ssr|ss|hysteria2|hysteria|hy2|tuic|wireguard|wg|anytls|naive\\+https|naive\\+quic|mierus|socks5h|socks5|socks|ssh|juicity)://[^\\s<>\"]+",
    )

    // ---- URL pieces ------------------------------------------------------------------------

    internal class Url(
        val scheme: String,
        val userRaw: String,
        val host: String,
        val portText: String,
        val path: String,
        val query: List<Pair<String, String>>,
        val name: String,
    ) {
        val port: Int get() = portText.substringBefore(',').substringBefore('-').trim().toIntOrNull() ?: 0
        val user: String get() = pct(userRaw)

        /** Query value by key, any case; the last one wins. */
        fun q(vararg keys: String): String {
            for (k in keys) query.lastOrNull { it.first.equals(k, ignoreCase = true) }?.let { return it.second }
            return ""
        }

        fun all(key: String): List<String> = query.filter { it.first.equals(key, ignoreCase = true) }.map { it.second }
    }

    internal fun split(raw: String): Url {
        val scheme = raw.substringBefore("://").lowercase()
        var rest = raw.substringAfter("://")
        val name = if ('#' in rest) pct(rest.substringAfter('#')) else ""
        rest = rest.substringBefore('#')
        val queryText = if ('?' in rest) rest.substringAfter('?') else ""
        rest = rest.substringBefore('?')
        // Userinfo ends at the last '@' before the path.
        val slash = rest.indexOf('/', startIndex = rest.lastIndexOf('@').coerceAtLeast(0))
        val authority = if (slash >= 0) rest.substring(0, slash) else rest
        val path = if (slash >= 0) rest.substring(slash) else ""
        val at = authority.lastIndexOf('@')
        val user = if (at >= 0) authority.substring(0, at) else ""
        val hostPort = if (at >= 0) authority.substring(at + 1) else authority
        val host: String
        val port: String
        if (hostPort.startsWith("[")) {
            host = hostPort.substring(1, hostPort.indexOf(']').coerceAtLeast(1))
            port = hostPort.substringAfter("]", "").removePrefix(":")
        } else {
            host = hostPort.substringBefore(':')
            port = if (':' in hostPort) hostPort.substringAfter(':') else ""
        }
        return Url(scheme, user, pct(host), port, pct(path), query(queryText), name.trim())
    }

    internal fun query(text: String): List<Pair<String, String>> = text.split('&').filter { it.isNotEmpty() }.map {
        pct(it.substringBefore('=')) to pct(it.substringAfter('=', ""))
    }

    /** Percent-decoding that keeps '+' (base64 keys and passwords carry it). */
    internal fun pct(s: String): String {
        if ('%' !in s) return s
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length && s.substring(i + 1, i + 3).toIntOrNull(16) != null) {
                bytes.write(s.substring(i + 1, i + 3).toInt(16))
                i += 3
            } else {
                bytes.write(c.toString().toByteArray(Charsets.UTF_8))
                i++
            }
        }
        return bytes.toString("UTF-8")
    }

    /** Standard or URL-safe base64, padded or not; null when it is not base64 text. */
    internal fun b64(s: String): String? {
        val t = s.trim().replace("\n", "").replace("\r", "")
        if (t.isEmpty()) return null
        val norm = t.replace('-', '+').replace('_', '/').let { it + "=".repeat((4 - it.length % 4) % 4) }
        return runCatching { String(Base64.getDecoder().decode(norm), Charsets.UTF_8) }.getOrNull()
    }

    private fun bool(v: String): Boolean = v.trim().lowercase() in setOf("1", "true", "yes", "on")

    private fun list(v: String): List<String> = v.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun base(type: String, u: Url, fallbackName: String = ""): JSONObject {
        require(u.host.isNotBlank()) { "no server" }
        return JSONObject()
            .put("name", u.name.ifBlank { fallbackName.ifBlank { "$type ${u.host}" } })
            .put("type", type)
            .put("server", u.host)
            .put("port", u.port)
    }

    // ---- VLESS / VMess / Trojan (Xray-style query) ------------------------------------------

    /** Transport and TLS keys of an Xray-style link (`type`, `security`, `sni`, `pbk`…) onto [p]. */
    private fun xrayStream(p: JSONObject, u: Url, defaultSecurity: String, sniKey: String) {
        val security = u.q("security").lowercase().ifBlank { defaultSecurity }
        val network = u.q("type", "network", "net").lowercase().ifBlank { "tcp" }
        val sni = u.q("sni", "servername", "serverName", "peer")
        val host = u.q("host")
        val path = u.q("path")
        if (security == "tls" || security == "reality" || security == "xtls") {
            p.put("tls", true)
            p.putIf(sniKey, sni)
            p.putIf("client-fingerprint", u.q("fp", "fingerprint"))
            if (u.q("alpn").isNotBlank()) p.put("alpn", JSONArray(list(u.q("alpn"))))
            if (bool(u.q("allowInsecure", "insecure", "allow_insecure", "skip-cert-verify"))) p.put("skip-cert-verify", true)
            if (security == "reality") {
                p.put("reality-opts", JSONObject().put("public-key", u.q("pbk", "publicKey")).putIf("short-id", u.q("sid", "shortId")))
                if (!p.has("client-fingerprint")) p.put("client-fingerprint", "chrome")
                p.putIf("_spider-x", u.q("spx"))
            }
        }
        when (network) {
            "tcp", "raw", "" -> if (u.q("headerType").equals("http", ignoreCase = true)) {
                p.put("network", "http")
                p.put(
                    "http-opts",
                    JSONObject().put("method", "GET").put("path", JSONArray(list(path.ifBlank { "/" })))
                        .apply { if (host.isNotBlank()) put("headers", JSONObject().put("Host", JSONArray(list(host)))) },
                )
            } else p.put("network", "tcp")
            "ws", "websocket" -> {
                p.put("network", "ws")
                p.put("ws-opts", wsOpts(path, host, upgrade = false))
            }
            "httpupgrade" -> {
                p.put("network", "ws")
                p.put("ws-opts", wsOpts(path, host, upgrade = true))
            }
            "grpc", "gun" -> {
                p.put("network", "grpc")
                p.put("grpc-opts", JSONObject().put("grpc-service-name", u.q("serviceName", "service_name").ifBlank { path.trimStart('/') }))
                if (u.q("mode").equals("multi", ignoreCase = true)) p.put("_grpc-multi", true)
                p.putIf("_grpc-authority", u.q("authority"))
            }
            "h2", "http" -> {
                p.put("network", "h2")
                p.put("h2-opts", JSONObject().put("path", path.ifBlank { "/" }).apply { if (host.isNotBlank()) put("host", JSONArray(list(host))) })
            }
            "xhttp", "splithttp" -> {
                p.put("network", "xhttp")
                p.put(
                    "xhttp-opts",
                    JSONObject().put("path", path.ifBlank { "/" }).putIf("host", host).putIf("mode", u.q("mode").ifBlank { "auto" }),
                )
                p.putIf("_xhttp-extra", u.q("extra"))
            }
            "quic" -> p.put("network", "quic")
            else -> throw IllegalArgumentException("transport $network is not supported")
        }
    }

    private fun wsOpts(pathRaw: String, host: String, upgrade: Boolean): JSONObject {
        var path = pathRaw.ifBlank { "/" }
        val o = JSONObject()
        // "/path?ed=2048": early data in the Sec-WebSocket-Protocol header.
        val ed = Regex("[?&]ed=(\\d+)").find(path)?.groupValues?.get(1)?.toIntOrNull()
        if (ed != null) {
            path = path.replace(Regex("[?&]ed=\\d+"), "").ifBlank { "/" }
            if (!upgrade) o.put("max-early-data", ed).put("early-data-header-name", "Sec-WebSocket-Protocol")
        }
        o.put("path", path)
        if (host.isNotBlank()) o.put("headers", JSONObject().put("Host", host))
        if (upgrade) o.put("v2ray-http-upgrade", true)
        return o
    }

    internal fun vless(text: String): JSONObject {
        val u = split(text)
        val p = base("vless", u).put("uuid", u.user).put("udp", true)
        require(u.user.isNotBlank()) { "no uuid" }
        p.putIf("flow", u.q("flow"))
        val enc = u.q("encryption")
        if (enc.isNotBlank() && enc != "none") p.put("encryption", enc)
        p.putIf("packet-encoding", u.q("packetEncoding").ifBlank { "xudp" })
        xrayStream(p, u, defaultSecurity = "none", sniKey = "servername")
        return p
    }

    internal fun trojan(text: String): JSONObject {
        val u = split(text)
        require(u.user.isNotBlank()) { "no password" }
        val p = base("trojan", u).put("password", u.user).put("udp", true)
        xrayStream(p, u, defaultSecurity = "tls", sniKey = "sni")
        return p
    }

    internal fun vmess(text: String): JSONObject {
        val body = text.substringAfter("://").substringBefore('#')
        val json = b64(body)?.trim()?.takeIf { it.startsWith("{") }
        if (json == null) {
            // vmess://uuid@host:port?type=ws&security=tls… (the URI form)
            val u = split(text)
            val p = base("vmess", u).put("uuid", u.user).put("alterId", u.q("alterId", "aid").toIntOrNull() ?: 0)
                .put("cipher", u.q("encryption", "scy").ifBlank { "auto" }).put("udp", true)
            xrayStream(p, u, defaultSecurity = "none", sniKey = "servername")
            return p
        }
        val v = JSONObject(json)
        fun s(k: String) = v.opt(k)?.takeIf { it != JSONObject.NULL }?.toString()?.trim().orEmpty()
        val host = s("add")
        require(host.isNotBlank()) { "no server" }
        val port = s("port").toIntOrNull() ?: 0
        val net = s("net").lowercase().ifBlank { "tcp" }
        val query = mutableListOf(
            "type" to net, "security" to s("tls").lowercase().let { if (it == "tls" || it == "reality") it else "none" },
            "sni" to s("sni"), "host" to s("host"), "path" to s("path"), "fp" to s("fp"), "alpn" to s("alpn"),
            "headerType" to s("type"), "serviceName" to if (net == "grpc") s("path") else "", "mode" to if (net == "grpc") s("type") else "",
            "pbk" to s("pbk"), "sid" to s("sid"), "allowInsecure" to s("allowInsecure"),
        )
        if (net == "grpc") query.removeAll { it.first == "headerType" }
        val u = Url("vmess", "", host, port.toString(), "", query.filter { it.second.isNotBlank() }, s("ps"))
        val p = base("vmess", u, fallbackName = "VMess $host").put("uuid", s("id")).put("alterId", s("aid").toIntOrNull() ?: 0)
            .put("cipher", s("scy").ifBlank { "auto" }).put("udp", true)
        require(s("id").isNotBlank()) { "no uuid" }
        xrayStream(p, u, defaultSecurity = "none", sniKey = "servername")
        return p
    }

    // ---- Shadowsocks family -----------------------------------------------------------------

    internal fun shadowsocks(text: String): JSONObject {
        var body = text.substringAfter("://")
        val name = if ('#' in body) pct(body.substringAfter('#')) else ""
        body = body.substringBefore('#')
        // Legacy: ss://BASE64(method:password@host:port)
        if ('@' !in body.substringBefore('?')) {
            val decoded = b64(body.substringBefore('?').trimEnd('/')) ?: throw IllegalArgumentException("bad ss link")
            body = decoded + (if ('?' in body) "?" + body.substringAfter('?') else "")
        }
        val u0 = split("ss://$body")
        val u = Url(u0.scheme, u0.userRaw, u0.host, u0.portText, u0.path, u0.query, name.trim())
        val info = u.userRaw.let { raw -> if (':' in pct(raw)) pct(raw) else b64(pct(raw)) ?: pct(raw) }
        val method = info.substringBefore(':').trim().lowercase()
        val password = info.substringAfter(':', "")
        require(method.isNotBlank() && password.isNotEmpty()) { "no cipher or password" }
        val p = base("ss", u).put("cipher", method).put("password", password).put("udp", true)
        if (bool(u.q("uot", "udp-over-tcp"))) p.put("udp-over-tcp", true)
        val plugin = u.q("plugin")
        if (plugin.isNotBlank()) plugin(p, plugin)
        return p
    }

    /** SIP003 plugin string ("obfs-local;obfs=http;obfs-host=x") to Clash `plugin` + `plugin-opts`. */
    private fun plugin(p: JSONObject, raw: String) {
        val parts = raw.split(';')
        val name = parts.first().trim().lowercase()
        val kv = parts.drop(1).associate { it.substringBefore('=').trim().lowercase() to it.substringAfter('=', "true").trim() }
        when (name) {
            "obfs-local", "simple-obfs", "obfs" -> {
                p.put("plugin", "obfs")
                p.put("plugin-opts", JSONObject().put("mode", kv["obfs"] ?: kv["mode"] ?: "http").putIf("host", kv["obfs-host"] ?: kv["host"]))
            }
            "v2ray-plugin" -> {
                p.put("plugin", "v2ray-plugin")
                p.put(
                    "plugin-opts",
                    JSONObject().put("mode", kv["mode"] ?: "websocket").putIf("host", kv["host"]).putIf("path", kv["path"])
                        .putIf("tls", kv.containsKey("tls")).putIf("mux", kv["mux"]?.let { bool(it) } ?: false),
                )
            }
            "shadow-tls" -> {
                p.put("plugin", "shadow-tls")
                p.put(
                    "plugin-opts",
                    JSONObject().putIf("host", kv["host"]).putIf("password", kv["password"] ?: kv["passwd"])
                        .put("version", (kv["version"] ?: if (kv.containsKey("v3")) "3" else "2").toIntOrNull() ?: 3),
                )
            }
            else -> throw IllegalArgumentException("ss plugin $name is not supported")
        }
    }

    internal fun ssr(text: String): JSONObject {
        val decoded = b64(text.substringAfter("://").substringBefore('#')) ?: throw IllegalArgumentException("bad ssr link")
        val main = decoded.substringBefore("/?").substringBefore('?')
        val params = query(if ('?' in decoded) decoded.substringAfter('?') else "")
        val fields = main.split(':')
        require(fields.size >= 6) { "bad ssr link" }
        val n = fields.size
        val host = fields.subList(0, n - 5).joinToString(":").removePrefix("[").removeSuffix("]")
        fun param(k: String) = params.lastOrNull { it.first == k }?.second?.let { b64(it) }.orEmpty()
        return JSONObject()
            .put("name", param("remarks").ifBlank { "SSR $host" })
            .put("type", "ssr")
            .put("server", host)
            .put("port", fields[n - 5].toIntOrNull() ?: 0)
            .put("protocol", fields[n - 4])
            .put("cipher", fields[n - 3])
            .put("obfs", fields[n - 2])
            .put("password", b64(fields[n - 1]).orEmpty())
            .putIf("obfs-param", param("obfsparam"))
            .putIf("protocol-param", param("protoparam"))
            .put("udp", true)
    }

    // ---- QUIC family ------------------------------------------------------------------------

    internal fun hysteria(text: String): JSONObject {
        val u = split(text)
        val p = base("hysteria", u)
        p.putIf("auth-str", u.q("auth", "auth_str").ifBlank { u.user })
        p.putIf("sni", u.q("peer", "sni"))
        p.putIf("protocol", u.q("protocol").ifBlank { "udp" })
        if (bool(u.q("insecure", "allowInsecure"))) p.put("skip-cert-verify", true)
        p.put("up", u.q("upmbps", "up").ifBlank { "10" })
        p.put("down", u.q("downmbps", "down").ifBlank { "50" })
        if (u.q("alpn").isNotBlank()) p.put("alpn", JSONArray(list(u.q("alpn"))))
        p.putIf("obfs", u.q("obfsParam", "obfs-password").ifBlank { u.q("obfs").takeIf { it != "xplus" }.orEmpty() })
        hopPorts(p, u)
        return p
    }

    internal fun hysteria2(text: String): JSONObject {
        val u = split(text)
        val p = base("hysteria2", u).putIf("password", u.user)
        p.putIf("sni", u.q("sni", "peer"))
        if (bool(u.q("insecure", "allowInsecure"))) p.put("skip-cert-verify", true)
        val obfs = u.q("obfs")
        if (obfs.isNotBlank() && obfs != "none") {
            p.put("obfs", obfs)
            p.putIf("obfs-password", u.q("obfs-password", "obfsParam", "obfs_password"))
        }
        p.putIf("fingerprint", u.q("pinSHA256"))
        if (u.q("alpn").isNotBlank()) p.put("alpn", JSONArray(list(u.q("alpn"))))
        p.putIf("up", u.q("up", "upmbps"))
        p.putIf("down", u.q("down", "downmbps"))
        hopPorts(p, u)
        return p
    }

    /** "host:443,20000-30000" or ?mport=20000-30000: Clash `ports`. */
    private fun hopPorts(p: JSONObject, u: Url) {
        val ports = u.q("mport", "ports").ifBlank { u.portText.takeIf { ',' in it || '-' in it }.orEmpty() }
        if (ports.isNotBlank()) {
            p.put("ports", ports.replace(" ", ""))
            if (p.optInt("port") == 0) p.put("port", ports.substringBefore(',').substringBefore('-').toIntOrNull() ?: 443)
        }
        if (p.optInt("port") == 0) p.put("port", 443)
    }

    internal fun tuic(text: String): JSONObject {
        val u = split(text)
        val p = base("tuic", u)
        p.put("uuid", u.user.substringBefore(':'))
        p.put("password", u.user.substringAfter(':', "").ifBlank { u.q("password") })
        p.putIf("congestion-controller", u.q("congestion_control", "congestion-controller").ifBlank { "bbr" })
        p.putIf("udp-relay-mode", u.q("udp_relay_mode", "udp-relay-mode").ifBlank { "native" })
        p.put("alpn", JSONArray(list(u.q("alpn").ifBlank { "h3" })))
        p.putIf("sni", u.q("sni", "peer"))
        if (bool(u.q("allow_insecure", "insecure", "allowInsecure"))) p.put("skip-cert-verify", true)
        if (bool(u.q("disable_sni"))) p.put("disable-sni", true)
        if (bool(u.q("reduce_rtt", "zero_rtt_handshake"))) p.put("reduce-rtt", true)
        p.put("udp", true)
        require(p.optString("uuid").isNotBlank()) { "no uuid" }
        return p
    }

    internal fun juicity(text: String): JSONObject {
        val u = split(text)
        val p = base("juicity", u)
        p.put("uuid", u.user.substringBefore(':'))
        p.put("password", u.user.substringAfter(':', ""))
        p.putIf("sni", u.q("sni", "peer"))
        p.putIf("congestion-controller", u.q("congestion_control").ifBlank { "bbr" })
        if (bool(u.q("allow_insecure", "insecure"))) p.put("skip-cert-verify", true)
        p.putIf("pinned-certchain-sha256", u.q("pinned_certchain_sha256"))
        p.put("udp", true)
        return p
    }

    // ---- Others -----------------------------------------------------------------------------

    internal fun wireguard(text: String): JSONObject {
        val u = split(text)
        val p = base("wireguard", u, fallbackName = "WireGuard ${u.host}")
        p.put("private-key", u.user.ifBlank { u.q("privatekey", "private_key", "secretKey") })
        p.put("public-key", u.q("publickey", "public_key", "peer_public_key", "publicKey"))
        p.putIf("pre-shared-key", u.q("presharedkey", "pre_shared_key", "psk"))
        addresses(p, u.q("address", "ip", "local_address"))
        reserved(p, u.q("reserved"))
        u.q("mtu").toIntOrNull()?.let { p.put("mtu", it) }
        if (p.optInt("port") == 0) p.put("port", 51820)
        p.put("udp", true)
        require(p.optString("private-key").isNotBlank() && p.optString("public-key").isNotBlank()) { "missing WireGuard keys" }
        return p
    }

    internal fun addresses(p: JSONObject, raw: String) {
        list(raw).forEach { a ->
            val ip = a.substringBefore('/')
            if (':' in ip) { if (!p.has("ipv6")) p.put("ipv6", ip) } else if (!p.has("ip")) p.put("ip", ip)
        }
        if (!p.has("ip") && !p.has("ipv6")) p.put("ip", "172.16.0.2")
    }

    internal fun reserved(p: JSONObject, raw: String) {
        if (raw.isBlank()) return
        val nums = list(raw).mapNotNull { it.toIntOrNull() }
        if (nums.size == 3) {
            p.put("reserved", JSONArray(nums))
            return
        }
        // Base64 form ("AAAA").
        runCatching { Base64.getDecoder().decode(raw) }.getOrNull()?.takeIf { it.size == 3 }?.let { b ->
            p.put("reserved", JSONArray(b.map { it.toInt() and 0xff }))
        }
    }

    internal fun anytls(text: String): JSONObject {
        val u = split(text)
        val p = base("anytls", u).put("password", u.user)
        p.putIf("sni", u.q("sni", "peer"))
        if (bool(u.q("insecure", "allowInsecure"))) p.put("skip-cert-verify", true)
        p.putIf("client-fingerprint", u.q("fp"))
        if (u.q("alpn").isNotBlank()) p.put("alpn", JSONArray(list(u.q("alpn"))))
        p.put("udp", true)
        require(u.user.isNotBlank()) { "no password" }
        return p
    }

    internal fun naive(text: String): JSONObject {
        val quic = text.lowercase().startsWith("naive+quic")
        val u = split(text)
        val p = base("naive", u)
        p.putIf("username", u.user.substringBefore(':'))
        p.putIf("password", u.user.substringAfter(':', ""))
        p.putIf("sni", u.q("sni"))
        if (quic) p.put("quic", true)
        u.q("extra-headers").takeIf { it.isNotBlank() }?.let { p.put("extra-headers", it) }
        if (p.optInt("port") == 0) p.put("port", 443)
        return p
    }

    internal fun mieru(text: String): JSONObject {
        val u = split(text)
        val ports = u.all("port")
        val protocols = u.all("protocol")
        // Pick the first TCP port (or range); mieru's shared link lists port and protocol pairs.
        val idx = protocols.indexOfFirst { it.equals("TCP", ignoreCase = true) }.takeIf { it >= 0 } ?: 0
        val port = ports.getOrNull(idx) ?: ports.firstOrNull() ?: u.portText
        val p = JSONObject().put("name", u.name.ifBlank { u.q("profile").ifBlank { "Mieru ${u.host}" } }).put("type", "mieru").put("server", u.host)
        if ('-' in port) p.put("port-range", port) else p.put("port", port.toIntOrNull() ?: 0)
        p.put("transport", protocols.getOrNull(idx)?.uppercase() ?: "TCP")
        p.put("username", u.user.substringBefore(':'))
        p.put("password", u.user.substringAfter(':', ""))
        p.putIf("multiplexing", u.q("multiplexing"))
        p.putIf("handshake-mode", u.q("handshake-mode", "handshake_mode"))
        p.put("udp", true)
        require(u.host.isNotBlank()) { "no server" }
        return p
    }

    internal fun socks(text: String): JSONObject {
        val u = split(text)
        val p = base("socks5", u)
        val info = u.user.let { if (':' in it || it.isEmpty()) it else b64(it) ?: it }
        p.putIf("username", info.substringBefore(':', ""))
        p.putIf("password", info.substringAfter(':', ""))
        if (p.optInt("port") == 0) p.put("port", 1080)
        p.put("udp", true)
        return p
    }

    internal fun http(text: String): JSONObject {
        val u = split(text)
        require(u.path.isBlank() || u.path == "/") { "a web address, not an HTTP proxy" }
        require(u.userRaw.isNotBlank() || u.portText.isNotBlank()) { "a web address, not an HTTP proxy" }
        val p = base("http", u)
        p.putIf("username", u.user.substringBefore(':', ""))
        p.putIf("password", u.user.substringAfter(':', ""))
        if (u.scheme == "https") {
            p.put("tls", true)
            p.putIf("sni", u.q("sni"))
            if (bool(u.q("insecure", "allowInsecure"))) p.put("skip-cert-verify", true)
        }
        if (p.optInt("port") == 0) p.put("port", if (u.scheme == "https") 443 else 80)
        return p
    }

    internal fun ssh(text: String): JSONObject {
        val u = split(text)
        val p = base("ssh", u)
        p.put("username", u.user.substringBefore(':').ifBlank { "root" })
        p.putIf("password", u.user.substringAfter(':', ""))
        u.q("private_key", "pk", "privateKey").takeIf { it.isNotBlank() }?.let { p.put("private-key", b64(it)?.takeIf { k -> "PRIVATE KEY" in k } ?: it) }
        p.putIf("private-key-passphrase", u.q("passphrase"))
        u.q("host_key", "hk", "hostKey").takeIf { it.isNotBlank() }?.let { p.put("host-key", JSONArray(list(it))) }
        if (p.optInt("port") == 0) p.put("port", 22)
        return p
    }
}
