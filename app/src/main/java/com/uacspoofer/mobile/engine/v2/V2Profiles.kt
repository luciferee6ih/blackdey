package com.uacspoofer.mobile.engine.v2

import com.uacspoofer.mobile.engine.chain.CoreItem
import com.uacspoofer.mobile.engine.v2.V2Json.int
import com.uacspoofer.mobile.engine.v2.V2Json.str
import org.json.JSONArray
import org.json.JSONObject

/**
 * Imported text to V2 entries, and stored entries back to [V2Node]s. Reads share links (one or
 * many), a base64 subscription body, a Clash / mihomo YAML (or JSON) file with `proxies:`, a
 * sing-box JSON config (outbounds and WireGuard endpoints), a single sing-box outbound, and a
 * WireGuard .conf. Every config becomes its own entry: a share link is stored as the link, the
 * rest as a small JSON envelope (`{"v2":"clash","p":{…}}` or `{"v2":"box","o":{…}}`).
 */
object V2Profiles {
    /** What one import found: entries (stored text, display name), how many were skipped and why. */
    data class Import(val entries: List<Pair<String, String>>, val skipped: Int = 0, val reasons: List<String> = emptyList()) {
        /** Persian note for the import sheet. */
        val note: String?
            get() = when {
                entries.isEmpty() && reasons.isNotEmpty() -> "کانفیگ قابل‌اجرایی پیدا نشد (${reasons.first()})"
                entries.isEmpty() -> "کانفیگ قابل‌اجرایی پیدا نشد"
                skipped > 0 -> "$skipped مورد خوانده نشد" + (reasons.firstOrNull()?.let { " ($it)" } ?: "")
                else -> null
            }
    }

