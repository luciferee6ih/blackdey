package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.lazy.LazyListScope
import com.uacspoofer.mobile.engine.EngineMode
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
        else -> Unit
    }
}
