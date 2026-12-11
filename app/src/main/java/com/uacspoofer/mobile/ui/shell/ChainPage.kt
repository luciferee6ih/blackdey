package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.chain.ChainAvailability
import com.uacspoofer.mobile.engine.chain.ChainOuter
import com.uacspoofer.mobile.engine.chain.ChainPhase
import com.uacspoofer.mobile.engine.chain.ChainSpecs
import com.uacspoofer.mobile.engine.chain.ChainStatusStore
import com.uacspoofer.mobile.engine.chain.ChainStore
import com.uacspoofer.mobile.engine.chain.ExitRotationStore
import com.uacspoofer.mobile.simorgh.SelectionActions
import com.uacspoofer.mobile.simorgh.Target
import com.uacspoofer.mobile.simorgh.countryName

/**
 * One page for each chain engine: what carries what, whether this build has both cores, the
 * live step while connecting, the exit once connected, and a reset of the remembered Iranian
 * exits. There is nothing to import: each chain picks its exit itself.
 */
@Composable
internal fun ChainPage(mode: EngineMode, onBack: () -> Unit, onConnect: () -> Unit, header: (LazyListScope.() -> Unit)? = null) {
    val context = LocalContext.current
    val spec = remember(mode) { ChainSpecs.of(mode) } ?: return
    val status by ChainStatusStore.status.collectAsStateWithLifecycle()
    val missing = remember(context, spec) { ChainAvailability.missing(context, spec) }
    var message by remember { mutableStateOf<String?>(null) }
    val mine = status.engineId == mode.id

    val single = spec.outer == ChainOuter.NONE
    SubPage(
        title = mode.label, onBack = onBack,
        subtitle = if (single) mode.descFa else "لایهٔ اول ${spec.outer.label}، لایهٔ دوم ${spec.inner.label}",
    ) {
        header?.invoke(this)
        if (missing != null && missingAddons(context, mode).isNotEmpty()) item(key = "missing") {
            AddonMissingNote(mode)
        } else if (missing != null) item(key = "missing") {
            SNote("هستهٔ لازم برای ${if (single) "این موتور" else "این زنجیره"} در این نسخه از برنامه نیست: $missing", tone = LocalSx.current.warn)
        }
        if (mode == EngineMode.DIRECT_TOR) item(key = "pt") {
            SNote("برای این زنجیره، WebTunnel باید از نسخهٔ جدید third_party/webtunnel-client ساخته شده باشد؛ نسخهٔ قدیمی پراکسی را نمی‌پذیرد و خطای «proxy» در گزارش زنده دیده می‌شود.")
        }
        if (single) item(key = "how") {
            SNote(
                "${spec.inner.label} یک SOCKS5 محلی روی گوشی باز می‌کند و ترافیک دستگاه از آن رد می‌شود. " +
                    "بعد از اتصال، یک درخواست واقعی و بررسی کشور خروجی انجام می‌شود؛ اگر خروجی ایران بود، آن مورد کنار گذاشته می‌شود و بعدی امتحان می‌شود. " +
                    "سایت‌های ایرانی (.ir) اگر «سایت‌های ایرانی مستقیم» روشن باشد از تونل رد نمی‌شوند. هر مرحله با برچسب ${spec.tag} در گزارش زنده می‌آید.",
            )
        }
        coreEngineInputs(mode)
        if (!single) item(key = "how") {
            SNote(
                "${spec.outer.label} یک SOCKS5 محلی روی گوشی باز می‌کند و ${spec.inner.label} همهٔ اتصال‌هایش را از داخل آن می‌زند. " +
                    "بعد از اتصال، یک درخواست واقعی و بررسی کشور خروجی انجام می‌شود؛ اگر خروجی ایران بود، آن مورد کنار گذاشته می‌شود و بعدی امتحان می‌شود. " +
                    "سایت‌های ایرانی (.ir) اگر «سایت‌های ایرانی مستقیم» روشن باشد از تونل رد نمی‌شوند. هر مرحله با برچسب ${spec.tag} در گزارش زنده می‌آید.",
            )
        }
        item(key = "auto") {
            Row(
                Modifier.fillMaxWidth().sxCard(LocalSx.current, highlight = true)
                    .sxClick { SelectionActions.apply(context, Target(mode, ""), onConnect) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.AutoAwesome, null, tint = LocalSx.current.accent)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SText("اتصال با ${mode.label}", size = 15.sp)
                    SText(
                        if (mine && status.phase == ChainPhase.CONNECTED && status.countryCode.isNotBlank())
                            "خروجی ${countryName(status.countryCode).ifEmpty { status.countryCode }}"
                        else "خودکار؛ اگر خروجی ایران بود، بعدی",
                        size = 12.sp, color = LocalSx.current.textDim, maxLines = 1,
                    )
                }
                if (mine && status.phase == ChainPhase.CONNECTED) PingPill(status.latencyMs, failed = false)
            }
        }
        if (mine && status.phase != ChainPhase.IDLE && status.detail.isNotBlank()) item(key = "status") {
            SNote(status.detail, tone = if (status.phase == ChainPhase.FAILED) LocalSx.current.bad else LocalSx.current.accent)
        }
        item(key = "reset") {
            SGroup {
                ExitRotationToggle()
                RowDivider()
                SRow(Icons.Outlined.Delete, "فراموش کردن خروجی‌های ایران", "موردهایی که خروجی ایران داشتند دوباره به ترتیب عادی امتحان می‌شوند") {
                    ChainStore.get(context).forget(mode)
                    message = "پاک شد"
                }
            }
        }
        message?.let { m -> item(key = "msg") { SNote(m) } }
    }
}

