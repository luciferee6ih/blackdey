package com.uacspoofer.mobile.engine.sstp

import android.content.Context
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

data class SstpServer(
    val id: String,
    val host: String,
    val port: Int = 443,
    val user: String = "vpn",
    val pass: String = "vpn",
    val hub: String = "",
) {
    val address: String get() = "$host:$port"
}

data class SstpSettings(
    val servers: List<SstpServer> = emptyList(),
    val selectedId: String? = null,
    val fingerprint: String = "chrome",
    val upstreamProxy: String? = null,
    val sni: String? = null,
    val insecure: Boolean = true,
) {
    fun selectedServer(): SstpServer? =
        servers.firstOrNull { it.id == selectedId } ?: servers.firstOrNull()

    companion object {
        private const val PREFS_NAME = "sstp_engine_settings"
        private const val KEY_SERVERS = "servers_json"
        private const val KEY_SELECTED = "selected_id"
        private const val KEY_FINGERPRINT = "fingerprint"
        private const val KEY_UPSTREAM = "upstream_proxy"
        private const val KEY_SNI = "sni"
        private const val KEY_INSECURE = "insecure"

        val VALID_FINGERPRINTS = listOf("", "chrome", "firefox", "safari", "edge", "ios", "android", "random")

        fun parseServerLine(raw: String): SstpServer? {
            var line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return null
            for (prefix in listOf("https://", "http://", "sstp://")) {
                if (line.startsWith(prefix, ignoreCase = true)) {
                    line = line.substring(prefix.length)
                    break
                }
            }
            line = line.substringBefore('/').trim()
            if (line.isEmpty() || line.startsWith("-") || line.any { it.isWhitespace() || it.isISOControl() }) {
                return null
            }
            val lastColon = line.lastIndexOf(':')
            val (host, port) = if (lastColon > 0 && !line.endsWith("]")) {
                val h = line.substring(0, lastColon).trim().removePrefix("[").removeSuffix("]")
                val p = line.substring(lastColon + 1).trim().toIntOrNull() ?: return null
                h to p
            } else {
                line.removePrefix("[").removeSuffix("]") to 443
            }
            if (host.isBlank() || port !in 1..65535) return null
            val id = "${host.lowercase(Locale.US)}:$port"
            return SstpServer(id = id, host = host, port = port, user = "vpn", pass = "vpn")
        }

        fun problem(fingerprint: String, upstreamProxy: String?, sni: String?): String? {
            if (fingerprint.lowercase(Locale.US) !in VALID_FINGERPRINTS) {
                return "fingerprint must be one of ${VALID_FINGERPRINTS.filter { it.isNotEmpty() }.joinToString()}"
            }
            val up = upstreamProxy?.trim().orEmpty()
            if (up.isNotEmpty()) {
                if (up.startsWith("-") || up.any { it.isWhitespace() || it.isISOControl() }) {
                    return "invalid upstreamProxy"
                }
                val lower = up.lowercase(Locale.US)
                if (!lower.startsWith("socks5://") && !lower.startsWith("socks5h://") &&
                    !lower.startsWith("http://") && !lower.startsWith("https://")
                ) {
                    return "upstreamProxy must start with socks5://, socks5h://, http:// or https://"
                }
            }
            val s = sni?.trim().orEmpty()
            if (s.isNotEmpty() && s != "-" && (s.startsWith("-") || s.any { it.isWhitespace() || it.isISOControl() })) {
                return "invalid sni"
            }
            return null
        }

        fun load(context: Context): SstpSettings {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val list = mutableListOf<SstpServer>()
            runCatching {
                val arr = JSONArray(prefs.getString(KEY_SERVERS, "[]").orEmpty())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val host = o.optString("host").trim()
                    val port = o.optInt("port", 443)
                    if (host.isNotEmpty() && port in 1..65535) {
                        list += SstpServer(
                            id = o.optString("id").ifBlank { "$host:$port" },
                            host = host,
                            port = port,
                            user = o.optString("user", "vpn").ifBlank { "vpn" },
                            pass = o.optString("pass", "vpn").ifBlank { "vpn" },
                            hub = o.optString("hub", ""),
                        )
                    }
                }
            }
            return SstpSettings(
                servers = list,
                selectedId = prefs.getString(KEY_SELECTED, null)?.takeIf { it.isNotBlank() },
                fingerprint = prefs.getString(KEY_FINGERPRINT, "chrome").orEmpty(),
                upstreamProxy = prefs.getString(KEY_UPSTREAM, null)?.trim()?.takeIf { it.isNotEmpty() },
                sni = prefs.getString(KEY_SNI, null)?.trim()?.takeIf { it.isNotEmpty() },
                insecure = prefs.getBoolean(KEY_INSECURE, true),
            )
        }

        fun save(context: Context, settings: SstpSettings) {
            problem(settings.fingerprint, settings.upstreamProxy, settings.sni)?.let {
                throw IllegalArgumentException(it)
            }
            val arr = JSONArray()
            settings.servers.forEach { s ->
                arr.put(
                    JSONObject()
                        .put("id", s.id)
                        .put("host", s.host)
                        .put("port", s.port)
                        .put("user", s.user)
                        .put("pass", s.pass)
                        .put("hub", s.hub),
                )
            }
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SERVERS, arr.toString())
                .putString(KEY_SELECTED, settings.selectedId)
                .putString(KEY_FINGERPRINT, settings.fingerprint.lowercase(Locale.US))
                .putString(KEY_UPSTREAM, settings.upstreamProxy?.trim()?.takeIf { it.isNotEmpty() })
                .putString(KEY_SNI, settings.sni?.trim()?.takeIf { it.isNotEmpty() })
                .putBoolean(KEY_INSECURE, settings.insecure)
                .apply()
        }
    }
}

