package com.uacspoofer.mobile.engine.cloudflare

import com.uacspoofer.mobile.mci.IranDirectRules
import java.net.InetAddress
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure Kotlin Xray JSON config builder for Engine #23 (Cloudflare: VLESS over HTTPS + WARP),
 * supporting Normal/Fragment (VLESS), Normal/Obfuscated (WARP), Best-Ping balancer, and
 * Exit modes (Self, Psiphon, Tor, Chain proxy).
 */
internal object CfXrayConfig {
    const val PROBE_URL = "https://www.gstatic.com/generate_204"
    const val CONNECTIVITY_URL = "http://cp.cloudflare.com/generate_204"
    const val BALANCER_TAG = "all-proxies"
    const val EXIT_TAG = "exit"
    const val EXIT_DIALER_TAG = "exit-dialer"
    const val CHAIN_INBOUND_TAG = "chain-in"
    /** The VLESS outbound that carries WARP when [CfEngineSettings.warpOverVless] is on. */
    const val WARP_CARRIER_TAG = "warp-carrier"

    fun build(
        settings: CfEngineSettings,
        socksAddress: String = "127.0.0.1",
        socksPort: Int,
        tunMtu: Int = 1500,
        nativeTun: Boolean = true,
        iranDirect: Boolean = false,
        ipv6: Boolean = false,
    ): String {
        require(socksPort in 1..65535) { "socksPort must be in 1..65535" }
        require(CfEngineSettings.isValidRegion(settings.exitRegion)) {
            "invalid exitRegion: ${settings.exitRegion}"
        }

        val chainOutbound = if (settings.exitMode == CfExitMode.CHAIN) {
            buildChainOutbound(settings.chainProxyLink, settings.connectionType)
        } else {
            null
        }
        val usesExternalExit = settings.exitMode == CfExitMode.PSIPHON || settings.exitMode == CfExitMode.TOR

        val overVless = settings.connectionType == CfConnectionType.WARP && settings.warpOverVless
        val carrier = if (overVless) buildWarpCarrier(settings) else null
        val proxyOutbounds = when (settings.connectionType) {
            CfConnectionType.VLESS -> buildVlessOutbounds(settings)
            CfConnectionType.WARP -> buildWarpOutbounds(settings, carrierTag = carrier?.optString("tag"))
        }
        require(proxyOutbounds.isNotEmpty()) { "no proxy outbounds generated" }

        val outbounds = JSONArray()
        if (chainOutbound != null) {
            outbounds.put(chainOutbound)
            outbounds.put(
                JSONObject()
                    .put("tag", EXIT_DIALER_TAG)
                    .put("protocol", "loopback")
                    .put("settings", JSONObject().put("inboundTag", CHAIN_INBOUND_TAG)),
            )
        }
        proxyOutbounds.forEach { outbounds.put(it) }
        carrier?.let { outbounds.put(it) }
        outbounds.put(
            JSONObject()
                .put("tag", "dns-out")
                .put("protocol", "dns")
                .put("settings", JSONObject().put("rules", JSONArray().put(JSONObject().put("action", "hijack")))),
        )
        outbounds.put(
            JSONObject()
                .put("tag", "direct")
                .put("protocol", "freedom")
                .put(
                    "streamSettings",
                    JSONObject().put(
                        "sockopt",
                        JSONObject().put("domainStrategy", "UseIP"),
                    ),
                ),
        )
        outbounds.put(
            JSONObject()
                .put("tag", "block")
                .put("protocol", "blackhole")
                .put("settings", JSONObject().put("response", JSONObject().put("type", "http"))),
        )

        val sniffing = JSONObject()
            .put("enabled", true)
            .put("destOverride", JSONArray().put("http").put("tls"))
            .put("routeOnly", false)

        val inbounds = JSONArray()
        inbounds.put(
            JSONObject()
                .put("tag", "socks-in")
                .put("listen", socksAddress)
                .put("port", socksPort)
                .put("protocol", "socks")
                .put(
                    "settings",
                    JSONObject()
                        .put("auth", "noauth")
                        .put("udp", settings.connectionType == CfConnectionType.WARP && !usesExternalExit)
                        .put("ip", socksAddress),
                )
                .put("sniffing", sniffing),
        )
        // External exits (Psiphon / Tor) connect via socks-in only; TUN is attached to the exit leg.
        if (nativeTun && !usesExternalExit) {
            inbounds.put(
                JSONObject()
                    .put("tag", "tun-in")
                    .put("protocol", "tun")
                    .put("settings", JSONObject().put("name", "xray0").put("MTU", tunMtu))
                    .put("sniffing", sniffing),
            )
        }

        val rules = JSONArray()
        val mainInbounds = JSONArray().put("socks-in").apply {
            if (nativeTun && !usesExternalExit) put("tun-in")
        }
        rules.put(
            JSONObject()
                .put("type", "field")
                .put("inboundTag", mainInbounds)
                .put("port", "53")
                .put("outboundTag", "dns-out"),
        )
        val internalInbounds = JSONArray().put("remote-dns").apply {
            if (chainOutbound != null) put(CHAIN_INBOUND_TAG)
        }
        rules.put(
            JSONObject()
                .put("type", "field")
                .put("inboundTag", internalInbounds)
                .put("balancerTag", BALANCER_TAG),
        )
        rules.put(
            JSONObject()
                .put("type", "field")
                .put("inboundTag", JSONArray().put("dns"))
                .put("outboundTag", "direct"),
        )
        if (iranDirect && !usesExternalExit) {
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("domain", JSONArray("[${IranDirectRules.domainsJson()}]"))
                    .put("outboundTag", "direct"),
            )
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("ip", JSONArray("[${IranDirectRules.irIpsJson()}]"))
                    .put("outboundTag", "direct"),
            )
        }
        rules.put(
            JSONObject()
                .put("type", "field")
                .put("ip", JSONArray().put("10.10.34.0/24").put("2001:4188:2:600:10:10:34:0/112"))
                .put("outboundTag", "block"),
        )
        rules.put(
            JSONObject()
                .put("type", "field")
                .put("ip", JSONArray("[${IranDirectRules.ipsJson()}]"))
                .put("outboundTag", "direct"),
        )

        val tcpOnly = settings.connectionType == CfConnectionType.VLESS && chainOutbound == null
        if (tcpOnly) {
            rules.put(
                JSONObject()
                    .put("type", "field")
                    .put("network", "udp")
                    .put("outboundTag", "block"),
            )
        }

        val defaultRule = JSONObject()
            .put("type", "field")
            .put("network", if (tcpOnly) "tcp" else "tcp,udp")
        if (chainOutbound != null) {
            defaultRule.put("outboundTag", EXIT_TAG)
        } else {
            defaultRule.put("balancerTag", BALANCER_TAG)
        }
        rules.put(defaultRule)

        val fallbackTag = if (proxyOutbounds.size > 1) "proxy-2" else "proxy-1"
        val routing = JSONObject()
            .put("domainStrategy", "IPIfNonMatch")
            .put("rules", rules)
            .put(
                "balancers",
                JSONArray().put(
                    JSONObject()
                        .put("tag", BALANCER_TAG)
                        .put("selector", JSONArray().put("proxy"))
                        .put("strategy", JSONObject().put("type", "leastPing"))
                        .put("fallbackTag", fallbackTag),
                ),
            )

        val remoteDns = if (settings.connectionType == CfConnectionType.WARP) "1.1.1.1" else "tcp://1.1.1.1"
        val dnsServers = JSONArray()
            .put(JSONObject().put("address", remoteDns).put("tag", "remote-dns"))
            .put(JSONObject().put("address", "1.1.1.1"))
        val dns = JSONObject()
            .put("servers", dnsServers)
            .put("queryStrategy", if (settings.connectionType == CfConnectionType.WARP && !ipv6) "UseIPv4" else "UseSystem")
            .put("tag", "dns")

        val observatory = JSONObject()
            .put("subjectSelector", JSONArray().put("proxy"))
            .put(
                "pingConfig",
                JSONObject()
                    .put("destination", PROBE_URL)
                    .put("connectivity", CONNECTIVITY_URL)
                    .put("interval", if (settings.connectionType == CfConnectionType.WARP) "30s" else "60s")
                    .put("sampling", 3),
            )

        return JSONObject()
            .put("log", JSONObject().put("loglevel", "warning"))
            .put("dns", dns)
            .put("inbounds", inbounds)
            .put("outbounds", outbounds)
            .put("routing", routing)
            .put("burstObservatory", observatory)
            .put("policy", JSONObject().put("levels", JSONObject().put("0", JSONObject().put("handshake", 4))))
            .toString()
    }

    private fun buildVlessOutbounds(settings: CfEngineSettings): List<JSONObject> {
        val domain = settings.workerHost.trim()
        val uuid = settings.uuid.trim()
        require(domain.isNotEmpty()) { "آدرس Worker وارد نشده است" }
        require(CfEngineSettings.isValidUuid(uuid)) { "UUID معتبر نیست" }

        val isFragment = settings.vlessVariant == CfVlessVariant.FRAGMENT
        val addresses = linkedSetOf(domain).apply {
            settings.cleanIps.map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(it) }
        }.toList()
        val ports = settings.ports.filter { it in CfEngineSettings.HTTPS_PORTS }.ifEmpty { listOf(443) }
        val basePath = settings.wsPath.trim().let { p ->
            when {
                p.isEmpty() -> "/"
                p.startsWith("/") -> p
                else -> "/$p"
            }
        }
        val wsPath = "$basePath?ed=2560"
        val tlsSni = settings.sni.trim().ifEmpty { domain }

        val list = mutableListOf<JSONObject>()
        var idx = 1
        for (port in ports) {
            for (addr in addresses) {
                val stream = JSONObject()
                    .put("network", "ws")
                    .put("wsSettings", JSONObject().put("host", domain).put("path", wsPath))
                    .put("security", "tls")
                    .put(
                        "tlsSettings",
                        JSONObject()
                            .put("serverName", tlsSni)
                            .put("fingerprint", settings.tlsFingerprint.ifBlank { "chrome" })
                            .put("alpn", JSONArray().put("http/1.1")),
                    )
                if (isDomain(addr)) {
                    stream.put("sockopt", JSONObject().put("domainStrategy", "UseIP"))
                }
                if (isFragment) {
                    val frag = JSONObject()
                        .put("type", "fragment")
                        .put(
                            "settings",
                            JSONObject()
                                .put("packets", "tlshello")
                                .put("lengths", JSONArray().put("10-20"))
                                .put("delays", JSONArray().put("10-20"))
                                .put("maxSplit", "8"),
                        )
                    stream.put("finalmask", JSONObject().put("tcp", JSONArray().put(frag)))
                }

                list += JSONObject()
                    .put("tag", "proxy-$idx")
                    .put("protocol", "vless")
                    .put(
                        "settings",
                        JSONObject()
                            .put("address", addr)
                            .put("port", port)
                            .put("id", uuid)
                            .put("encryption", "none"),
                    )
                    .put("streamSettings", stream)
                idx++
            }
        }
        return list
    }

    /**
     * WARP over VLESS: one VLESS outbound (tag [WARP_CARRIER_TAG]) built from the worker fields.
     * It prefers the first clean IP over the worker host, since a worker's own hostname is the
     * first thing a filter blocks. WireGuard is UDP: the VLESS server must relay UDP (XUDP) for
     * the handshake to pass.
     */
    private fun buildWarpCarrier(settings: CfEngineSettings): JSONObject {
        val all = buildVlessOutbounds(settings)
        val pick = all.getOrElse(1) { all.first() }
        return pick.put("tag", WARP_CARRIER_TAG)
    }

    private fun buildWarpOutbounds(settings: CfEngineSettings, carrierTag: String? = null): List<JSONObject> {
        val account = settings.warpAccount
            ?: throw IllegalStateException("ابتدا حساب رایگان WARP را ثبت کنید")
        val endpoints = settings.warpEndpoints.map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { CfEngineSettings.DEFAULT_WARP_ENDPOINTS }
        val obfuscated = settings.warpVariant == CfWarpVariant.OBFUSCATED
        val reserved = if (settings.warpEnableReserved && account.reserved.size == 3) {
            account.reserved
        } else {
            listOf(0, 0, 0)
        }

        return endpoints.mapIndexed { i, ep ->
            val stream = JSONObject()
            val sockopt = JSONObject()
            if (isDomain(endpointHost(ep))) sockopt.put("domainStrategy", "UseIP")
            // Over VLESS, WireGuard's packets ride inside the carrier; noise packets would only
            // be extra payload there, so they are left out.
            if (carrierTag != null) sockopt.put("dialerProxy", carrierTag)
            if (sockopt.length() > 0) stream.put("sockopt", sockopt)
            if (carrierTag == null && (obfuscated || isDomain(endpointHost(ep)))) {
                val noisePackets = JSONArray()
                    .put(JSONObject().put("rand", "10-30").put("delay", "10-16"))
                    .put(JSONObject().put("rand", "30-80").put("delay", "10-16"))
                val noise = JSONObject()
                    .put("type", "noise")
                    .put("settings", JSONObject().put("reset", "25-35").put("noise", noisePackets))
                stream.put("finalmask", JSONObject().put("udp", JSONArray().put(noise)))
            }

            val peer = JSONObject()
                .put("endpoint", ep)
                .put("publicKey", account.publicKey)
                .put("keepAlive", settings.warpKeepAlive)

            JSONObject()
                .put("tag", "proxy-${i + 1}")
                .put("protocol", "wireguard")
                .put(
                    "settings",
                    JSONObject()
                        .put("secretKey", account.privateKey)
                        .put("address", JSONArray().put("172.16.0.2/32").put(account.ipv6))
                        .put("mtu", 1280)
                        .put("peers", JSONArray().put(peer))
                        .put("reserved", JSONArray(reserved)),
                )
                .apply { if (stream.length() > 0) put("streamSettings", stream) }
        }
    }

    private fun buildChainOutbound(rawLink: String, connType: CfConnectionType): JSONObject {
        val parsed = CfEngineSettings.parseChainLink(rawLink)
        require(parsed.canChainOver(connType)) {
            "WireGuard روی VLESS Worker پشتیبانی نمی‌شود"
        }

        val sockopt = JSONObject().put("dialerProxy", EXIT_DIALER_TAG)
        if (isDomain(parsed.host)) sockopt.put("domainStrategy", "UseIP")

        val stream = JSONObject().put("sockopt", sockopt)
        val type = parsed.query["type"]?.lowercase(Locale.US) ?: "raw"
        when (type) {
            "ws" -> {
                stream.put("network", "ws")
                stream.put(
                    "wsSettings",
                    JSONObject()
                        .put("path", parsed.query["path"] ?: "/")
                        .apply { parsed.query["host"]?.let { put("host", it) } },
                )
            }
            "grpc" -> {
                stream.put("network", "grpc")
                stream.put(
                    "grpcSettings",
                    JSONObject().apply {
                        parsed.query["servicename"]?.let { put("serviceName", it) }
                        parsed.query["authority"]?.let { put("authority", it) }
                    },
                )
            }
            "httpupgrade" -> {
                stream.put("network", "httpupgrade")
                stream.put(
                    "httpupgradeSettings",
                    JSONObject()
                        .put("path", parsed.query["path"] ?: "/")
                        .apply { parsed.query["host"]?.let { put("host", it) } },
                )
            }
            "xhttp" -> {
                stream.put("network", "xhttp")
                stream.put(
                    "xhttpSettings",
                    JSONObject()
                        .put("path", parsed.query["path"] ?: "/")
                        .put("mode", parsed.query["mode"] ?: "auto")
                        .apply { parsed.query["host"]?.let { put("host", it) } },
                )
            }
        }
        when (parsed.query["security"]?.lowercase(Locale.US)) {
            "tls" -> {
                stream.put("security", "tls")
                stream.put(
                    "tlsSettings",
                    JSONObject()
                        .put("serverName", parsed.query["sni"] ?: parsed.host)
                        .apply {
                            parsed.query["fp"]?.let { put("fingerprint", it) }
                            parsed.query["alpn"]?.let { put("alpn", JSONArray(it.split(','))) }
                        },
                )
            }
            "reality" -> {
                stream.put("security", "reality")
                stream.put(
                    "realitySettings",
                    JSONObject()
                        .put("show", false)
                        .apply {
                            parsed.query["sni"]?.let { put("serverName", it) }
                            parsed.query["fp"]?.let { put("fingerprint", it) }
                            parsed.query["pbk"]?.let { put("publicKey", it) }
                            parsed.query["sid"]?.let { put("shortId", it) }
                            parsed.query["spx"]?.let { put("spiderX", it) }
                        },
                )
            }
        }

        val out = JSONObject().put("tag", EXIT_TAG).put("streamSettings", stream)
        when (parsed.protocol) {
            "vless" -> out
                .put("protocol", "vless")
                .put(
                    "settings",
                    JSONObject()
                        .put("address", parsed.host)
                        .put("port", parsed.port)
                        .put("id", parsed.userInfo)
                        .put("encryption", parsed.query["encryption"] ?: "none")
                        .apply { parsed.query["flow"]?.let { put("flow", it) } },
                )
            "vmess" -> out
                .put("protocol", "vmess")
                .put(
                    "settings",
                    JSONObject()
                        .put("address", parsed.host)
                        .put("port", parsed.port)
                        .put("id", parsed.userInfo)
                        .put("security", "auto"),
                )
            "trojan" -> out
                .put("protocol", "trojan")
                .put(
                    "settings",
                    JSONObject()
                        .put("address", parsed.host)
                        .put("port", parsed.port)
                        .put("password", parsed.userInfo),
                )
            "ss" -> {
                val creds = decodeShadowsocksUserInfo(parsed.userInfo)
                out
                    .put("protocol", "shadowsocks")
                    .put(
                        "settings",
                        JSONObject()
                            .put("address", parsed.host)
                            .put("port", parsed.port)
                            .put("method", creds.first)
                            .put("password", creds.second),
                    )
            }
            "socks" -> {
                val user = parsed.userInfo.substringBefore(':', "")
                val pass = parsed.userInfo.substringAfter(':', "")
                out
                    .put("protocol", "socks")
                    .put(
                        "settings",
                        JSONObject()
                            .put("address", parsed.host)
                            .put("port", parsed.port)
                            .apply {
                                if (user.isNotEmpty()) put("user", user)
                                if (pass.isNotEmpty()) put("pass", pass)
                            },
                    )
            }
            else -> throw IllegalArgumentException("پروتکل زنجیره‌ای پشتیبانی نمی‌شود: ${parsed.protocol}")
        }
        return out
    }

    private fun decodeShadowsocksUserInfo(raw: String): Pair<String, String> {
        if (raw.contains(':')) {
            return raw.substringBefore(':') to raw.substringAfter(':')
        }
        val decoded = runCatching {
            val pad = raw.replace('-', '+').replace('_', '/')
            val padded = pad + "=".repeat((4 - pad.length % 4) % 4)
            String(java.util.Base64.getDecoder().decode(padded), Charsets.UTF_8)
        }.getOrDefault(raw)
        require(decoded.contains(':')) { "فرمت روش/رمز Shadowsocks نامعتبر است" }
        return decoded.substringBefore(':') to decoded.substringAfter(':')
    }

    private fun endpointHost(endpoint: String): String {
        val s = endpoint.trim()
        return if (s.startsWith("[")) s.substringAfter("[").substringBefore("]") else s.substringBeforeLast(':')
    }

    private fun isDomain(host: String): Boolean {
        val clean = host.trim().removeSurrounding("[", "]")
        if (clean.isEmpty()) return false
        if (clean.contains(':')) return false // IPv6 literal
        val parts = clean.split('.')
        if (parts.size == 4 && parts.all { it.toIntOrNull()?.let { n -> n in 0..255 } == true }) return false
        return true
    }
}

