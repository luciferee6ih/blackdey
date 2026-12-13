package com.uacspoofer.mobile.engine.firewall

import com.uacspoofer.mobile.engine.pow.MasqueInputs
import com.uacspoofer.mobile.engine.pow.MasqueOperator
import com.uacspoofer.mobile.engine.pow.MasqueOverrides
import com.uacspoofer.mobile.engine.v2.V2Node
import org.json.JSONObject
import java.util.Locale

/**
 * The manual firewall setting of one engine: a firewall domain (TLS SNI / front domain) per
 * operator plus an optional fixed server address and port. It is the MASQUE override model
 * ([MasqueOverrides]: same operator classification, validation and stored text), kept per engine.
 */
typealias FirewallOverrides = MasqueOverrides

/**
 * Engines whose config can really take the setting at run time, and which halves apply.
 * MASQUE (WARP UAC, WARP → Psiphon) keeps its own storage in the WARP settings; it is [MASQUE] here
 * so the settings card can show it with the same look.
 */
enum class FirewallEngine(
    val id: String,
    val label: String,
    /** A firewall domain (SNI, or the front domain) can be set. */
    val sni: Boolean,
    /** A fixed server address / port can be set. */
    val endpoint: Boolean,
    /** Port the engine uses when the address is set without one; 0 keeps each config's own port. */
    val defaultPort: Int = 0,
) {
    MASQUE("masque", "WARP MASQUE", sni = true, endpoint = true, defaultPort = MasqueOverrides.DEFAULT_PORT),
    DIRECT("direct", "DIRECT", sni = true, endpoint = false),
    V2("v2", "V2", sni = true, endpoint = true),
    QUIC("donated_quic", "Hysteria2/TUIC", sni = true, endpoint = true),
    LANTERN("lantern", "Lantern", sni = true, endpoint = true),
    SSTP("sstp", "SSTP", sni = true, endpoint = true),
    OPERA("opera", "Opera Proxy", sni = true, endpoint = true, defaultPort = 443),
    CLOUDFLARE("cloudflare", "Cloudflare", sni = true, endpoint = true),
    TOR("tor_webtunnel", "Tor WebTunnel", sni = true, endpoint = false),
    SNOWFLAKE("tor_snowflake", "Snowflake", sni = true, endpoint = false),
    DNSTT("dnstt", "DNS tunnel", sni = false, endpoint = true),
    ;

    /** Preference key of this engine's override (not used for [MASQUE]). */
    val prefKey: String get() = "fw_$id"

    companion object {
        fun fromId(raw: String?): FirewallEngine? = entries.firstOrNull { it.id == raw?.trim()?.lowercase(Locale.US) }
    }
}

/** What one engine gets at connect time; [sni] / [host] null leave the engine's own value. */
data class FirewallApplied(
    val engine: FirewallEngine,
    val operator: MasqueOperator,
    val sni: String?,
    val host: String?,
    /** 0 = keep the config's own port (or the engine default). */
    val port: Int,
) {
    val hasSni: Boolean get() = sni != null
    val hasEndpoint: Boolean get() = host != null

    /** "host:port" with IPv6 bracketed; [fallbackPort] when no port was set. */
    fun hostPort(fallbackPort: Int): String {
        val h = host ?: return ""
        val p = if (port in 1..65535) port else fallbackPort
        return MasqueOverrides.peerLiteral(h, p)
    }

    /** One log line: the domain and the operator only, never an address, key or password. */
    fun logLine(): String = buildString {
        append("[FW] ").append(engine.label).append(": ")
        append(if (sni != null) "firewall domain $sni (${operator.id})" else "firewall domain default")
        if (host != null) append(", custom server address")
    }
}

object ManualFirewall {
    /** True when the user set anything this engine can use. */
    fun isSet(engine: FirewallEngine, overrides: FirewallOverrides): Boolean {
        val v = overrides.validated()
        val anySni = v.sniIrancell.isNotEmpty() || v.sniMci.isNotEmpty() || v.sniRightel.isNotEmpty() || v.sniOther.isNotEmpty()
        return (engine.sni && anySni) || (engine.endpoint && v.hasEndpoint)
    }

