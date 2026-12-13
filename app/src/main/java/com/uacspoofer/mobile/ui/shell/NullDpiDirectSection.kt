package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uacspoofer.mobile.engine.direct.NullDpiSettings
import com.uacspoofer.mobile.engine.direct.NullDpiSidecar

/**
 * Optional switch «ضد فیلتر (NullDPI)» to embed inside `DirectSettingsScreen`.
 * Shown in DirectSettingsScreen; DirectConnectionCoordinator routes Xray direct traffic
 * through NullDpiSidecar SOCKS5 when NullDpiSettings.enabled.
 */
@Composable
internal fun NullDpiDirectSection() {
    val context = LocalContext.current
    val sx = LocalSx.current
    val bundled = remember(context) { NullDpiSidecar.isBundled(context) }
    var saved by remember(context) { mutableStateOf(NullDpiSettings.load(context)) }

    SGroup(
        title = "ضد فیلتر (NullDPI)",
        footer = "بدون نیاز به سرور خارجی؛ با تکه‌تکه کردن ClientHello و DoH داخلی از فیلتر SNI عبور می‌کند.",
    ) {
        SToggleRow(
            icon = Icons.Outlined.Shield,
            title = "ضد فیلتر (NullDPI)",
            subtitle = if (bundled) "جایگزینی مسیر DIRECT با هسته NullDPI" else "موتور NullDPI روی گوشی نیست (تنظیمات › موتورهای داخل برنامه)",
            checked = saved.enabled && bundled,
            enabled = bundled,
        ) { on ->
            val next = saved.copy(enabled = on)
            NullDpiSettings.save(context, next)
            saved = next
        }
        if (saved.enabled && bundled) {
            RowDivider()
            Column(Modifier.padding(14.dp)) {
                SText("استراتژی", size = 13.sp, color = sx.textDim)
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NullDpiSettings.PRESETS.forEach { (id, label) ->
                        SChip(
                            text = label,
                            selected = saved.strategy == id,
                            onClick = {
                                val next = saved.copy(strategy = id)
                                NullDpiSettings.save(context, next)
                                saved = next
                            },
                        )
                    }
                }
            }
        }
    }
}