/**
 * «چرخش خودکار خروجی» (off by default): while connected, a chain or single-core engine measures
 * its exit every minute and swaps to the best-scored other exit when throughput stays low,
 * without dropping hop 1. Applies from the next connect.
 */
@Composable
internal fun ExitRotationToggle() {
    val context = LocalContext.current
    val store = remember(context) { ExitRotationStore.get(context) }
    val on by store.enabled.collectAsStateWithLifecycle()
    SToggleRow(
        Icons.Outlined.Autorenew, "چرخش خودکار خروجی",
        "در موتورهای زنجیره‌ای و تک‌هسته‌ای: اگر سرعت چند بار پشت‌سرهم پایین بماند، خروجی عوض می‌شود بی‌آنکه لایهٔ اول قطع شود. هر دقیقه یک دانلود کوچک (۲۵۶KB) برای اندازه‌گیری. از اتصال بعدی.",
        on,
    ) { store.setEnabled(it) }
}

/** The Lantern row's page: the network choice on top, then that network's own inputs. */
@Composable
internal fun LanternPage(onBack: () -> Unit, onConnect: () -> Unit) {
    val context = LocalContext.current
    val options by remember(context) { com.uacspoofer.mobile.simorgh.ChainOptionsStore.get(context) }.options.collectAsStateWithLifecycle()
    val mode = if (options.lantern == com.uacspoofer.mobile.simorgh.LanternVia.UNBOUNDED) EngineMode.UNBOUNDED else EngineMode.LANTERN
    androidx.compose.runtime.key(mode) {
        ChainPage(mode, onBack = onBack, onConnect = onConnect, header = { item(key = "lantern-via") { LanternViaSection() } })
    }
}

/** The URnetwork row's page: the chain-under option on top, then sign-in and status. */
@Composable
internal fun UrnetworkPage(onBack: () -> Unit, onConnect: () -> Unit) {
    val context = LocalContext.current
    val options by remember(context) { com.uacspoofer.mobile.simorgh.ChainOptionsStore.get(context) }.options.collectAsStateWithLifecycle()
    val mode = if (options.urnetwork == com.uacspoofer.mobile.simorgh.UrnetworkUnder.DIRECT) EngineMode.DIRECT_URNETWORK else EngineMode.URNETWORK
    androidx.compose.runtime.key(mode) {
        ChainPage(mode, onBack = onBack, onConnect = onConnect, header = { item(key = "ur-under") { UrnetworkChainSection() } })
    }
}
