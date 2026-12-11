package com.uacspoofer.mobile.ui.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.FlightTakeoff
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material.icons.outlined.Route as ChainRouteIcon
import androidx.compose.material.icons.outlined.VpnLock
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.ui.graphics.vector.ImageVector
import com.uacspoofer.mobile.engine.EngineMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** User-facing engine name: the real name (Xray, Tor + WebTunnel, ...), no codenames. */
val EngineMode.fa: String
    get() = com.uacspoofer.mobile.simorgh.engineDisplayName(this)

val EngineMode.icon: ImageVector
    get() = when (this) {
        EngineMode.XRAY_CF -> Icons.Outlined.FlightTakeoff
        EngineMode.TOR_WEBTUNNEL -> Icons.Outlined.Layers
        EngineMode.UAC_POW -> Icons.Outlined.Shield
        EngineMode.UAC_DIRECT -> Icons.Outlined.NearMe
        EngineMode.FOXY_FIREFOX -> Icons.Outlined.Pets
        EngineMode.WIREGUARD -> Icons.Outlined.VpnKey
        EngineMode.GEPH -> Icons.Outlined.Hub
        EngineMode.OPERA -> Icons.Outlined.Public
        EngineMode.FLUXCORE -> Icons.Outlined.Security
        EngineMode.OPENRUNG -> Icons.Outlined.Hub
        EngineMode.SSTP -> Icons.Outlined.VpnLock
        EngineMode.CLOUDFLARE -> Icons.Outlined.Cloud
        EngineMode.V2 -> Icons.Outlined.Hub
        EngineMode.AMNEZIA -> Icons.Outlined.Security
        EngineMode.OUTLINE -> Icons.Outlined.Key
        EngineMode.OPENVPN -> Icons.Outlined.VpnLock
        EngineMode.WARP_PSIPHON, EngineMode.DIRECT_TOR, EngineMode.DIRECT_PSIPHON -> Icons.Outlined.ChainRouteIcon
        EngineMode.DNSTT -> Icons.Outlined.Dns
        EngineMode.URNETWORK, EngineMode.DIRECT_URNETWORK -> Icons.Outlined.Hub
        EngineMode.DONATED_QUIC -> Icons.Outlined.Speed
        EngineMode.UNBOUNDED -> Icons.Outlined.Groups
        EngineMode.LANTERN -> Icons.Outlined.Lightbulb
        EngineMode.SNOWFLAKE -> Icons.Outlined.AcUnit
    }

