package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.dnstt.DnsttSettings
import com.uacspoofer.mobile.engine.firewall.FirewallEngine
import com.uacspoofer.mobile.engine.donated.DonatedQuic
import com.uacspoofer.mobile.engine.chain.legs.SnowflakeInnerLeg
import com.uacspoofer.mobile.engine.lantern.LanternConfigs
import com.uacspoofer.mobile.engine.lantern.UnboundedSettings
import com.uacspoofer.mobile.engine.snowflake.SnowflakeTorrc

/** The engine-specific part of a single-core engine's page (on [ChainPage]): what the user can give it. */
internal fun LazyListScope.coreEngineInputs(mode: EngineMode) {
    when (mode) {
        EngineMode.SNOWFLAKE -> item(key = "sf-bridges") {
            CoreFieldEditor(
                mode, SnowflakeInnerLeg.FIELD_BRIDGES,
                title = "پل snowflake خودتان (اختیاری)",
                hint = "Bridge snowflake 192.0.2.3:80 … url=… fronts=…",
                footer = "بدون این، پل‌های رسمی Snowflake (همان‌هایی که پروژهٔ Tor در client/torrc منتشر می‌کند) استفاده می‌شود. " +
                    "اگر از bridges.torproject.org یا Tor Browser خط پل snowflake تازه گرفتید، این‌جا بگذارید تا اول امتحان شود.",
                multiline = true,
                validate = { if (SnowflakeTorrc.parse(it).isEmpty()) "خط پل snowflake معتبری پیدا نشد" else null },
            )
        }
        EngineMode.LANTERN -> {
            item(key = "ln-note") {
                SNote(
                    "این موتور سرور آماده ندارد. کانفیگ JSON هستهٔ lantern-box (یا sing-box) را که گردانندهٔ یک سرور به شما داده وارد کنید. " +
                        "شبکهٔ خود Lantern با حساب و برنامهٔ خود Lantern کار می‌کند و این برنامه به آن دسترسی ندارد؛ هیچ سروری از برنامه‌های دیگر برداشته نشده.",
                )
            }
            item(key = "ln-items") {
                CoreItemsEditor(
                    mode, title = "کانفیگ‌های lantern-box",
                    footer = "یک کانفیگ کامل با بخش outbounds، یا فقط فهرست outboundها. ورودی‌ها، مسیرها و DNS کانفیگ کنار گذاشته می‌شوند؛ هر خروجی جدا امتحان می‌شود. کانفیگ‌ها رمزگذاری‌شده روی گوشی می‌مانند.",
                    pasteHint = "{\"outbounds\": [ … ]}",
                ) { text, file -> LanternConfigs.parseImport(text, file).let { (items, note) -> CoreParse(items, note) } }
            }
        }
        EngineMode.UNBOUNDED -> {
            item(key = "ub-freddie") {
                CoreFieldEditor(
                    mode, UnboundedSettings.FIELD_FREDDIE,
                    title = "سرور هماهنگ‌کننده (freddie)",
                    hint = "https://…",
                    footer = "نشانی‌ها را کسی می‌دهد که این شبکهٔ داوطلبان را راه انداخته (سرور خروجی با حالت SOCKS5، سرور هماهنگ‌کننده و صفحهٔ داوطلبان). در برنامه هیچ نشانی از پیش نیست.",
                )
            }
            item(key = "ub-egress") {
                CoreFieldEditor(mode, UnboundedSettings.FIELD_EGRESS, title = "سرور خروجی (egress)", hint = "wss://…")
            }
        }
        EngineMode.DONATED_QUIC -> {
            item(key = "q-warn") {
                SNote(
                    "هشدار: این سرورها اهدایی‌اند و گردانندهٔ هر سرور می‌تواند ببیند به چه سایت‌هایی وصل می‌شوید. برای کارهای حساس از آن استفاده نکنید. " +
                        "منبع‌های اهدایی فقط پس از تأیید گردانندهٔ برنامه اضافه می‌شوند؛ در این نسخه هیچ منبعی تأیید نشده (${DonatedQuic.APPROVED_SOURCES.size}).",
                    tone = LocalSx.current.warn,
                )
            }
            item(key = "q-accept") {
                val context = androidx.compose.ui.platform.LocalContext.current
                val store = androidx.compose.runtime.remember(context) { com.uacspoofer.mobile.engine.chain.CoreInputStore.get(context) }
                val all by store.all.collectAsStateWithLifecycle()
                val on = all[mode.id]?.fields?.get(DonatedQuic.FIELD_ACCEPTED) == "1"
                SGroup { SToggleRow(null, "هشدار را خواندم و می‌پذیرم", "بدون این، موتور وصل نمی‌شود", on) { runCatching { store.setField(mode, DonatedQuic.FIELD_ACCEPTED, if (it) "1" else "") } } }
            }
            item(key = "q-items") {
                CoreItemsEditor(
                    mode, title = "لینک‌های Hysteria2 / TUIC",
                    footer = "لینک hysteria2:// (یا hy2://) و tuic:// که خودتان دارید. روی هستهٔ sing-box داخل برنامه اجرا می‌شود.",
                    pasteHint = "hysteria2://… یا tuic://…",
                ) { text, _ ->
                    val links = DonatedQuic.extract(text).filter { DonatedQuic.outbound(it) != null }
                    CoreParse(links.map { it to DonatedQuic.name(it) }, if (links.isEmpty()) "لینک Hysteria2 یا TUIC معتبری پیدا نشد" else null)
                }
            }
        }
        EngineMode.DNSTT -> {
            item(key = "dn-domain") {
                CoreFieldEditor(
                    mode, DnsttSettings.FIELD_DOMAIN, title = "دامنهٔ تونل", hint = "t.example.com",
                    footer = "از کسی که سرور dnstt را راه انداخته؛ سرور باید جریان‌ها را به یک پراکسی SOCKS5 بدهد. در برنامه هیچ سروری از پیش نیست.",
                )
            }
            item(key = "dn-key") { CoreFieldEditor(mode, DnsttSettings.FIELD_PUBKEY, title = "کلید عمومی سرور (۶۴ رقم hex)", hint = "0123…") }
            item(key = "dn-res") {
                CoreFieldEditor(
                    mode, DnsttSettings.FIELD_RESOLVER, title = "Resolver (اختیاری)", hint = "udp:IP:53 · dot:HOST:853 · https://…/dns-query",
                    footer = "خالی: DNS خود گوشی روی UDP، که وقتی فقط DNS باز است معمولاً تنها راه است.",
                )
            }
        }
        EngineMode.V2 -> v2EngineInputs()
        EngineMode.URNETWORK, EngineMode.DIRECT_URNETWORK -> {
            val m = EngineMode.URNETWORK
            item(key = "ur-user") {
                CoreFieldEditor(
                    m, com.uacspoofer.mobile.engine.urnetwork.UrnetworkSettings.FIELD_USER, title = "حساب URnetwork (ایمیل یا شماره)", hint = "you@example.com",
                    footer = "حساب رایگان خودتان در ur.io. در برنامه هیچ حسابی از پیش نیست.",
                )
            }
            item(key = "ur-pass") { CoreFieldEditor(m, com.uacspoofer.mobile.engine.urnetwork.UrnetworkSettings.FIELD_PASSWORD, title = "رمز", hint = "••••••", password = true) }
            item(key = "ur-code") {
                CoreFieldEditor(
                    m, com.uacspoofer.mobile.engine.urnetwork.UrnetworkSettings.FIELD_AUTH_CODE, title = "کد ورود (اختیاری، به جای رمز)", hint = "auth code",
                    footer = "اگر کد ورود یا JWT دارید، ایمیل و رمز لازم نیست.",
                )
            }
            item(key = "ur-country") {
                CoreFieldEditor(
                    m, com.uacspoofer.mobile.engine.urnetwork.UrnetworkSettings.FIELD_COUNTRY, title = "کشور خروجی (اختیاری)", hint = "Germany",
                    footer = "خالی: بهترین ارائه‌دهندهٔ در دسترس.",
                )
            }
        }
        else -> Unit
    }
    manualFirewallFor(mode)?.let { engine -> item(key = "manual-fw") { ManualFirewallSection(engine) } }
}

/** The manual firewall card a chain / single-core page shows; null where the engine cannot take one. */
internal fun manualFirewallFor(mode: EngineMode): FirewallEngine? = when (mode) {
    EngineMode.V2 -> FirewallEngine.V2
    EngineMode.DONATED_QUIC -> FirewallEngine.QUIC
    EngineMode.LANTERN -> FirewallEngine.LANTERN
    EngineMode.SNOWFLAKE -> FirewallEngine.SNOWFLAKE
    EngineMode.DNSTT -> FirewallEngine.DNSTT
    // Chains: the card of the leg that speaks TLS (WARP's MASQUE outer leg, Tor's WebTunnel bridges).
    EngineMode.WARP_PSIPHON -> FirewallEngine.MASQUE
    EngineMode.DIRECT_TOR -> FirewallEngine.TOR
    else -> null
}