    /**
     * The override for [engine], or null when nothing is set (the engine runs exactly as before).
     * [detect] reads the phone's operator; it is only called when a domain is set and the
     * operator picker is on automatic.
     */
    fun applied(engine: FirewallEngine, overrides: FirewallOverrides, detect: () -> MasqueOperator): FirewallApplied? {
        if (!isSet(engine, overrides)) return null
        val v = overrides.validated()
        val anySni = engine.sni && (v.sniIrancell.isNotEmpty() || v.sniMci.isNotEmpty() || v.sniRightel.isNotEmpty() || v.sniOther.isNotEmpty())
        val op = MasqueOperator.fromId(v.operator) ?: if (anySni) runCatching(detect).getOrDefault(MasqueOperator.OTHER) else MasqueOperator.OTHER
        val sni = if (engine.sni) v.firewallSniFor(op) else null
        val host = if (engine.endpoint && v.hasEndpoint) v.endpointHost else null
        if (sni == null && host == null) return null
        return FirewallApplied(engine, op, sni, host, if (host != null) v.endpointPort else 0)
    }
}

/** Pure config edits, one per engine format. Each leaves its input untouched and returns a copy. */
object ManualFirewallInject {
    /** Clash/mihomo types whose transport is always TLS (or QUIC with a TLS server name). */
    private val ALWAYS_TLS = setOf("trojan", "hysteria", "hysteria2", "tuic", "anytls", "naive", "juicity")

    /**
     * A sing-box outbound: `tls.server_name` when TLS is on and it is not REALITY (a REALITY name
     * must be one the server lists), `server` / `server_port` for a fixed address.
     */
    fun singBoxOutbound(outbound: JSONObject, a: FirewallApplied): JSONObject {
        val out = JSONObject(outbound.toString())
        val sni = a.sni
        if (sni != null) {
            val tls = out.optJSONObject("tls")
            val reality = tls?.optJSONObject("reality")?.optBoolean("enabled", false) == true
            if (tls != null && tls.optBoolean("enabled", false) && !reality) tls.put("server_name", sni)
        }
        if (a.host != null && out.has("server")) {
            out.put("server", a.host)
            if (a.port in 1..65535) out.put("server_port", a.port)
        }
        return out
    }

    /** A Clash/mihomo proxy map (V2 keeps links in this shape): `servername` / `sni`, `server`, `port`. */
    fun clashProxy(proxy: JSONObject, a: FirewallApplied): JSONObject {
        val p = JSONObject(proxy.toString())
        val sni = a.sni
        if (sni != null && clashUsesTls(p)) {
            val type = p.optString("type").lowercase(Locale.US)
            val primary = if (type == "vless" || type == "vmess") "servername" else "sni"
            val other = if (primary == "sni") "servername" else "sni"
            p.put(primary, sni)
            if (p.has(other)) p.put(other, sni)
        }
        if (a.host != null && p.has("server")) {
            p.put("server", a.host)
            if (a.port in 1..65535) p.put("port", a.port)
        }
        return p
    }

    internal fun clashUsesTls(p: JSONObject): Boolean {
        if (p.optJSONObject("reality-opts") != null) return false
        val type = p.optString("type").lowercase(Locale.US)
        if (type == "tuic" && flag(p, "disable-sni")) return false
        if (type in ALWAYS_TLS) return true
        return (type == "vless" || type == "vmess" || type == "http") && flag(p, "tls")
    }