val EngineMode.descFa: String
    get() = when (this) {
        EngineMode.XRAY_CF -> "VLESS، VMess، Trojan، Reality · کانفیگ و اشتراک خودتان"
        EngineMode.TOR_WEBTUNNEL -> "شبکه‌ی Tor از روی پل‌های WebTunnel"
        EngineMode.UAC_POW -> "Cloudflare WARP و Psiphon"
        EngineMode.UAC_DIRECT -> "مستقیم، بدون سرور (عبور از DPI)"
        EngineMode.FOXY_FIREFOX -> "Firefox VPN (MASQUE) با حساب خودتان"
        EngineMode.WIREGUARD -> "کانفیگ WireGuard خودتان، Proton VPN یا Windscribe با حساب خودتان"
        EngineMode.OPERA -> "پروکسی رایگان Opera، بدون ثبت‌نام؛ اروپا، آسیا یا آمریکا"
        EngineMode.FLUXCORE -> "پراکسی محلی رایگان با WireGuard، AmneziaWG و WG-TLS"
        EngineMode.OPENRUNG -> "شبکه رله‌های OpenRung با انتخاب خودکار یا دستی"
        EngineMode.SSTP -> "تونل SSTP / SoftEther / VPN Gate با شبیه‌سازی اثر انگشت TLS"
        EngineMode.CLOUDFLARE -> "VLESS روی Worker و WARP همراه با حالت خروج (Psiphon / Tor / زنجیره)"
        EngineMode.V2 -> "V2: کانفیگ و اشتراک خودتان با هر پروتکل (VLESS، Hysteria2، TUIC، WireGuard، SS، Mieru، Naive و…) روی sing-box"
        EngineMode.GEPH -> "Geph رایگان، بدون ایمیل و فایل؛ یا حساب Geph خودتان"
        EngineMode.AMNEZIA -> "سرورهای داخلی، یا کانفیگ AmneziaWG خودتان (.conf، QR، لینک یا کلید vpn://)"
        EngineMode.OUTLINE -> "سرورهای داخلی، یا کلید Outline خودتان (ss://، کلید پویای ssconf:// یا QR)"
        EngineMode.OPENVPN -> "سرورهای داوطلب VPN Gate بدون فایل، یا پروفایل .ovpn خودتان"
        EngineMode.WARP_PSIPHON -> "زنجیره: WARP لایهٔ اول، Psiphon از روی آن خروجی را انتخاب می‌کند"
        EngineMode.DIRECT_TOR -> "زنجیره: DIRECT UAC اتصال پل‌های Tor را حمل می‌کند"
        EngineMode.DIRECT_PSIPHON -> "زنجیره: DIRECT UAC اتصال Psiphon را حمل می‌کند"
        EngineMode.DNSTT -> "تونل DNS (dnstt): آخرین راه وقتی فقط DNS باز است؛ کند"
        EngineMode.URNETWORK -> "شبکهٔ اشتراکی URnetwork با حساب خودتان"
        EngineMode.DIRECT_URNETWORK -> "از روی DIRECT UAC، برای وقتی که سرورهای URnetwork مستقیم در دسترس نیستند"
        EngineMode.DONATED_QUIC -> "سرورهای اهدایی Hysteria2 / TUIC (UDP/QUIC)؛ با هشدار"
        EngineMode.UNBOUNDED -> "Lantern Unbounded: پراکسی داوطلب WebRTC؛ سرور هماهنگ‌کننده و خروجی را خودتان وارد می‌کنید"
        EngineMode.LANTERN -> "Lantern (lantern-box): کانفیگ‌هایی که گردانندهٔ سرور به شما داده؛ Samizdat، Reflex، Hysteria2X و بقیه"
        EngineMode.SNOWFLAKE -> "Tor با Snowflake: پراکسی‌های داوطلب WebRTC به‌جای پل ثابت"
    }

object SubEngines {
    data class Sub(val key: String, val fa: String, val latin: String, val desc: String, val icon: ImageVector)
    val NUR = Sub("warp", "Cloudflare WARP", "WARP", "تونل WireGuard/MASQUE کلودفلر", Icons.Outlined.WbSunny)
    val ABR = Sub("psiphon", "Psiphon", "Psiphon", "شبکه‌ی گسترده و مقاوم Psiphon", Icons.Outlined.Cloud)
    val POL = Sub("webtunnel", "WebTunnel", "WebTunnel", "پل‌های پنهان وب برای Tor", Icons.Outlined.Link)
    val AUTO_ICON = Icons.Outlined.AutoAwesome
    val all = listOf(NUR, ABR, POL)
}

/** Amount and Persian unit, base 1024 like every other traffic figure in the app. */
fun formatBytesFa(bytes: Long): Pair<String, String> = com.uacspoofer.mobile.vpn.TrafficFormat.bytesFa(bytes)

fun formatDurationFa(seconds: Long): String {
    val s = seconds.coerceAtLeast(0L)
    val h = s / 3600
    val m = (s % 3600) / 60
    return when {
        h > 0 && m > 0 -> "$h ساعت $m دقیقه"
        h > 0 -> "$h ساعت"
        m > 0 -> "$m دقیقه"
        else -> "کمتر از ۱ دقیقه"
    }
}

fun clock(seconds: Long): String {
    val s = seconds.coerceAtLeast(0L)
    return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
}

/** Home timer text for a session that started at [startMs] (0 = none). Never negative. */
fun sessionClockText(startMs: Long, nowMs: Long): String =
    if (startMs > 0) clock(((nowMs - startMs) / 1000).coerceAtLeast(0)) else "00:00:00"

/** Persian weekday initial of an epoch day: ش ی د س چ پ ج. */
fun weekdayFa(epochDay: Long): String = when (LocalDate.ofEpochDay(epochDay).dayOfWeek.value) {
    6 -> "ش"; 7 -> "ی"; 1 -> "د"; 2 -> "س"; 3 -> "چ"; 4 -> "پ"; else -> "ج"
}

