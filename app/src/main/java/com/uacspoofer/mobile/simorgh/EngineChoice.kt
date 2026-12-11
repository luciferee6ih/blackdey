package com.uacspoofer.mobile.simorgh

import android.content.Context
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.EngineModeChangeResult
import com.uacspoofer.mobile.engine.EngineModeStore
import com.uacspoofer.mobile.engine.pow.PowEngineSettings
import com.uacspoofer.mobile.engine.pow.PowEngineStore
import com.uacspoofer.mobile.engine.cloudflare.CfWarpOverVless
import com.uacspoofer.mobile.simorgh.auto.AutoEngineStore

/**
 * The rows of the «موتور اتصال» screen, by their real names. Several rows can share one
 * [EngineMode]: WARP UAC runs Cloudflare WARP or Psiphon depending on its exit mode, so each is its
 * own choice here, named after the engine. Chains (Psiphon over WARP, Tor over DIRECT, ...) are not
 * rows: they are a «لایهٔ زیر» option on the base engine's settings page ([ChainOptions]) and the
 * base row runs the chain when the option is on.
 */
enum class EngineChoice(
    val title: String,
    val subtitleFa: String,
    val mode: EngineMode?,
    val powExit: String? = null,
) {
    AUTO("Auto", "انتخاب خودکار سریع‌ترین موتور سالم", null),
    XRAY("Xray", "VLESS، VMess، Trojan، Reality · کانفیگ و اشتراک خودتان", EngineMode.XRAY_CF),
    V2(EngineMode.V2.label, "کانفیگ خودتان با هر پروتکل: Hysteria2، TUIC، WireGuard، SS، Mieru و…", EngineMode.V2),
    WARP("WARP", "WireGuard / MASQUE روی شبکه‌ی کلودفلر", EngineMode.UAC_POW, PowEngineSettings.EXIT_WARP),
    PSIPHON("Psiphon", "بدون کانفیگ، مقاوم در فیلترینگ سنگین", EngineMode.UAC_POW, PowEngineSettings.EXIT_PSIPHON),
    DIRECT("DIRECT UAC", "بدون سرور، عبور مستقیم از فیلتر (DPI)", EngineMode.UAC_DIRECT),
    TOR("Tor", "پل‌های WebTunnel · بیشترین ناشناسی، سرعت کمتر", EngineMode.TOR_WEBTUNNEL),
    CLOUDFLARE(EngineMode.CLOUDFLARE.label, "ورکر VLESS خودتان یا WARP، با خروجی Psiphon یا Tor", EngineMode.CLOUDFLARE),
    GEPH("Geph", "بدون ایمیل و فایل، حساب رایگان ناشناس داخل برنامه", EngineMode.GEPH),
    LANTERN_CORE(EngineMode.LANTERN.label, "کانفیگ lantern-box که گردانندهٔ سرور داده", EngineMode.LANTERN),
    OPERA(EngineMode.OPERA.label, "پراکسی رایگان Opera، بدون حساب و کانفیگ", EngineMode.OPERA),
    FLUXCORE(EngineMode.FLUXCORE.label, "پراکسی رایگان WireGuard / AmneziaWG / WG-TLS، بدون کانفیگ", EngineMode.FLUXCORE),
    OPENRUNG(EngineMode.OPENRUNG.label, "شبکهٔ رله‌های OpenRung، بدون کانفیگ", EngineMode.OPENRUNG),
    SSTP(EngineMode.SSTP.label, "سرورهای MS-SSTP / SoftEther / VPN Gate", EngineMode.SSTP),
    AMNEZIA("Amnezia", "سرورهای داخلی، یا کانفیگ AmneziaWG خودتان (.conf، QR یا لینک)", EngineMode.AMNEZIA),
    OUTLINE("Outline", "سرورهای داخلی، یا کلید Outline خودتان (ss://، ssconf:// یا QR)", EngineMode.OUTLINE),
    OPENVPN("OpenVPN", "سرورهای داوطلب VPN Gate بدون فایل، یا پروفایل .ovpn خودتان", EngineMode.OPENVPN),
    WIREGUARD("Windscribe", "حساب رایگان Windscribe خودتان، ضد سانسور ایران", EngineMode.WIREGUARD),
    FIREFOX("Firefox VPN", "MASQUE با حساب فایرفاکس خودتان", EngineMode.FOXY_FIREFOX),
    SNOWFLAKE_CORE(EngineMode.SNOWFLAKE.label, "بدون فایل: Tor از راه پراکسی‌های داوطلب WebRTC", EngineMode.SNOWFLAKE),
    UNBOUNDED_CORE(EngineMode.UNBOUNDED.label, "پراکسی‌های داوطلب WebRTC (سرور هماهنگ‌کننده و خروجی خودتان)", EngineMode.UNBOUNDED),
    DONATED_QUIC_CORE(EngineMode.DONATED_QUIC.label, "سرورهای اهدایی UDP/QUIC، با هشدار", EngineMode.DONATED_QUIC),
    URNETWORK(EngineMode.URNETWORK.label, "شبکهٔ اشتراکی URnetwork با حساب خودتان؛ تنها یا از روی DIRECT", EngineMode.URNETWORK),
    DNSTT_CORE(EngineMode.DNSTT.label, "آخرین راه: تونل DNS با سرور dnstt خودتان", EngineMode.DNSTT),
    ;

    companion object {
        /**
         * The order of the «انتخاب دستی» list, top first. Change the order here and only here;
         * a row left out of this array is appended at the end in declaration order.
         */
        val MANUAL_ORDER: List<EngineChoice> = listOf(
            // Owner's order (2026-12-11): V2, Xray, Firefox VPN, Windscribe, WARP, Psiphon, Geph.
            V2, XRAY, FIREFOX, WIREGUARD, WARP, PSIPHON, GEPH,
            // Then: serverless / no-config engines first, own-config engines next, last resorts at the end.
            DIRECT, CLOUDFLARE, OPERA, FLUXCORE, TOR, SNOWFLAKE_CORE, LANTERN_CORE, OPENRUNG, URNETWORK, SSTP,
            OPENVPN, AMNEZIA, OUTLINE, DONATED_QUIC_CORE, DNSTT_CORE,
        )

        /**
         * Rows kept only so old saved selections still read: Lantern Unbounded is now a choice on
         * the Lantern row's settings ([ChainOptions.lantern]), not a row of its own.
         */
        val FOLDED: Set<EngineChoice> = setOf(UNBOUNDED_CORE)

        /** The manual rows in [MANUAL_ORDER] (Auto excluded, each row once). */
        fun manual(): List<EngineChoice> {
            val ordered = MANUAL_ORDER.filter { it != AUTO && it !in FOLDED }.distinct()
            return ordered + entries.filter { it != AUTO && it !in ordered && it !in FOLDED }
        }

        /** The row that matches what is selected now. Chain modes show as their base engine's row. */
        fun current(autoOn: Boolean, mode: EngineMode, powExit: String, options: ChainOptions = ChainOptions()): EngineChoice = when {
            autoOn -> AUTO
            mode == EngineMode.UAC_POW -> when (powExit) {
                PowEngineSettings.EXIT_WARP -> WARP
                else -> PSIPHON // EXIT_PSIPHON, and EXIT_CHAIN (Psiphon over WARP)
            }
            mode == EngineMode.DIRECT_PSIPHON -> if (options.directRow && options.direct == DirectChain.PSIPHON) DIRECT else PSIPHON
            mode == EngineMode.DIRECT_TOR -> if (options.directRow && options.direct == DirectChain.TOR) DIRECT else TOR
            mode == EngineMode.UNBOUNDED -> LANTERN_CORE
            mode == EngineMode.DIRECT_URNETWORK -> if (options.directRow && options.direct == DirectChain.URNETWORK) DIRECT else URNETWORK
            mode == EngineMode.WARP_PSIPHON -> WARP
            mode == EngineMode.CLOUDFLARE && options.cloudflareViaWarp -> WARP
            else -> entries.firstOrNull { it.mode == mode } ?: XRAY
        }

        /**
         * One time: a selection an older build saved as a chain row (Psiphon + WARP, WARP → Psiphon,
         * DIRECT → Tor, DIRECT → Psiphon) turns on the matching option of its base engine, so that
         * row keeps running the same chain. The saved engine mode itself is left as it is.
         */
        fun migrateSavedChain(context: Context) {
            val app = context.applicationContext
            val store = ChainOptionsStore.get(app)
            val mode = EngineModeStore.get(app).snapshot()
            // Unbounded left the list after the first migration ran: fold it in whenever it is saved.
            if (mode == EngineMode.UNBOUNDED && store.snapshot().lantern != LanternVia.UNBOUNDED) {
                store.update { it.copy(lantern = LanternVia.UNBOUNDED) }
            }
            if (store.migrated()) return
            val exit = PowEngineStore.get(app).snapshot().exitMode
            ChainOptions.migrate(mode, exit, store.snapshot())?.let { (_, next) -> store.update { next } }
            store.markMigrated()
        }

        /** Applies a row. Returns false when the engine cannot change while connected. */
        fun apply(context: Context, choice: EngineChoice): Boolean {
            val app = context.applicationContext
            val auto = AutoEngineStore.get(app)
            if (choice == AUTO) {
                auto.update { it.copy(enabled = true) }
                return true
            }
            val chains = ChainOptionsStore.get(app)
            val resolved = chains.snapshot().resolve(choice) ?: return false
            val mode = resolved.mode
            val pow = PowEngineStore.get(app)
            val modes = EngineModeStore.get(app)
            val connState = com.uacspoofer.mobile.core.ConnectionStateStore.state.value
            // WARP and Psiphon (and Psiphon over WARP) share one engine mode, so setMode() alone
            // lets a switch between them through while connected: the row changed but the running
            // session kept the old exit. Block it like any other engine change.
            val exitChange = resolved.powExit != null && mode == modes.snapshot() &&
                pow.snapshot().exitMode != resolved.powExit
            if (exitChange && !com.uacspoofer.mobile.engine.canChangeEngineMode(connState)) return false
            // Same for WARP over VLESS and the Cloudflare row: one engine mode, two setups.
            val viaWarp = choice == WARP && mode == EngineMode.CLOUDFLARE
            val cfSetupChange = mode == EngineMode.CLOUDFLARE && mode == modes.snapshot() &&
                chains.snapshot().cloudflareViaWarp != viaWarp
            if (cfSetupChange && !com.uacspoofer.mobile.engine.canChangeEngineMode(connState)) return false
            if (modes.setMode(mode) == EngineModeChangeResult.BLOCKED_WHILE_ACTIVE) return false
            resolved.powExit?.let { exit ->
                val now = pow.snapshot()
                if (now.exitMode != exit) pow.save(now.copy(exitMode = exit))
            }
            if (mode == EngineMode.DIRECT_TOR || mode == EngineMode.DIRECT_PSIPHON || mode == EngineMode.DIRECT_URNETWORK) {
                val viaDirect = choice == DIRECT
                if (chains.snapshot().directRow != viaDirect) chains.update { it.copy(directRow = viaDirect) }
            }
            if (mode == EngineMode.CLOUDFLARE) {
                if (viaWarp) CfWarpOverVless.enable(app) else CfWarpOverVless.disable(app)
                if (chains.snapshot().cloudflareViaWarp != viaWarp) chains.update { it.copy(cloudflareViaWarp = viaWarp) }
            }
            if (auto.snapshot().enabled) auto.update { it.copy(enabled = false) }
            return true
        }

        /**
         * After a chain option changed on a settings page: when [choice] is the selected row (and
         * Auto is off), apply it again so the new option takes effect. False when it is selected
         * but the engine cannot change while connected (the option applies from the next pick).
         */
        fun reapplyIfSelected(context: Context, choice: EngineChoice): Boolean {
            val app = context.applicationContext
            if (AutoEngineStore.get(app).snapshot().enabled) return true
            val selected = current(
                autoOn = false,
                mode = EngineModeStore.get(app).snapshot(),
                powExit = PowEngineStore.get(app).snapshot().exitMode,
                options = ChainOptionsStore.get(app).snapshot(),
            )
            return if (selected == choice) apply(app, choice) else true
        }
    }
}

/** Real, user-facing name of an engine (never the old Persian codenames). */
fun engineDisplayName(mode: EngineMode, powExit: String = PowEngineSettings.EXIT_CHAIN): String = when (mode) {
    EngineMode.UAC_POW -> when (powExit) {
        PowEngineSettings.EXIT_WARP -> EngineChoice.WARP.title
        PowEngineSettings.EXIT_PSIPHON -> EngineChoice.PSIPHON.title
        else -> PSIPHON_OVER_WARP_TITLE
    }
    else -> mode.label
}

/** Name of Psiphon running over WARP (WARP UAC's chain exit). */
const val PSIPHON_OVER_WARP_TITLE = "Psiphon + WARP"
