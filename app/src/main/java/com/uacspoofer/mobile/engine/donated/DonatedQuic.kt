package com.uacspoofer.mobile.engine.donated

import com.uacspoofer.mobile.engine.chain.CoreItem
import com.uacspoofer.mobile.engine.chain.legs.SingBoxCandidate
import com.uacspoofer.mobile.engine.singbox.SingBoxRunConfig
import java.net.URI
import java.net.URLDecoder
import org.json.JSONArray
import org.json.JSONObject

/**
 * Donated Hysteria2 / TUIC servers (UDP/QUIC), run on the app's bundled sing-box (libfoxybox.so,
 * built with QUIC). A donated server is run by a stranger who can see where the user connects, so
 * the page warns first and the engine refuses to run until the user accepted that.
 *
 * Sources: the user's own hysteria2:// / hy2:// / tuic:// links, plus [APPROVED_SOURCES], the
 * subscription URLs the owner has approved. That list ships EMPTY: the owner adds a source only
 * after checking who runs it. No server is built in.
 */
object DonatedQuic {
    /** Owner-approved donated-server subscription URLs. Empty until the owner approves one. */
    val APPROVED_SOURCES: List<String> = emptyList()

    const val FIELD_ACCEPTED = "accepted_warning"

    private val LINK = Regex("""(?i)\b(?:hysteria2|hy2|tuic)://[^\s"'<>]+""")

    fun extract(text: String): List<String> = LINK.findAll(text).map { it.value.trimEnd(')', ',', '.', ';') }.distinct().toList()

    /** The sing-box outbound for one link; null when it is not a usable Hysteria2 or TUIC link. */
    fun outbound(link: String, tag: String = "proxy"): JSONObject? = runCatching {
        val uri = URI(link.trim())
        val scheme = uri.scheme.lowercase()
        val host = uri.host?.trim('[', ']') ?: return null
        val port = if (uri.port > 0) uri.port else 443
        val q = query(uri.rawQuery)
        val user = uri.rawUserInfo?.let { URLDecoder.decode(it, "UTF-8") }.orEmpty()
        val tls = JSONObject().put("enabled", true)
            .put("server_name", q["sni"] ?: q["peer"] ?: host)
            .put("insecure", q["insecure"] == "1" || q["allow_insecure"] == "1" || q["allowInsecure"] == "1")
        q["alpn"]?.takeIf { it.isNotBlank() }?.let { a -> tls.put("alpn", JSONArray(a.split(','))) }
        when (scheme) {
            "hysteria2", "hy2" -> {
                if (user.isBlank()) return null
                JSONObject().put("type", "hysteria2").put("tag", tag).put("server", host).put("server_port", port)
                    .put("password", user).put("tls", tls).also { o ->
                        if (q["obfs"] == "salamander" && !q["obfs-password"].isNullOrBlank()) {
                            o.put("obfs", JSONObject().put("type", "salamander").put("password", q["obfs-password"]))
                        }
                    }
            }
            "tuic" -> {
                val uuid = user.substringBefore(':')
                val password = user.substringAfter(':', "")
                if (uuid.isBlank()) return null
                if (!tls.has("alpn")) tls.put("alpn", JSONArray().put("h3"))
                JSONObject().put("type", "tuic").put("tag", tag).put("server", host).put("server_port", port)
                    .put("uuid", uuid).put("password", password)
                    .put("congestion_control", q["congestion_control"] ?: "bbr")
                    .put("udp_relay_mode", q["udp_relay_mode"] ?: "native")
                    .put("tls", tls)
            }
            else -> null
        }
    }.getOrNull()

    fun name(link: String): String =
        link.substringAfter('#', "").let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            .ifBlank { runCatching { URI(link).let { "${it.scheme} ${it.host}" } }.getOrDefault(link.take(24)) }

    internal fun candidates(items: List<CoreItem>): List<SingBoxCandidate> = items.mapNotNull { item ->
        val o = outbound(item.text) ?: return@mapNotNull null
        SingBoxCandidate(
            "quic:${item.id}", "${o.getString("type")} ${o.getString("server")}",
            SingBoxRunConfig.Found("proxy", o.getString("type"), o.getString("server"), o, emptyList()),
        )
    }

    private fun query(raw: String?): Map<String, String> = raw.orEmpty().split('&').mapNotNull {
        val k = it.substringBefore('=').takeIf { k -> k.isNotBlank() } ?: return@mapNotNull null
        k to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
    }.toMap()
}
