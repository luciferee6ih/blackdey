package com.uacspoofer.mobile.engine.v2

import com.uacspoofer.mobile.engine.v2.V2Json.putIf
import com.uacspoofer.mobile.engine.v2.V2Json.str
import org.json.JSONArray
import org.json.JSONObject

/** The cores the V2 engine runs, each from its own add-on. */
enum class V2Core(val lib: String, val addonId: String, val label: String) {
    /** sing-box: the front core (SOCKS entry, auto-select, DNS, Iran split, fragment, mux) and most protocols. */
    BOX("libv2box.so", "v2box", "sing-box"),
    /** mihomo: Mieru, SSR, Snell, VLESS over XHTTP / with VLESS encryption, AmneziaWG junk packets. */
    META("libv2meta.so", "v2meta", "mihomo"),
    /** juicity-client: Juicity. */
    JUICITY("libv2juicity.so", "v2juicity", "juicity"),
}

/** Which cores this phone has (installed add-ons) and whether sing-box was built with NaiveProxy. */
data class V2Caps(val box: Boolean, val meta: Boolean, val juicity: Boolean, val naive: Boolean) {
    fun has(core: V2Core): Boolean = when (core) {
        V2Core.BOX -> box
        V2Core.META -> meta
        V2Core.JUICITY -> juicity
    }

    companion object {
        val ALL = V2Caps(box = true, meta = true, juicity = true, naive = true)
    }
}

/** Picks the core for a node; sing-box first, mihomo for what it lacks. */
object V2Cores {
    /** Types mihomo runs (Clash names). */
    private val META_TYPES = setOf(
        "vless", "vmess", "trojan", "ss", "ssr", "hysteria", "hysteria2", "tuic", "wireguard", "anytls",
        "mieru", "socks5", "http", "ssh", "snell",
    )

    /** The core that runs [node] on this phone ([caps]); null when none can. */
    fun route(node: V2Node, settings: V2Settings = V2Settings(), caps: V2Caps = V2Caps.ALL): V2Core? {
        if (node.box != null) return V2Core.BOX.takeIf { caps.box }
        val p = node.proxy ?: return null
        if (!caps.box) return null // sing-box is always the front core
        return when {
            node.type == "juicity" -> V2Core.JUICITY.takeIf { caps.juicity }
            node.type == "wireguard" && (settings.noise || p.has("amnezia-wg-option")) && caps.meta -> V2Core.META
            V2SingBox.convert(p, "probe", caps.naive) != null -> V2Core.BOX
            node.type in META_TYPES && caps.meta -> V2Core.META
            else -> null
        }
    }

    /** The core [node] needs on a phone that has every add-on; null for a config no core here reads. */
    fun anyCore(node: V2Node): V2Core? = route(node, V2Settings(), V2Caps.ALL)
}

/** mihomo run config: the nodes it carries, each behind its own loopback SOCKS5 listener. */
object V2Mihomo {
    /** Keys of the Clash map that are ours, not mihomo's. */
    private fun clean(p: JSONObject): JSONObject {
        val o = JSONObject(p.toString())
        o.keys().asSequence().toList().filter { it.startsWith("_") }.forEach { o.remove(it) }
        return o
    }

    /** One mihomo proxy for [node], named [name], with WireGuard junk packets when [noise] is on. */
    fun proxy(node: V2Node, name: String, noise: Boolean): JSONObject {
        val o = clean(requireNotNull(node.proxy) { "not a Clash-style node" }).put("name", name)
        if (node.type == "wireguard" && noise && !o.has("amnezia-wg-option")) {
            // Junk packets only (Jc/Jmin/Jmax): a plain WireGuard server drops them and the handshake goes on.
            o.put("amnezia-wg-option", JSONObject().put("jc", 4).put("jmin", 40).put("jmax", 70))
        }
        return o
    }

    /** [listeners]: node to the loopback port it is served on. JSON, which mihomo reads as YAML. */
    fun config(listeners: List<Pair<V2Node, Int>>, noise: Boolean): String {
        val proxies = JSONArray()
        val ls = JSONArray()
        listeners.forEachIndexed { i, (node, port) ->
            val name = "n$i"
            proxies.put(proxy(node, name, noise))
            ls.put(JSONObject().put("name", "in$i").put("type", "socks").put("listen", "127.0.0.1").put("port", port).put("udp", true).put("proxy", name))
        }
        return JSONObject()
            .put("log-level", "warning")
            .put("allow-lan", false)
            .put("ipv6", true)
            .put("mode", "rule")
            .put("unified-delay", true)
            .put("geo-auto-update", false)
            .put("profile", JSONObject().put("store-selected", false).put("store-fake-ip", false))
            .put("dns", JSONObject().put("enable", false))
            .put("proxies", proxies)
            .put("listeners", ls)
            .put("rules", JSONArray().put("MATCH,DIRECT"))
            .toString()
    }
}

/** juicity-client run config for one node, served as a loopback SOCKS5/HTTP on [port]. */
object V2Juicity {
    fun config(node: V2Node, port: Int): String {
        val p = requireNotNull(node.proxy)
        val host = p.str("server")
        val server = if (':' in host) "[$host]:${node.port}" else "$host:${node.port}"
        return JSONObject()
            .put("listen", "127.0.0.1:$port")
            .put("server", server)
            .put("uuid", p.str("uuid"))
            .put("password", p.str("password"))
            .putIf("sni", p.str("sni"))
            .put("allow_insecure", p.optBoolean("skip-cert-verify"))
            .put("congestion_control", p.str("congestion-controller").ifBlank { "bbr" })
            .putIf("pinned_certchain_sha256", p.str("pinned-certchain-sha256"))
            .put("log_level", "warn")
            .toString()
    }
}
