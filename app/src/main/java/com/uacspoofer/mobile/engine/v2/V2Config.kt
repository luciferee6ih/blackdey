package com.uacspoofer.mobile.engine.v2

import org.json.JSONArray
import org.json.JSONObject

/**
 * What one V2 run starts: the sing-box config (always; it is the entry), the mihomo config when
 * some node needs mihomo, and a juicity-client config per Juicity node. Helper cores serve each
 * of their nodes on a loopback SOCKS5 that sing-box dials as a plain `socks` outbound, so
 * auto-select, the Iran split, DNS and the single entry port are the same for every protocol.
 */
data class V2Plan(
    val box: String,
    val meta: String?,
    /** (port, config) per juicity-client process. */
    val juicity: List<Pair<Int, String>>,
    /** Node id to its sing-box outbound tag. */
    val tags: Map<String, String>,
    /** Nodes no installed core can run. */
    val skipped: List<V2Node>,
    /** Loopback ports of the helper cores, to wait on before sing-box starts. */
    val helperPorts: List<Int>,
)

object V2Config {
    const val AUTO_TAG = "auto"
    const val ENTRY_TAG = "in"
    const val IR_RULE_SET = "ir"
    /** juicity-client processes one plan may start; further Juicity nodes are skipped. */
    const val MAX_JUICITY_HELPERS = 3

    /**
     * [entryPort]: the SOCKS5 entry for a run (null in a test). [testPorts]: node id to its own
     * SOCKS5 inbound, for per-config URL tests. [group]: the final outbound is a urltest group of
     * every node (auto-select); otherwise the first node. [iranRuleSet]: a sing-box source
     * rule-set file of Iranian domains / CIDRs (FoxyIranRules) sent direct when Iran-direct is on.
     */
    fun build(
        nodes: List<V2Node>,
        settings: V2Settings,
        caps: V2Caps,
        entryPort: Int?,
        group: Boolean,
        freePort: () -> Int,
        testPorts: Map<String, Int> = emptyMap(),
        iranRuleSet: String? = null,
        logLevel: String = "warn",
    ): V2Plan {
        val outbounds = JSONArray()
        val endpoints = JSONArray()
        val tags = LinkedHashMap<String, String>()
        val skipped = ArrayList<V2Node>()
        val metaNodes = ArrayList<Pair<V2Node, Int>>()
        val juicity = ArrayList<Pair<Int, String>>()
        val helperPorts = ArrayList<Int>()

        nodes.forEachIndexed { i, node ->
            val tag = "n$i"
            when (V2Cores.route(node, settings, caps)) {
                V2Core.BOX -> {
                    val out = boxOut(node, tag, caps.naive) ?: run { skipped.add(node); return@forEachIndexed }
                    if (out.endpoint) endpoints.put(out.main) else {
                        V2SingBox.applyFragment(out.main, settings.fragment, settings.fragmentDelayMs)
                        V2SingBox.applyMux(out.main, settings.mux, settings.muxConnections, settings.muxPadding)
                        outbounds.put(out.main)
                    }
                    out.extra.forEach { outbounds.put(it) }
                    tags[node.id] = tag
                }
                V2Core.META -> {
                    val port = freePort()
                    metaNodes.add(node to port)
                    helperPorts.add(port)
                    outbounds.put(socksOut(tag, port))
                    tags[node.id] = tag
                }
                V2Core.JUICITY -> {
                    // One juicity-client process per node: a large group (or a test batch) would
                    // otherwise start dozens of them, and downloaded cores share a few host slots.
                    if (juicity.size >= MAX_JUICITY_HELPERS) { skipped.add(node); return@forEachIndexed }
                    val port = freePort()
                    juicity.add(port to V2Juicity.config(node, port))
                    helperPorts.add(port)
                    outbounds.put(socksOut(tag, port))
                    tags[node.id] = tag
                }
                null -> skipped.add(node)
            }
        }
        require(tags.isNotEmpty()) { "no config this phone's cores can run" }

        val final = if (group && tags.size > 1) {
            outbounds.put(
                JSONObject().put("type", "urltest").put("tag", AUTO_TAG)
                    .put("outbounds", JSONArray(tags.values.toList()))
                    .put("url", settings.testUrl).put("interval", "3m").put("tolerance", 50).put("idle_timeout", "30m"),
            )
            AUTO_TAG
        } else tags.values.first()
        outbounds.put(JSONObject().put("type", "direct").put("tag", "direct"))

        val inbounds = JSONArray()
        entryPort?.let { inbounds.put(socksIn(ENTRY_TAG, it)) }
        val rules = JSONArray()
        testPorts.forEach { (id, port) ->
            val tag = tags[id] ?: return@forEach
            inbounds.put(socksIn("t-$tag", port))
            rules.put(JSONObject().put("inbound", JSONArray().put("t-$tag")).put("outbound", tag))
        }
        val route = JSONObject()
        if (settings.iranDirect && iranRuleSet != null) {
            route.put("rule_set", JSONArray().put(JSONObject().put("type", "local").put("tag", IR_RULE_SET).put("format", "source").put("path", iranRuleSet)))
            rules.put(JSONObject().put("rule_set", JSONArray().put(IR_RULE_SET)).put("outbound", "direct"))
        }
        rules.put(JSONObject().put("ip_is_private", true).put("outbound", "direct"))

        val dnsServers = JSONArray().put(JSONObject().put("type", "local").put("tag", "local"))
        val custom = dnsServer(settings.dns, "custom")
        if (custom != null) dnsServers.put(custom)
        val resolver = if (custom != null) "custom" else "local"
        route.put("rules", rules).put("final", if (entryPort == null) "direct" else final).put("default_domain_resolver", resolver)

        val box = JSONObject()
            .put("log", JSONObject().put("level", logLevel).put("timestamp", false))
            .put("dns", JSONObject().put("servers", dnsServers).put("final", resolver))
            .put("inbounds", inbounds)
            .put("outbounds", outbounds)
            .put("route", route)
        if (endpoints.length() > 0) box.put("endpoints", endpoints)
        return V2Plan(
            box = box.toString(),
            meta = if (metaNodes.isEmpty()) null else V2Mihomo.config(metaNodes, settings.noise),
            juicity = juicity,
            tags = tags,
            skipped = skipped,
            helperPorts = helperPorts,
        )
    }