fun relativeDayFa(ms: Long): String {
    if (ms <= 0) return ""
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return when (val diff = today.toEpochDay() - day.toEpochDay()) {
        0L -> "امروز"
        1L -> "دیروز"
        else -> "$diff روز پیش"
    }
}

fun timeAgoFa(ms: Long): String {
    if (ms <= 0) return ""
    val min = (System.currentTimeMillis() - ms) / 60_000L
    return when {
        min < 1 -> "همین حالا"
        min < 60 -> "$min دقیقه پیش"
        min < 1440 -> "${min / 60} ساعت پیش"
        else -> "${min / 1440} روز پیش"
    }
}

fun mbps(v: Double?): String = when {
    v == null -> "—"
    v >= 100 -> String.format(Locale.US, "%.0f", v)
    v >= 10 -> String.format(Locale.US, "%.1f", v)
    else -> String.format(Locale.US, "%.2f", v)
}

/** Official channel (owner, 1.1). */
const val SIMORGH_TELEGRAM_HANDLE = "@theacproject"
const val SIMORGH_TELEGRAM_URL = "https://t.me/theacproject"

/** Support and troubleshooting group, next to the channel everywhere users ask for help. */
const val SIMORGH_SUPPORT_GROUP_HANDLE = "@theacprojectgp"
const val SIMORGH_SUPPORT_GROUP_URL = "https://t.me/theacprojectgp"
const val SIMORGH_SUPPORT_GROUP_TITLE = "گروه حل مشکلات"

fun openTelegramChannel(context: android.content.Context) = openTelegram(context, SIMORGH_TELEGRAM_URL)

fun openSupportGroup(context: android.content.Context) = openTelegram(context, SIMORGH_SUPPORT_GROUP_URL)

private fun openTelegram(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/**
 * Usage line of a subscription: "۱۹٫۵ گیگابایت مصرف از ۵۰ گیگابایت · ۳۰٫۵ باقی‌مانده".
 * Null when the server and the config names said nothing about traffic.
 */
fun subscriptionUsageFa(sub: com.uacspoofer.mobile.profiles.Subscription): String? {
    val total = sub.totalBytes
    val used = sub.usedBytes ?: if (total != null) sub.remainingBytes?.let { (total - it).coerceAtLeast(0L) } else null
    val remaining = sub.remainingBytes ?: if (total != null && used != null) (total - used).coerceAtLeast(0L) else null
    fun f(b: Long) = formatBytesFa(b).let { (v, u) -> "$v $u" }
    return when {
        total != null && used != null -> "${f(used)} مصرف از ${f(total)}" + (remaining?.let { " · ${f(it)} باقی‌مانده" } ?: "")
        total != null && remaining != null -> "${f(remaining)} باقی‌مانده از ${f(total)}"
        remaining != null -> "${f(remaining)} باقی‌مانده"
        total != null -> "حجم کل ${f(total)}"
        used != null -> "${f(used)} مصرف‌شده" + if (sub.userInfo?.unlimited == true) " · نامحدود" else ""
        sub.userInfo?.unlimited == true -> "حجم نامحدود"
        else -> null
    }
}

/**
 * Expiry text and whether it is urgent, or null when the plan has no expiry (missing or 0).
 * Under a day left reads in hours, so a plan written as "1D" does not show "۰ روز".
 */
fun subscriptionExpiryFa(
    sub: com.uacspoofer.mobile.profiles.Subscription,
    nowMillis: Long = System.currentTimeMillis(),
): Pair<String, Boolean>? {
    val at = sub.expireAt?.takeIf { it > 0L } ?: return null
    val leftMs = at * 1000L - nowMillis
    return when {
        leftMs <= 0L -> "منقضی شده" to true
        leftMs < 3_600_000L -> "کمتر از ۱ ساعت تا انقضا" to true
        leftMs < 86_400_000L -> "${com.uacspoofer.mobile.vpn.TrafficFormat.faDigits((leftMs / 3_600_000L).toString())} ساعت تا انقضا" to true
        else -> {
            val days = leftMs / 86_400_000L
            "${com.uacspoofer.mobile.vpn.TrafficFormat.faDigits(days.toString())} روز تا انقضا" to (days < 3)
        }
    }
}