    fun parseImport(text: String, fileName: String? = null): Import {
        val t = text.trim().removePrefix("\uFEFF")
        if (t.isEmpty()) return Import(emptyList())
        // A WireGuard .conf first: its "[Interface]" line would read as a (lenient) JSON array.
        if (Regex("(?m)^\\s*\\[Interface]").containsMatchIn(t)) {
            return runCatching { Import(listOf(V2Node(id = "", name = fileName?.substringBeforeLast('.') ?: "WireGuard", type = "wireguard", server = "", port = 0, proxy = wgConf(t, fileName)).envelopeNamed())) }
                .getOrElse { Import(emptyList(), 1, listOf(it.message ?: "WireGuard")) }
        }
        // JSON: a sing-box config / outbound list / outbound, or a Clash config written as JSON.
        if (t.startsWith("{") || t.startsWith("[")) {
            runCatching { return fromJson(t) }
        }
        if (Regex("(?m)^\\s*proxies\\s*:").containsMatchIn(t)) {
            return runCatching { fromClash(V2Yaml.parse(t)) }.getOrElse { Import(emptyList(), 1, listOf("YAML: ${it.message}")) }
        }
        val links = V2Links.extract(t)
        if (links.isEmpty()) {
            // A base64 subscription body.
            val decoded = V2Links.b64(t.replace(Regex("\\s"), ""))
            if (decoded != null && decoded != t && (decoded.contains("://") || decoded.contains("proxies"))) return parseImport(decoded, fileName)
            return Import(emptyList())
        }
        val entries = ArrayList<Pair<String, String>>()
        val reasons = ArrayList<String>()
        links.forEach { link ->
            runCatching { V2Links.parseOrThrow(link) }
                .onSuccess { entries.add(link to it.name) }
                .onFailure { reasons.add("${link.substringBefore("://")}: ${it.message}") }
        }
        return Import(entries, links.size - entries.size, reasons.distinct())
    }

    private fun V2Node.envelopeNamed(): Pair<String, String> = envelope() to (proxy?.str("name") ?: name)

    private fun fromJson(t: String): Import {
        if (t.startsWith("{")) {
            val o = JSONObject(t)
            if (o.has("proxies")) return fromClash(o.toMap())
            if (!o.has("outbounds") && !o.has("endpoints") && o.has("type") && o.has("server") && !o.has("server_port") && o.has("port")) {
                return fromClash(mapOf("proxies" to listOf(o.toMap())))
            }
        }
        val all = ArrayList<JSONObject>()
        if (t.startsWith("[")) JSONArray(t).let { a -> (0 until a.length()).mapNotNullTo(all) { a.optJSONObject(it) } } else {
            val o = JSONObject(t)
            val outs = o.optJSONArray("outbounds")
            val eps = o.optJSONArray("endpoints")
            if (outs == null && eps == null) all.add(o) else {
                outs?.let { a -> (0 until a.length()).mapNotNullTo(all) { a.optJSONObject(it) } }
                eps?.let { a -> (0 until a.length()).mapNotNullTo(all) { a.optJSONObject(it) } }
            }
        }
        val tagged = all.mapIndexed { i, o -> if (o.str("tag").isBlank()) JSONObject(o.toString()).put("tag", "proxy-${i + 1}") else o }
        val byTag = tagged.associateBy { it.str("tag") }
        val entries = ArrayList<Pair<String, String>>()
        tagged.filter { it.str("type") !in BOX_NON_PROXY && it.str("type").isNotBlank() }.forEach { o ->
            // Outbounds it dials through (detour chains), carried along.
            val deps = ArrayList<JSONObject>()
            var next = o.str("detour")
            while (next.isNotBlank() && deps.size < 4) {
                val d = byTag[next] ?: break
                deps.add(d)
                next = d.str("detour")
            }
            val isDep = tagged.any { it !== o && it.str("detour") == o.str("tag") }
            if (isDep) return@forEach
            val env = JSONObject().put("v2", "box").put("o", o)
            if (deps.isNotEmpty()) env.put("deps", JSONArray(deps))
            entries.add(env.toString() to "${o.str("type")} ${o.str("server").ifBlank { o.str("tag") }}".trim())
        }
        return Import(entries)
    }

    private fun fromClash(root: Any?): Import {
        val proxies = (root as? Map<*, *>)?.get("proxies") as? List<*> ?: return Import(emptyList(), 0, listOf("no proxies"))
        val entries = ArrayList<Pair<String, String>>()
        val reasons = ArrayList<String>()
        var skipped = 0
        proxies.forEach { item ->
            val m = item as? Map<*, *>
            val p = m?.let { V2Json.from(it) as? JSONObject }
            val node = p?.let { nodeFromProxy(it, "") }
            if (node == null || V2Cores.anyCore(node) == null) {
                skipped++
                reasons.add("${p?.str("type") ?: "?"}: not supported")
            } else {
                entries.add(JSONObject().put("v2", "clash").put("p", p).toString() to node.name)
            }
        }
        return Import(entries, skipped, reasons.distinct())
    }

    private fun JSONObject.toMap(): Map<String, Any?> = keys().asSequence().associateWith { k -> unwrap(opt(k)) }

    private fun unwrap(v: Any?): Any? = when (v) {
        is JSONObject -> v.toMap()
        is JSONArray -> (0 until v.length()).map { unwrap(v.opt(it)) }
        JSONObject.NULL -> null
        else -> v
    }

    private val BOX_NON_PROXY = setOf("direct", "block", "dns", "selector", "urltest")

    /** A WireGuard .conf ([Interface] + one [Peer]) as a Clash-style wireguard map. */
    fun wgConf(text: String, fileName: String? = null): JSONObject {
        var section = ""
        val iface = HashMap<String, String>()
        val peer = HashMap<String, String>()
        text.lines().forEach { raw ->
            val line = raw.substringBefore('#').trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("[") -> section = line.trim('[', ']').lowercase()
                '=' in line -> {
                    val k = line.substringBefore('=').trim().lowercase()
                    val v = line.substringAfter('=').trim()
                    if (section == "interface") iface[k] = v else if (section == "peer" && !peer.containsKey(k)) peer[k] = v
                }
            }
        }
        val endpoint = peer["endpoint"] ?: throw IllegalArgumentException("no Endpoint")
        val host = if (endpoint.startsWith("[")) endpoint.substringAfter('[').substringBefore(']') else endpoint.substringBeforeLast(':')
        val port = endpoint.substringAfterLast(':').toIntOrNull() ?: 51820
        val p = JSONObject().put("name", fileName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "WireGuard $host")
            .put("type", "wireguard").put("server", host).put("port", port)
            .put("private-key", iface["privatekey"] ?: throw IllegalArgumentException("no PrivateKey"))
            .put("public-key", peer["publickey"] ?: throw IllegalArgumentException("no PublicKey"))
            .put("udp", true)
        peer["presharedkey"]?.let { p.put("pre-shared-key", it) }
        V2Links.addresses(p, iface["address"].orEmpty())
        iface["mtu"]?.toIntOrNull()?.let { p.put("mtu", it) }
        peer["persistentkeepalive"]?.toIntOrNull()?.let { p.put("persistent-keepalive", it) }
        peer["allowedips"]?.let { p.put("allowed-ips", JSONArray(it.split(',').map(String::trim).filter(String::isNotEmpty))) }
        // AmneziaWG fields, when present, keep the config on mihomo (which has them).
        val awg = JSONObject()
        listOf("jc", "jmin", "jmax", "s1", "s2", "h1", "h2", "h3", "h4").forEach { k -> iface[k]?.let { v -> awg.put(k, if (k.startsWith("h")) v else v.toIntOrNull() ?: v) } }
        if (awg.length() > 0) p.put("amnezia-wg-option", awg)
        return p
    }

    /** A node from a Clash-style map; null when it lacks a type or server. */
    fun nodeFromProxy(p: JSONObject, id: String): V2Node? {
        val type = p.str("type").lowercase().let { if (it == "shadowsocks") "ss" else if (it == "socks") "socks5" else it }
        if (type.isBlank() || p.str("server").isBlank()) return null
        if (type != p.str("type")) p.put("type", type)
        return V2Node(id, p.str("name").ifBlank { "${V2Protocols.display(type)} ${p.str("server")}" }, type, p.str("server"), p.int("port"), proxy = p)
    }

    /** The node a stored entry holds; null when it cannot be read any more. */
    fun nodeOf(item: CoreItem): V2Node? = nodeOf(item.id, item.name, item.text)

    fun nodeOf(id: String, name: String, text: String): V2Node? = runCatching {
        val t = text.trim()
        if (t.startsWith("{")) {
            val env = JSONObject(t)
            when (env.optString("v2")) {
                "clash" -> nodeFromProxy(JSONObject(env.getJSONObject("p").toString()), id)?.let { n -> if (name.isNotBlank()) n.copy(name = name) else n }
                "box" -> {
                    val o = env.getJSONObject("o")
                    val deps = env.optJSONArray("deps")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
                    val server = o.str("server").ifBlank { o.optJSONArray("peers")?.optJSONObject(0)?.str("address").orEmpty() }
                    V2Node(id, name.ifBlank { o.str("tag") }, o.str("type"), server, o.int("server_port"), box = o, boxDeps = deps)
                }
                else -> null
            }
        } else {
            V2Links.parseOrThrow(t, id).let { n -> if (name.isNotBlank()) n.copy(name = name) else n }
        }
    }.getOrNull()

    fun nodes(items: List<CoreItem>): List<V2Node> = items.mapNotNull { nodeOf(it) }
}
