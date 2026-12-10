package com.uacspoofer.mobile.engine.openrung

import android.content.Context
import java.util.Locale

data class OpenRungRelay(
    val id: String,
    val label: String,
    val country: String,
    val endpoint: String,
    val latencyMs: Long?,
    val reachable: Boolean,
)

data class OpenRungSettings(
    val selectedRelay: String = "",
    val upstreamProxy: String? = null,
) {
    companion object {
        private const val PREFS_NAME = "openrung_engine_settings"
        private const val KEY_RELAY = "selected_relay"
        private const val KEY_UPSTREAM = "upstream_proxy"

        fun problem(selectedRelay: String, upstreamProxy: String?): String? {
            val sel = selectedRelay.trim()
            if (sel.isNotEmpty()) {
                if (sel.startsWith("-")) return "selectedRelay must not start with '-'"
                if (sel.any { it.isWhitespace() || it.isISOControl() }) {
                    return "selectedRelay must not contain whitespace"
                }
            }
            val up = upstreamProxy?.trim().orEmpty()
            if (up.isNotEmpty()) {
                if (up.startsWith("-")) return "upstreamProxy must not start with '-'"
                if (up.any { it.isWhitespace() || it.isISOControl() }) {
                    return "upstreamProxy must not contain whitespace"
                }
                val lower = up.lowercase(Locale.US)
                if (!lower.startsWith("socks5://") && !lower.startsWith("socks5h://") &&
                    !lower.startsWith("http://") && !lower.startsWith("https://")
                ) {
                    return "upstreamProxy must start with socks5://, socks5h://, http:// or https://"
                }
            }
            return null
        }

        fun load(context: Context): OpenRungSettings {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return OpenRungSettings(
                selectedRelay = prefs.getString(KEY_RELAY, "").orEmpty().trim(),
                upstreamProxy = prefs.getString(KEY_UPSTREAM, null)?.trim()?.takeIf { it.isNotEmpty() },
            )
        }

        fun save(context: Context, settings: OpenRungSettings) {
            problem(settings.selectedRelay, settings.upstreamProxy)?.let { throw IllegalArgumentException(it) }
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_RELAY, settings.selectedRelay.trim())
                .putString(KEY_UPSTREAM, settings.upstreamProxy?.trim()?.takeIf { it.isNotEmpty() })
                .apply()
        }
    }
}

