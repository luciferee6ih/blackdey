package com.uacspoofer.mobile.simorgh.servers

import java.net.URLEncoder
import com.uacspoofer.mobile.profiles.Base64Codec
import org.json.JSONObject

/**
 * A config typed in by hand on the servers screen («ساخت دستی»), turned into the share link every
 * other way of adding uses, so it is imported, checked and stored by the same code.
 */
data class ManualConfig(
    val protocol: String = "vless",
    val name: String = "",
    val address: String = "",
    val port: String = "443",
    /** UUID (VLESS/VMess), password (Trojan/Shadowsocks) or user name (SOCKS). */
    val secret: String = "",
    /** SOCKS password. */
    val password: String = "",
    /** Shadowsocks cipher. */
    val method: String = SS_METHODS.first(),
    val transport: String = "tcp",
    val security: String = "tls",
    val sni: String = "",
    val hostHeader: String = "",
    /** Path (ws, xhttp, httpupgrade) or service name (grpc). */
    val path: String = "",
    val flow: String = "",
    val fingerprint: String = "chrome",
    val publicKey: String = "",
    val shortId: String = "",
) {
    val hasTransport: Boolean get() = protocol in setOf("vless", "vmess", "trojan")
    val hasSecurity: Boolean get() = hasTransport
    val reality: Boolean get() = security == "reality"

    /** Persian reason the form cannot be saved yet, or null when it can. */
    fun problem(): String? {
        val p = port.trim().toIntOrNull()
        return when {
            address.isBlank() -> "آدرس سرور را بنویسید"
            p == null || p !in 1..65_535 -> "پورت باید عددی بین ۱ تا ۶۵۵۳۵ باشد"
            protocol in setOf("vless", "vmess") && secret.isBlank() -> "شناسه (UUID) را بنویسید"
            protocol in setOf("trojan", "ss") && secret.isBlank() -> "رمز را بنویسید"
            hasSecurity && reality && publicKey.isBlank() -> "برای Reality کلید عمومی لازم است"
            else -> null
        }
    }

    fun toUri(): String {
        val host = address.trim().let { if (it.contains(':') && !it.startsWith("[")) "[$it]" else it }
        val p = port.trim()
        val label = name.trim().ifEmpty { address.trim() }
        return when (protocol) {
            "vmess" -> vmess(label)
            "ss" -> {
                val user = Base64Codec.encode("${method.trim()}:$secret".toByteArray(Charsets.UTF_8)).trimEnd('=').replace('+', '-').replace('/', '_')
                "ss://$user@$host:$p#${enc(label)}"
            }
            "socks" -> {
                val auth = when {
                    secret.isBlank() -> ""
                    password.isBlank() -> "${enc(secret)}@"
                    else -> "${enc(secret)}:${enc(password)}@"
                }
                "socks://$auth$host:$p#${enc(label)}"
            }
            else -> {
                val q = linkedMapOf<String, String>()
                if (protocol == "vless") q["encryption"] = "none"
                q["type"] = transport
                q["security"] = security
                if (security != "none") {
                    if (sni.isNotBlank()) q["sni"] = sni.trim()
                    if (fingerprint.isNotBlank()) q["fp"] = fingerprint.trim()
                }
                if (reality) {
                    q["pbk"] = publicKey.trim()
                    if (shortId.isNotBlank()) q["sid"] = shortId.trim()
                }
                if (hostHeader.isNotBlank()) q["host"] = hostHeader.trim()
                if (path.isNotBlank()) {
                    if (transport == "grpc") q["serviceName"] = path.trim() else q["path"] = path.trim()
                }
                if (protocol == "vless" && flow.isNotBlank()) q["flow"] = flow.trim()
                val query = q.entries.joinToString("&") { (k, v) -> "$k=${enc(v)}" }
                "$protocol://${enc(secret.trim())}@$host:$p?$query#${enc(label)}"
            }
        }
    }

    private fun vmess(label: String): String {
        val json = JSONObject()
            .put("v", "2").put("ps", label).put("add", address.trim()).put("port", port.trim())
            .put("id", secret.trim()).put("aid", "0").put("scy", "auto")
            .put("net", transport).put("type", "none")
            .put("host", hostHeader.trim()).put("path", path.trim())
            .put("tls", if (security == "none") "" else security)
            .put("sni", sni.trim()).put("fp", if (security == "none") "" else fingerprint.trim())
        return "vmess://" + Base64Codec.encode(json.toString().toByteArray(Charsets.UTF_8))
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    companion object {
        val PROTOCOLS = listOf("vless", "vmess", "trojan", "ss", "socks")
        val TRANSPORTS = listOf("tcp", "ws", "grpc", "xhttp", "httpupgrade")
        val SECURITIES = listOf("none", "tls", "reality")
        val SS_METHODS = listOf("chacha20-ietf-poly1305", "aes-256-gcm", "aes-128-gcm", "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm")
        val FLOWS = listOf("", "xtls-rprx-vision")
    }
}
