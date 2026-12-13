package com.uacspoofer.mobile.engine.singbox

import org.json.JSONArray
import org.json.JSONObject

/**
 * Run configs for the sing-box based cores (lantern-box for Lantern, the bundled sing-box for
 * Hysteria2/TUIC): the user's proxy outbounds behind one loopback SOCKS5 inbound, nothing else.
 * Whatever inbounds, routes or DNS the imported config had are dropped; the app's own TUN relay
 * and Iran split sit in front. Format of sing-box 1.12+ (new DNS servers, default_domain_resolver).
 */
object SingBoxRunConfig {
    /** Outbound types that carry no traffic of their own; never an attempt. */
    private val NON_PROXY = setOf("direct", "block", "dns", "selector", "urltest")

    /** One proxy outbound found in an imported config, with the others it may reference (detour). */
    data class Found(val tag: String, val type: String, val server: String, val outbound: JSONObject, val siblings: List<JSONObject>)

    /**
     * The proxy outbounds in [text]: a full config with "outbounds", a JSON array of outbounds, or
     * one outbound object. Outbounds without a tag get "proxy-N". Throws when the text is not JSON.
     */
    fun proxyOutbounds(text: String): List<Found> {
        val trimmed = text.trim()
        val list: List<JSONObject> = when {
            trimmed.startsWith("[") -> JSONArray(trimmed).objects()
            else -> {
                val o = JSONObject(trimmed)
                o.optJSONArray("outbounds")?.objects() ?: listOf(o)
            }
        }
        val tagged = list.mapIndexed { i, o -> if (o.optString("tag").isBlank()) JSONObject(o.toString()).put("tag", "proxy-${i + 1}") else o }
        return tagged.filter { it.optString("type").isNotBlank() && it.optString("type") !in NON_PROXY }.map { o ->
            Found(
                tag = o.getString("tag"),
                type = o.getString("type"),
                server = o.optString("server"),
                outbound = o,
                siblings = tagged.filter { it !== o && it.optString("type") !in setOf("selector", "urltest") },
            )
        }
    }

    /**
     * [inboundTag] null leaves the SOCKS inbound untagged. lantern-box's `run` puts its
     * client-context tracker on every connection from a tagged inbound (it waits up to 5 s for a
     * client-info frame that only Lantern's own apps send, and logs an error per connection);
     * an untagged inbound is outside its match, so Lantern passes null.
     */
    fun build(socksPort: Int, found: Found, logLevel: String = "warn", inboundTag: String? = "socks-in"): String {
        val outbounds = JSONArray()
        outbounds.put(found.outbound)
        val tags = mutableSetOf(found.tag)
        found.siblings.forEach { if (tags.add(it.optString("tag"))) outbounds.put(it) }
        if ("direct" !in tags) outbounds.put(JSONObject().put("type", "direct").put("tag", "direct"))
        return JSONObject()
            .put("log", JSONObject().put("level", logLevel).put("timestamp", false))
            .put("dns", JSONObject().put("servers", JSONArray().put(JSONObject().put("type", "local").put("tag", "local"))))
            .put(
                "inbounds",
                JSONArray().put(
                    JSONObject().put("type", "socks").apply { if (inboundTag != null) put("tag", inboundTag) }
                        .put("listen", "127.0.0.1").put("listen_port", socksPort),
                ),
            )
            .put("outbounds", outbounds)
            .put("route", JSONObject().put("final", found.tag).put("default_domain_resolver", "local"))
            .toString()
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
}
