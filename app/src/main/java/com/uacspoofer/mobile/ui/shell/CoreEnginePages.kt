package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.lazy.LazyListScope
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.chain.legs.SnowflakeInnerLeg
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
        else -> Unit
    }
}