    /** A node's sing-box outbound under [tag]: converted from Clash keys, or an imported sing-box outbound renamed. */
    internal fun boxOut(node: V2Node, tag: String, naive: Boolean): V2SingBox.Out? {
        node.proxy?.let { return V2SingBox.convert(it, tag, naive) }
        val raw = node.box ?: return null
        val main = JSONObject(raw.toString())
        val oldTag = main.optString("tag")
        main.put("tag", tag)
        // Imported detours get tags of their own so two imports never collide.
        val renamed = HashMap<String, String>()
        node.boxDeps.forEachIndexed { i, d -> renamed[d.optString("tag")] = "$tag-d$i" }
        renamed[oldTag] = tag
        val extra = node.boxDeps.map { d ->
            JSONObject(d.toString()).apply {
                put("tag", renamed[optString("tag")])
                optString("detour").takeIf { it.isNotBlank() }?.let { put("detour", renamed[it] ?: it) }
            }
        }
        main.optString("detour").takeIf { it.isNotBlank() }?.let { main.put("detour", renamed[it] ?: it) }
        val endpoint = main.optString("type") == "wireguard" && main.has("peers")
        return V2SingBox.Out(main, extra, endpoint)
    }

    private fun socksOut(tag: String, port: Int): JSONObject =
        JSONObject().put("type", "socks").put("tag", tag).put("server", "127.0.0.1").put("server_port", port).put("version", "5")

    private fun socksIn(tag: String, port: Int): JSONObject =
        JSONObject().put("type", "socks").put("tag", tag).put("listen", "127.0.0.1").put("listen_port", port)

    /** "https://1.1.1.1/dns-query", "tls://dns.google", "quic://…", "udp://8.8.8.8:53" or "8.8.8.8" to a sing-box DNS server. */
    internal fun dnsServer(raw: String, tag: String): JSONObject? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val scheme = if ("://" in t) t.substringBefore("://").lowercase() else "udp"
        val rest = t.substringAfter("://")
        val hostPort = rest.substringBefore('/')
        val path = rest.substringAfter('/', "").let { if (it.isBlank()) "" else "/$it" }
        val host = if (hostPort.startsWith("[")) hostPort.substringAfter('[').substringBefore(']') else hostPort.substringBefore(':')
        val port = if (hostPort.startsWith("[")) hostPort.substringAfter("]:", "").toIntOrNull() else hostPort.substringAfter(':', "").toIntOrNull()
        val type = when (scheme) {
            "https", "doh" -> "https"
            "h3" -> "h3"
            "tls", "dot" -> "tls"
            "quic", "doq" -> "quic"
            "tcp" -> "tcp"
            "udp" -> "udp"
            else -> return null
        }
        if (host.isBlank()) return null
        val o = JSONObject().put("type", type).put("tag", tag).put("server", host)
        port?.let { o.put("server_port", it) }
        if ((type == "https" || type == "h3") && path.isNotBlank() && path != "/dns-query") o.put("path", path)
        if (!isIp(host)) o.put("domain_resolver", "local")
        return o
    }

    internal fun isIp(host: String): Boolean =
        host.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}")) || (':' in host && host.all { it.isLetterOrDigit() || it == ':' || it == '.' })
}
