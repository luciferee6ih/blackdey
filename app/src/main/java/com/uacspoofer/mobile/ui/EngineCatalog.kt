package com.uacspoofer.mobile.ui

import androidx.compose.material.icons.Icons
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
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material.icons.outlined.VpnLock
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.uacspoofer.mobile.engine.EngineMode

/**
 * Display identity of an engine: Latin and Persian name, a one-line subtitle and a
 * Material icon. Only the visual layer reads this; engine logic keeps using [EngineMode].
 */
internal data class EngineInfo(
    val key: String,
    val latin: String,
    val persian: String,
    val subtitleEn: String,
    val subtitleFa: String,
    val icon: ImageVector,
    /** The selectable engine, or null for a sub-engine or one that is not shipped yet. */
    val mode: EngineMode? = null,
)

@Composable
internal fun EngineInfo.displayName(): String = homeText(latin, persian)

@Composable
internal fun EngineInfo.subtitle(): String = homeText(subtitleEn, subtitleFa)

internal object EngineCatalog {
    val Parvaz = EngineInfo(
        key = "xray", latin = "Xray", persian = "Xray",
        subtitleEn = "Your configs and subscriptions", subtitleFa = "کانفیگ‌ها و لینک اشتراک خودت",
        icon = Icons.Outlined.FlightTakeoff, mode = EngineMode.XRAY_CF,
    )
    val Sayeh = EngineInfo(
        key = "tor", latin = "Tor", persian = "Tor",
        subtitleEn = "Layered route over bridges", subtitleFa = "مسیر چندلایه از روی پل‌ها",
        icon = Icons.Outlined.Layers, mode = EngineMode.TOR_WEBTUNNEL,
    )
    val Shahpar = EngineInfo(
        key = "pow", latin = EngineMode.UAC_POW.label, persian = EngineMode.UAC_POW.label,
        subtitleEn = "Chains WARP, Psiphon and WebTunnel", subtitleFa = "زنجیره‌ی WARP، Psiphon و WebTunnel",
        icon = Icons.Outlined.Shield, mode = EngineMode.UAC_POW,
    )
    val Tir = EngineInfo(
        key = "direct", latin = EngineMode.UAC_DIRECT.label, persian = EngineMode.UAC_DIRECT.label,
        subtitleEn = "Direct, no server", subtitleFa = "مستقیم، بدون سرور",
        icon = Icons.Outlined.NearMe, mode = EngineMode.UAC_DIRECT,
    )

    // Sub-engines shown inside Shahpar, Sayeh and the live route.
    val Nur = EngineInfo(
        key = "warp", latin = "WARP", persian = "WARP",
        subtitleEn = "Fast cloud tunnel", subtitleFa = "تونل ابری سریع",
        icon = Icons.Outlined.WbSunny,
    )
    val Abr = EngineInfo(
        key = "psiphon", latin = "Psiphon", persian = "Psiphon",
        subtitleEn = "Wide, resilient network", subtitleFa = "شبکه‌ی گسترده و مقاوم",
        icon = Icons.Outlined.Cloud,
    )
    val Pol = EngineInfo(
        key = "webtunnel", latin = "WebTunnel", persian = "WebTunnel",
        subtitleEn = "Hidden web bridges", subtitleFa = "پل‌های پنهان وب",
        icon = Icons.Outlined.Link,
    )
    val Auto = EngineInfo(
        key = "auto", latin = "Auto", persian = "خودکار",
        subtitleEn = "Picks the best route", subtitleFa = "بهترین مسیر خودکار",
        icon = Icons.Outlined.AutoAwesome,
    )

    /** Engine 5: Firefox VPN with the user's own Firefox account; country page holds sign-in. */
    val Rubah = EngineInfo(
        key = "foxy", latin = "Firefox VPN", persian = "Firefox VPN",
        subtitleEn = "Firefox VPN", subtitleFa = "فایرفاکس وی‌پی‌ان",
        icon = Icons.Outlined.Pets, mode = EngineMode.FOXY_FIREFOX,
    )

    /** Engine 6: WireGuard (own configs, Proton VPN, Windscribe) on Xray's userspace outbound. */
    val WireGuard = EngineInfo(
        key = "wireguard", latin = "Windscribe", persian = "Windscribe",
        subtitleEn = "Your free Windscribe account (WireGuard)", subtitleFa = "حساب رایگان Windscribe خودت (WireGuard)",
        icon = Icons.Outlined.VpnKey, mode = EngineMode.WIREGUARD,
    )

    /** Engine 7: Geph, free anonymous account made in the app (or the user's own). */
    val Geph = EngineInfo(
        key = "geph", latin = "Geph", persian = "Geph",
        subtitleEn = "Free, no e-mail or file", subtitleFa = "رایگان، بدون ایمیل و فایل",
        icon = Icons.Outlined.Hub, mode = EngineMode.GEPH,
    )

    /** Engine 8: Amnezia, a built-in pool plus the user's own AmneziaWG configs. */
    val Amnezia = EngineInfo(
        key = "amnezia", latin = "Amnezia", persian = "Amnezia",
        subtitleEn = "Built-in pool or your own AmneziaWG configs", subtitleFa = "سرورهای داخلی یا کانفیگ AmneziaWG خودتان",
        icon = Icons.Outlined.Security, mode = EngineMode.AMNEZIA,
    )

    /** Engine 9: Outline, a built-in pool plus the user's own Outline access keys. */
    val Outline = EngineInfo(
        key = "outline", latin = "Outline", persian = "Outline",
        subtitleEn = "Built-in pool or your own Outline access keys", subtitleFa = "سرورهای داخلی یا کلید Outline خودتان",
        icon = Icons.Outlined.Key, mode = EngineMode.OUTLINE,
    )

