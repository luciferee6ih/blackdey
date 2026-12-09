package com.uacspoofer.mobile.engine.pow.sni

import android.content.Context
import android.content.SharedPreferences
import com.uacspoofer.mobile.engine.pow.PowNetworkScoreboard

data class LearnedSni(
    val sni: String,
    val ipFamily: String,
    val ip: String = "",
    val latencyMs: Long = 0L,
    val savedAtMs: Long = 0L,
)

class SmartSniStore internal constructor(
    private val prefs: SharedPreferences,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    fun load(netKey: String): LearnedSni? {
        if (netKey.isBlank()) return null
        val sni = prefs.getString(KEY_SNI_PREFIX + netKey, null)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val savedAt = prefs.getLong(KEY_AT_PREFIX + netKey, 0L)
        if (savedAt <= 0L) return null
        val age = clockMs() - savedAt
        if (age < 0L || age > TTL_MS) {
            invalidate(netKey)
            return null
        }
        val family = prefs.getString(KEY_FAMILY_PREFIX + netKey, FAMILY_V4) ?: FAMILY_V4
        val ip = prefs.getString(KEY_IP_PREFIX + netKey, "").orEmpty()
        val latency = prefs.getLong(KEY_LATENCY_PREFIX + netKey, 0L)
        return LearnedSni(
            sni = sni,
            ipFamily = family,
            ip = ip,
            latencyMs = latency,
            savedAtMs = savedAt,
        )
    }

    fun freshSni(context: Context): String? =
        load(PowNetworkScoreboard.networkKey(context))?.sni

    fun save(
        netKey: String,
        sni: String,
        ipFamily: String,
        ip: String = "",
        latencyMs: Long = 0L,
    ) {
        val cleanSni = sni.trim().lowercase()
        if (netKey.isBlank() || !SmartSniCandidates.isValidHostname(cleanSni)) return
        val family = if (ipFamily == FAMILY_V6) FAMILY_V6 else FAMILY_V4
        prefs.edit()
            .putString(KEY_SNI_PREFIX + netKey, cleanSni)
            .putString(KEY_FAMILY_PREFIX + netKey, family)
            .putString(KEY_IP_PREFIX + netKey, ip.trim())
            .putLong(KEY_LATENCY_PREFIX + netKey, latencyMs.coerceAtLeast(0L))
            .putLong(KEY_AT_PREFIX + netKey, clockMs())
            .apply()
    }

    fun saveForCurrentNetwork(context: Context, result: SniProbeResult) {
        if (!result.ok) return
        val netKey = PowNetworkScoreboard.networkKey(context)
        val family = if (SniScanner.isIpv6(result.ip)) FAMILY_V6 else FAMILY_V4
        save(
            netKey = netKey,
            sni = result.sni,
            ipFamily = family,
            ip = result.ip,
            latencyMs = result.latencyMs,
        )
    }

    fun invalidate(netKey: String) {
        if (netKey.isBlank()) return
        prefs.edit()
            .remove(KEY_SNI_PREFIX + netKey)
            .remove(KEY_FAMILY_PREFIX + netKey)
            .remove(KEY_IP_PREFIX + netKey)
            .remove(KEY_LATENCY_PREFIX + netKey)
            .remove(KEY_AT_PREFIX + netKey)
            .apply()
    }

    fun invalidateCurrent(context: Context) {
        invalidate(PowNetworkScoreboard.networkKey(context))
    }

    fun clearAll() {
        val keys = prefs.all.keys.filter { key ->
            key.startsWith(KEY_SNI_PREFIX) ||
                key.startsWith(KEY_FAMILY_PREFIX) ||
                key.startsWith(KEY_IP_PREFIX) ||
                key.startsWith(KEY_LATENCY_PREFIX) ||
                key.startsWith(KEY_AT_PREFIX)
        }
        if (keys.isEmpty()) return
        prefs.edit().also { editor -> keys.forEach(editor::remove) }.apply()
    }

    companion object {
        const val TTL_MS = 12L * 60 * 60 * 1000
        const val FAMILY_V4 = "v4"
        const val FAMILY_V6 = "v6"
        private const val PREFS = "uac_pow_smart_sni_v1"
        private const val KEY_SNI_PREFIX = "sni_"
        private const val KEY_FAMILY_PREFIX = "fam_"
        private const val KEY_IP_PREFIX = "ip_"
        private const val KEY_LATENCY_PREFIX = "lat_"
        private const val KEY_AT_PREFIX = "at_"

        @Volatile
        private var instance: SmartSniStore? = null

        fun get(context: Context): SmartSniStore = instance ?: synchronized(this) {
            instance ?: SmartSniStore(
                context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
            ).also { instance = it }
        }
    }
}
