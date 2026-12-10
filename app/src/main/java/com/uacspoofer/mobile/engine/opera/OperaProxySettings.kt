package com.uacspoofer.mobile.engine.opera

import android.content.Context
import java.util.Locale

/**
 * Settings for the Opera Proxy layer (`libopera_proxy.so`, Alexey71/Snawoot opera-proxy).
 * Stored in app-private preferences mirroring [com.uacspoofer.mobile.engine.dnstt.DnsttSettings]
 * field conventions without requiring an [com.uacspoofer.mobile.engine.EngineMode] entry.
 */
data class OperaProxySettings(
    val country: String = DEFAULT_COUNTRY,
    val fakeSni: String? = null,
    val bootstrapViaUpstream: Boolean = false,
    val autoRegion: Boolean = false,
    val bootstrapDns: String? = null,
) {
    companion object {
        const val FIELD_COUNTRY = "country"
        const val FIELD_FAKE_SNI = "fake_sni"
        const val FIELD_BOOTSTRAP_VIA_UPSTREAM = "bootstrap_via_upstream"
        const val FIELD_AUTO_REGION = "auto_region"
        const val FIELD_BOOTSTRAP_DNS = "bootstrap_dns"

        const val COUNTRY_EU = "EU"
        const val COUNTRY_AS = "AS"
        const val COUNTRY_AM = "AM"
        const val DEFAULT_COUNTRY = COUNTRY_EU
        val VALID_COUNTRIES: Set<String> = setOf(COUNTRY_EU, COUNTRY_AS, COUNTRY_AM)

        private const val PREFS_NAME = "opera_proxy_settings"

        fun normalizeCountry(country: String): String =
            country.trim().uppercase(Locale.US)

        fun isValidCountry(country: String): Boolean =
            normalizeCountry(country) in VALID_COUNTRIES

        fun problem(country: String, fakeSni: String?, bootstrapDns: String? = null): String? {
            if (!isValidCountry(country)) {
                return "country must be one of EU, AS, AM"
            }
            val sni = fakeSni?.trim().orEmpty()
            if (sni.isNotEmpty()) {
                if (sni.startsWith("-")) return "fakeSni must not start with '-'"
                if (sni.any { it.isWhitespace() || it.isISOControl() }) {
                    return "fakeSni must not contain whitespace"
                }
            }
            val dns = bootstrapDns?.trim().orEmpty()
            if (dns.isNotEmpty()) {
                if (dns.startsWith("-")) return "bootstrapDns must not start with '-'"
                if (dns.any { it.isWhitespace() || it.isISOControl() }) {
                    return "bootstrapDns must not contain whitespace"
                }
            }
            return null
        }

        fun load(context: Context): OperaProxySettings {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val rawCountry = prefs.getString(FIELD_COUNTRY, DEFAULT_COUNTRY).orEmpty()
            val country = normalizeCountry(rawCountry).takeIf { it in VALID_COUNTRIES } ?: DEFAULT_COUNTRY
            val fakeSni = prefs.getString(FIELD_FAKE_SNI, null)?.trim()?.takeIf { it.isNotEmpty() }
            val bootstrapViaUpstream = prefs.getBoolean(FIELD_BOOTSTRAP_VIA_UPSTREAM, false)
            val autoRegion = prefs.getBoolean(FIELD_AUTO_REGION, false)
            val bootstrapDns = prefs.getString(FIELD_BOOTSTRAP_DNS, null)?.trim()?.takeIf { it.isNotEmpty() }
            return OperaProxySettings(
                country = country,
                fakeSni = fakeSni,
                bootstrapViaUpstream = bootstrapViaUpstream,
                autoRegion = autoRegion,
                bootstrapDns = bootstrapDns,
            )
        }

        fun save(context: Context, settings: OperaProxySettings) {
            problem(settings.country, settings.fakeSni, settings.bootstrapDns)?.let { throw IllegalArgumentException(it) }
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(FIELD_COUNTRY, normalizeCountry(settings.country))
                .putString(FIELD_FAKE_SNI, settings.fakeSni?.trim()?.takeIf { it.isNotEmpty() })
                .putBoolean(FIELD_BOOTSTRAP_VIA_UPSTREAM, settings.bootstrapViaUpstream)
                .putBoolean(FIELD_AUTO_REGION, settings.autoRegion)
                .putString(FIELD_BOOTSTRAP_DNS, settings.bootstrapDns?.trim()?.takeIf { it.isNotEmpty() })
                .apply()
        }
    }
}