    /** Clash booleans come as true, "true", 1 or "1" (as V2's own reader takes them). */
    private fun flag(p: JSONObject, key: String): Boolean = when (val v = p.opt(key)) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> v.trim().lowercase(Locale.US) in setOf("1", "true", "yes", "on")
        else -> false
    }

    /** A V2 config: its proxy map or imported sing-box outbound, plus the address the node reports. */
    fun v2Node(node: V2Node, a: FirewallApplied): V2Node {
        val proxy = node.proxy?.let { clashProxy(it, a) }
        val box = node.box?.let { singBoxOutbound(it, a) }
        val host = a.host
        val moved = host != null && (proxy?.has("server") == true || box?.has("server") == true)
        return node.copy(
            proxy = proxy,
            box = box,
            server = if (moved) host!! else node.server,
            port = if (moved && a.port in 1..65535) a.port else node.port,
        )
    }

    /** A WebTunnel bridge line: `servername=` (TLS SNI of the bundled webtunnel client) set or replaced. */
    fun webTunnelLine(line: String, sni: String): String = setBridgeArg(line, "servername", sni, drop = emptySet())

    /** A Snowflake bridge line: `fronts=` (broker front domain) replaced; the older `front=` is dropped. */
    fun snowflakeLine(line: String, front: String): String = setBridgeArg(line, "fronts", front, drop = setOf("front"))

    private fun setBridgeArg(line: String, key: String, value: String, drop: Set<String>): String {
        val parts = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        var replaced = false
        val out = ArrayList<String>(parts.size + 1)
        parts.forEachIndexed { i, part ->
            val k = part.substringBefore('=', missingDelimiterValue = "").lowercase(Locale.US)
            when {
                // Transport, address and fingerprint never carry '=' and come first.
                i < 2 -> out += part
                k == key -> if (!replaced) { out += "$key=$value"; replaced = true }
                k in drop -> Unit
                else -> out += part
            }
        }
        if (!replaced) out += "$key=$value"
        return out.joinToString(" ")
    }

    /**
     * The dnstt resolver with the user's server address: the scheme the user picked stays
     * (DoH URL, `dot:`, `udp:`); an empty setting (phone DNS) becomes `udp:`.
     */
    fun dnsttResolver(resolver: String, a: FirewallApplied): String {
        val host = a.host ?: return resolver
        val r = resolver.trim()
        return when {
            r.startsWith("https://") -> {
                val rest = r.removePrefix("https://")
                val slash = rest.indexOf('/')
                val path = if (slash >= 0) rest.substring(slash) else "/dns-query"
                val authority = if (a.port in 1..65535) a.hostPort(443) else if (host.contains(':')) "[$host]" else host
                "https://$authority$path"
            }
            r.startsWith("dot:") -> "dot:" + a.hostPort(853)
            else -> "udp:" + a.hostPort(53)
        }
    }

    /** opera-proxy flags: `-fake-SNI` set or replaced, `-override-proxy-address host:port` added. */
    fun operaArgs(args: List<String>, a: FirewallApplied): List<String> {
        var out = args
        a.sni?.let { out = setFlag(out, "-fake-SNI", it) }
        if (a.host != null) out = setFlag(out, "-override-proxy-address", a.hostPort(FirewallEngine.OPERA.defaultPort))
        return out
    }

    /** `flag value` replaced in place, or appended. */
    fun setFlag(args: List<String>, flag: String, value: String): List<String> {
        val i = args.indexOf(flag)
        if (i >= 0 && i + 1 < args.size) return args.toMutableList().also { it[i + 1] = value }
        return args + listOf(flag, value)
    }

    /** SSTP: (host, port, sni) to dial; the port stays the server's own when none was set. */
    fun sstp(host: String, port: Int, sni: String?, a: FirewallApplied): Triple<String, Int, String?> = Triple(
        a.host ?: host,
        if (a.host != null && a.port in 1..65535) a.port else port,
        a.sni ?: sni,
    )

    /**
     * Cloudflare (VLESS over the user's Worker): the TLS server name, and the fixed address as the
     * only clean IP. The port is used only when Cloudflare serves HTTPS on it ([httpsPorts]).
     */
    fun cloudflare(
        sni: String,
        cleanIps: List<String>,
        ports: List<Int>,
        httpsPorts: List<Int>,
        a: FirewallApplied,
    ): Triple<String, List<String>, List<Int>> {
        val host = a.host
        return Triple(
            a.sni ?: sni,
            if (host != null) listOf(host) else cleanIps,
            if (host != null && a.port in httpsPorts) listOf(a.port) else ports,
        )
    }

    /** The DIRECT core's start JSON with `connect_sni` (the H2 carrier's TLS name). */
    fun directJson(json: String, a: FirewallApplied): String {
        val sni = a.sni?.let { MasqueInputs.normalizeSni(it) }?.takeIf { it.isNotEmpty() } ?: return json
        return JSONObject(json).put("connect_sni", sni).toString()
    }
}
