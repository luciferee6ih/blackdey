package com.uacspoofer.mobile.engine.fluxcore

import android.content.Context
import java.util.Locale

enum class FluxcoreTransport(val cliFlag: String, val labelFa: String) {
    AUTO("--auto", "خودکار (WG / AWG / WG-TLS)"),
    SPEED("--speed", "سریع (WG)"),
    STEALTH("--stealth", "ضد فیلتر (WG-TLS / AWG)");

    companion object {
        fun fromStored(raw: String?): FluxcoreTransport =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

data class FluxcoreSettings(
    val transport: FluxcoreTransport = FluxcoreTransport.AUTO,
    val country: String = "",
    val upstreamProxy: String? = null,
    val recoveryKey: String? = null,
) {
    companion object {
        private const val PREFS_NAME = "fluxcore_engine_settings"
        private const val KEY_TRANSPORT = "transport"
        private const val KEY_COUNTRY = "country"
        private const val KEY_UPSTREAM = "upstream_proxy"
        private const val KEY_RECOVERY = "recovery_key"

        fun normalizeCountry(raw: String): String = raw.trim()

        fun problem(country: String, upstreamProxy: String?): String? {
            val c = country.trim()
            if (c.isNotEmpty()) {
                if (c.startsWith("-")) return "country must not start with '-'"
                if (c.any { it.isISOControl() }) return "country contains control characters"
                val code = c.substringBefore(':').trim()
                if (code.length != 2 || !code.all { it in 'a'..'z' || it in 'A'..'Z' }) {
                    return "country must be a 2-letter ISO code or CODE:CITY"
                }
            }
            val up = upstreamProxy?.trim().orEmpty()
            if (up.isNotEmpty()) {
                if (up.startsWith("-")) return "upstreamProxy must not start with '-'"
                if (up.any { it.isWhitespace() || it.isISOControl() }) {
                    return "upstreamProxy must not contain whitespace"
                }
                val lower = up.lowercase(Locale.US)
                if (!lower.startsWith("socks5://") && !lower.startsWith("http://") && !lower.startsWith("https://")) {
                    return "upstreamProxy must start with socks5://, http:// or https://"
                }
            }
            return null
        }

        fun load(context: Context): FluxcoreSettings {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return FluxcoreSettings(
                transport = FluxcoreTransport.fromStored(prefs.getString(KEY_TRANSPORT, null)),
                country = prefs.getString(KEY_COUNTRY, "").orEmpty().trim(),
                upstreamProxy = prefs.getString(KEY_UPSTREAM, null)?.trim()?.takeIf { it.isNotEmpty() },
                recoveryKey = prefs.getString(KEY_RECOVERY, null)?.trim()?.takeIf { it.isNotEmpty() },
            )
        }

        fun save(context: Context, settings: FluxcoreSettings) {
            problem(settings.country, settings.upstreamProxy)?.let { throw IllegalArgumentException(it) }
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_TRANSPORT, settings.transport.name)
                .putString(KEY_COUNTRY, normalizeCountry(settings.country))
                .putString(KEY_UPSTREAM, settings.upstreamProxy?.trim()?.takeIf { it.isNotEmpty() })
                .putString(KEY_RECOVERY, settings.recoveryKey?.trim()?.takeIf { it.isNotEmpty() })
                .apply()
        }
    }
}