    /** Engine 10: OpenVPN, the public VPN Gate servers plus the user's own .ovpn profiles. */
    val OpenVpn = EngineInfo(
        key = "openvpn", latin = "OpenVPN", persian = "OpenVPN",
        subtitleEn = "VPN Gate volunteer servers or your own .ovpn", subtitleFa = "سرورهای داوطلب VPN Gate یا پروفایل .ovpn خودتان",
        icon = Icons.Outlined.VpnLock, mode = EngineMode.OPENVPN,
    )

    /** Engine 11: WARP outer leg, Psiphon picks the exit through it. */
    val WarpPsiphon = EngineInfo(
        key = "warp_psiphon", latin = EngineMode.WARP_PSIPHON.label, persian = EngineMode.WARP_PSIPHON.label,
        subtitleEn = "Psiphon exit through WARP", subtitleFa = "خروجی Psiphon از روی WARP",
        icon = Icons.Outlined.Route, mode = EngineMode.WARP_PSIPHON,
    )

    /** Engine 12: DIRECT UAC carries Tor's bridge connection. */
    val DirectTor = EngineInfo(
        key = "direct_tor", latin = EngineMode.DIRECT_TOR.label, persian = EngineMode.DIRECT_TOR.label,
        subtitleEn = "Tor bridges through DIRECT UAC", subtitleFa = "پل‌های Tor از روی DIRECT UAC",
        icon = Icons.Outlined.Route, mode = EngineMode.DIRECT_TOR,
    )

    /** Engine 13: DIRECT UAC carries Psiphon's dial. */
    val DirectPsiphon = EngineInfo(
        key = "direct_psiphon", latin = EngineMode.DIRECT_PSIPHON.label, persian = EngineMode.DIRECT_PSIPHON.label,
        subtitleEn = "Psiphon through DIRECT UAC", subtitleFa = "Psiphon از روی DIRECT UAC",
        icon = Icons.Outlined.Route, mode = EngineMode.DIRECT_PSIPHON,
    )

    /** Tor through WebRTC volunteer proxies. */
    val Snowflake = EngineInfo(
        key = EngineMode.SNOWFLAKE.id, latin = EngineMode.SNOWFLAKE.label, persian = EngineMode.SNOWFLAKE.label,
        subtitleEn = "Tor through WebRTC volunteer proxies", subtitleFa = "Tor از راه پراکسی‌های داوطلب WebRTC (Snowflake)",
        icon = Icons.Outlined.AcUnit, mode = EngineMode.SNOWFLAKE,
    )

    /** lantern-box configs from an operator. */
    val Lantern = EngineInfo(
        key = EngineMode.LANTERN.id, latin = EngineMode.LANTERN.label, persian = EngineMode.LANTERN.label,
        subtitleEn = "lantern-box configs from an operator", subtitleFa = "کانفیگ lantern-box که گردانندهٔ سرور به شما داده",
        icon = Icons.Outlined.Lightbulb, mode = EngineMode.LANTERN,
    )

    /** Unbounded WebRTC volunteer peers. */
    val Unbounded = EngineInfo(
        key = EngineMode.UNBOUNDED.id, latin = EngineMode.UNBOUNDED.label, persian = EngineMode.UNBOUNDED.label,
        subtitleEn = "Unbounded WebRTC volunteer peers", subtitleFa = "پراکسی‌های داوطلب WebRTC با Unbounded",
        icon = Icons.Outlined.Groups, mode = EngineMode.UNBOUNDED,
    )

    /** donated Hysteria2/TUIC servers. */
    val DonatedQuic = EngineInfo(
        key = EngineMode.DONATED_QUIC.id, latin = EngineMode.DONATED_QUIC.label, persian = EngineMode.DONATED_QUIC.label,
        subtitleEn = "donated Hysteria2/TUIC servers", subtitleFa = "سرورهای اهدایی Hysteria2/TUIC",
        icon = Icons.Outlined.Speed, mode = EngineMode.DONATED_QUIC,
    )

    /** DNS tunnel (dnstt), last resort. */
    val Dnstt = EngineInfo(
        key = EngineMode.DNSTT.id, latin = EngineMode.DNSTT.label, persian = EngineMode.DNSTT.label,
        subtitleEn = "DNS tunnel (dnstt), last resort", subtitleFa = "تونل DNS (dnstt)، آخرین راه",
        icon = Icons.Outlined.Dns, mode = EngineMode.DNSTT,
    )

    /** Every known engine, in rail order. */
    val all: List<EngineInfo> = listOf(
        Parvaz, Sayeh, Shahpar, Tir, Rubah, WireGuard, Geph, Amnezia, Outline, OpenVpn,
        WarpPsiphon, DirectTor, DirectPsiphon,
        Snowflake,
        Lantern,
        Unbounded,
        DonatedQuic,
        Dnstt,
    )
    val subEngines: List<EngineInfo> = listOf(Nur, Abr, Pol, Auto)

    /** Engines that can be picked on the home rail: one per shipped [EngineMode]. */
    val rail: List<EngineInfo> by lazy {
        EngineMode.entries.map { mode -> all.firstOrNull { it.mode == mode } ?: fallback(mode) }
    }

    fun of(mode: EngineMode): EngineInfo = all.firstOrNull { it.mode == mode } ?: fallback(mode)

    private fun fallback(mode: EngineMode) = EngineInfo(
        key = mode.name.lowercase(), latin = mode.name, persian = mode.name,
        subtitleEn = "", subtitleFa = "", icon = Icons.Outlined.AutoAwesome, mode = mode,
    )
}

internal val EngineMode.info: EngineInfo get() = EngineCatalog.of(this)
