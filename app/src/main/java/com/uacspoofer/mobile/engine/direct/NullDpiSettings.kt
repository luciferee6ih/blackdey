package com.uacspoofer.mobile.engine.direct

import android.content.Context

data class NullDpiSettings(
    val enabled: Boolean = false,
    val strategy: String = DEFAULT_STRATEGY,
) {
    companion object {
        const val DEFAULT_STRATEGY = "oob:+sni"
        private const val PREFS_NAME = "direct_nulldpi_settings"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_STRATEGY = "strategy"

        val PRESETS = listOf(
            "oob:+sni" to "OOB روی SNI (پیشنهادی)",
            "split:+sni" to "برش روی SNI",
            "disorder:+sni" to "تغییر ترتیب روی SNI",
            "tlsrec:+sni" to "تقسیم رکورد TLS",
            "oob:+sni/tlsrec:+sni" to "ترکیبی OOB + TLS",
        )

        fun problem(strategy: String): String? {
            val s = strategy.trim()
            if (s.isEmpty()) return "strategy must not be empty"
            if (s.startsWith("-") || s.any { it.isWhitespace() || it.isISOControl() }) {
                return "invalid strategy"
            }
            if (s.contains("fake", ignoreCase = true)) {
                return "raw-packet fake strategies require root"
            }
            return null
        }

        fun load(context: Context): NullDpiSettings {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return NullDpiSettings(
                enabled = prefs.getBoolean(KEY_ENABLED, false),
                strategy = prefs.getString(KEY_STRATEGY, DEFAULT_STRATEGY)?.trim().orEmpty().ifBlank { DEFAULT_STRATEGY },
            )
        }

        fun save(context: Context, settings: NullDpiSettings) {
            problem(settings.strategy)?.let { throw IllegalArgumentException(it) }
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ENABLED, settings.enabled)
                .putString(KEY_STRATEGY, settings.strategy.trim())
                .apply()
        }
    }
}

