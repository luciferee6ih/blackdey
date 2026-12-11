package com.uacspoofer.mobile.engine.foxy

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * The free Firefox account's data allowance, as Mozilla's own Guardian service reports it in the
 * `X-Quota-Limit` / `X-Quota-Remaining` / `X-Quota-Reset` headers of `/api/v1/fpn/token`
 * (or `X-Quota-Unlimited: true`). Firefox reads the same headers, with a HEAD request when it
 * only wants the numbers. Pure; [FoxyQuotaStore] keeps the last reading across restarts.
 */
data class FoxyQuota(
    val remainingBytes: Long? = null,
    val maxBytes: Long? = null,
    /** Epoch seconds the allowance resets at, when Mozilla said. */
    val resetEpochSeconds: Long? = null,
    val unlimited: Boolean = false,
    /** When this reading was taken (epoch ms); 0 = never. */
    val atMs: Long = 0L,
) {
    val known: Boolean get() = unlimited || remainingBytes != null

    /** Share left, 0..1, when both numbers are known. */
    val fraction: Float?
        get() {
            val left = remainingBytes ?: return null
            val max = maxBytes?.takeIf { it > 0 } ?: return null
            return (left.toDouble() / max.toDouble()).coerceIn(0.0, 1.0).toFloat()
        }

    val exhausted: Boolean get() = !unlimited && remainingBytes != null && remainingBytes <= 0L

    /** Under [LOW_FRACTION] left (or none): the app warns. */
    val low: Boolean get() = exhausted || (!unlimited && (fraction ?: 1f) < LOW_FRACTION)

    /** "38.2 GB / 50.0 GB · 76%" (Latin digits; the caller isolates it in RTL text). */
    fun amountText(): String = when {
        unlimited -> "∞"
        remainingBytes == null -> ""
        else -> buildString {
            append(formatBytes(remainingBytes))
            maxBytes?.takeIf { it > 0 }?.let { append(" / ").append(formatBytes(it)) }
            fraction?.let { append(" · ").append((it * 100).toInt()).append('%') }
        }
    }

    fun encode(): String = JSONObject()
        .put("remaining", remainingBytes ?: -1L)
        .put("max", maxBytes ?: -1L)
        .put("reset", resetEpochSeconds ?: -1L)
        .put("unlimited", unlimited)
        .put("at", atMs)
        .toString()

    companion object {
        const val LOW_FRACTION = 0.10f

        fun decode(raw: String?): FoxyQuota = runCatching {
            if (raw.isNullOrBlank()) return FoxyQuota()
            val o = JSONObject(raw)
            FoxyQuota(
                remainingBytes = o.optLong("remaining", -1L).takeIf { it >= 0 },
                maxBytes = o.optLong("max", -1L).takeIf { it >= 0 },
                resetEpochSeconds = o.optLong("reset", -1L).takeIf { it > 0 },
                unlimited = o.optBoolean("unlimited", false),
                atMs = o.optLong("at", 0L),
            )
        }.getOrDefault(FoxyQuota())

        /**
         * From the response headers. Null when Mozilla sent none (older edge), so an earlier
         * reading is kept instead of being wiped. Remaining above the limit is clamped.
         */
        fun fromHeaders(header: (String) -> String?, nowMs: Long): FoxyQuota? {
            if (header("X-Quota-Unlimited")?.trim().equals("true", ignoreCase = true)) {
                return FoxyQuota(unlimited = true, atMs = nowMs)
            }
            val max = header("X-Quota-Limit")?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
                ?: header("Quota-Limit")?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
            val left = header("X-Quota-Remaining")?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
                ?: header("Quota-Remaining")?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
            if (left == null && max == null) return null
            val reset = parseReset(header("X-Quota-Reset") ?: header("Quota-Reset"))
            return FoxyQuota(
                remainingBytes = if (left != null && max != null) minOf(left, max) else left,
                maxBytes = max,
                resetEpochSeconds = reset,
                atMs = nowMs,
            )
        }

        /** RFC 3339 / ISO 8601 (what Mozilla sends) or plain Unix seconds / milliseconds. */
        fun parseReset(raw: String?): Long? {
            val value = raw?.trim().orEmpty()
            if (value.isEmpty()) return null
            value.toLongOrNull()?.let { n ->
                return when {
                    n > 100_000_000_000L -> n / 1000L
                    n > 0L -> n
                    else -> null
                }
            }
            return runCatching { java.time.OffsetDateTime.parse(value).toEpochSecond() }.getOrNull()
                ?: runCatching { java.time.Instant.parse(value).epochSecond }.getOrNull()
        }

        fun formatBytes(bytes: Long): String {
            val kb = 1024.0
            return when {
                bytes >= kb * kb * kb -> String.format(java.util.Locale.US, "%.1f GB", bytes / (kb * kb * kb))
                bytes >= kb * kb -> String.format(java.util.Locale.US, "%.1f MB", bytes / (kb * kb))
                bytes >= kb -> String.format(java.util.Locale.US, "%.0f KB", bytes / kb)
                else -> "$bytes B"
            }
        }

        /** Whether a new reading just crossed into "low" (the warning is logged once per crossing). */
        fun crossedIntoLow(before: FoxyQuota, after: FoxyQuota): Boolean = after.low && !before.low
    }
}

/** Last [FoxyQuota] reading, kept in plain prefs (numbers only, nothing secret). */
object FoxyQuotaStore {
    private const val PREFS = "foxy_quota_v1"
    private const val KEY = "quota"
    private val mutable = MutableStateFlow(FoxyQuota())
    val quota: StateFlow<FoxyQuota> = mutable.asStateFlow()
    @Volatile private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val raw = runCatching {
                context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            }.getOrNull()
            val stored = FoxyQuota.decode(raw)
            if (mutable.value.atMs < stored.atMs) mutable.value = stored
            loaded = true
        }
    }

    /** Stores a reading; returns the previous one. */
    fun publish(context: Context, next: FoxyQuota): FoxyQuota {
        load(context)
        val before = mutable.value
        mutable.value = next
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, next.encode()).apply()
        }
        if (FoxyQuota.crossedIntoLow(before, next)) {
            AppLogger.w("Quota", "Firefox VPN data is low: ${next.amountText()}")
        }
        return before
    }

    fun clear(context: Context) {
        mutable.value = FoxyQuota()
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        }
    }
}
