package com.uacspoofer.mobile.ui.shell

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.engine.cloudflare.CfEngineSettings
import com.uacspoofer.mobile.engine.cloudflare.CfWarpOverVless
import com.uacspoofer.mobile.engine.cloudflare.CfWarpRegistrar
import com.uacspoofer.mobile.simorgh.ChainOptionsStore
import com.uacspoofer.mobile.simorgh.EngineChoice
import com.uacspoofer.mobile.simorgh.PsiphonUnder
import com.uacspoofer.mobile.simorgh.TorUnder
import com.uacspoofer.mobile.simorgh.WarpChain
import kotlinx.coroutines.launch

/**
 * Which WARP UAC row opened its shared settings page (WARP and Psiphon are one engine with one
 * page). The engines list sets it before opening the page; anywhere else the page follows the
 * selected exit.
 */
internal object PowSettingsFocus {
    @Volatile var row: EngineChoice? = null
}

private const val BLOCKED_NOTE = "تا اتصال قطع نشود، این گزینه از اتصال بعدی اعمال می‌شود"

/** «لایهٔ زیر» of Psiphon: none, over WARP, or over DIRECT UAC. */
@Composable
internal fun PsiphonChainSection() {
    val context = LocalContext.current
    val store = remember(context) { ChainOptionsStore.get(context) }
    val options by store.options.collectAsStateWithLifecycle()
    var note by remember { mutableStateOf<String?>(null) }
    fun pick(next: PsiphonUnder) {
        store.update { it.copy(psiphon = next) }
        note = if (EngineChoice.reapplyIfSelected(context, EngineChoice.PSIPHON)) null else BLOCKED_NOTE
    }
    SGroup("لایهٔ زیر (Chain under)", footer = "با انتخاب ردیف Psiphon در فهرست موتورها، همین زنجیره اجرا می‌شود.") {
        SRadioRow("بدون لایهٔ زیر", "Psiphon مستقیم وصل می‌شود", options.psiphon == PsiphonUnder.NONE) { pick(PsiphonUnder.NONE) }
        RowDivider()
        SRadioRow("از روی WARP", "دو لایه: Psiphon از داخل WARP وصل می‌شود؛ با WireGuard یا MASQUE HTTP/2 بهتر است", options.psiphon == PsiphonUnder.WARP) { pick(PsiphonUnder.WARP) }
        RowDivider()
        SRadioRow("از روی DIRECT", "Psiphon از داخل DIRECT UAC (عبور مستقیم از DPI) وصل می‌شود", options.psiphon == PsiphonUnder.DIRECT) { pick(PsiphonUnder.DIRECT) }
    }
    note?.let { SNote(it, tone = LocalSx.current.warn) }
}

/** «لایهٔ زیر» of Tor: none or over DIRECT UAC. */
@Composable
internal fun TorChainSection() {
    val context = LocalContext.current
    val store = remember(context) { ChainOptionsStore.get(context) }
    val options by store.options.collectAsStateWithLifecycle()
    var note by remember { mutableStateOf<String?>(null) }
    fun pick(next: TorUnder) {
        store.update { it.copy(tor = next) }
        note = if (EngineChoice.reapplyIfSelected(context, EngineChoice.TOR)) null else BLOCKED_NOTE
    }
    SGroup("لایهٔ زیر (Chain under)", footer = "با انتخاب ردیف Tor در فهرست موتورها، همین زنجیره اجرا می‌شود.") {
        SRadioRow("بدون لایهٔ زیر", "پل‌های Tor مستقیم وصل می‌شوند", options.tor == TorUnder.NONE) { pick(TorUnder.NONE) }
        RowDivider()
        SRadioRow("از روی DIRECT", "اتصال پل‌های WebTunnel از داخل DIRECT UAC می‌رود", options.tor == TorUnder.DIRECT) { pick(TorUnder.DIRECT) }
    }
    note?.let { SNote(it, tone = LocalSx.current.warn) }
}

/** What WARP is chained with: nothing, a Psiphon exit, or the user's own VLESS worker underneath. */
@Composable
internal fun WarpChainSection() {
    val context = LocalContext.current
    val sx = LocalSx.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { ChainOptionsStore.get(context) }
    val options by store.options.collectAsStateWithLifecycle()
    var note by remember { mutableStateOf<String?>(null) }
    var cf by remember(context) { mutableStateOf(CfEngineSettings.load(context)) }
    var busyWarp by remember { mutableStateOf(false) }

    fun pick(next: WarpChain) {
        store.update { it.copy(warp = next) }
        note = if (EngineChoice.reapplyIfSelected(context, EngineChoice.WARP)) null else BLOCKED_NOTE
        cf = CfEngineSettings.load(context)
    }

    fun saveCf(next: CfEngineSettings): Boolean = runCatching {
        CfEngineSettings.save(context, next)
        cf = next
        true
    }.getOrElse { note = it.message ?: "ذخیره نشد"; false }

    SGroup("زنجیره (Chain)", footer = "با انتخاب ردیف WARP در فهرست موتورها، همین حالت اجرا می‌شود.") {
        SRadioRow("فقط WARP", "ترافیک مستقیم از WARP خارج می‌شود", options.warp == WarpChain.NONE) { pick(WarpChain.NONE) }
        RowDivider()
        SRadioRow("خروجی Psiphon", "WARP لایهٔ اول، Psiphon خروجی را انتخاب می‌کند (خروجی غیرایرانی)", options.warp == WarpChain.PSIPHON_EXIT) { pick(WarpChain.PSIPHON_EXIT) }
        RowDivider()
        SRadioRow("WARP از روی VLESS ورکر خودتان", "WireGuard وارپ از داخل لینک VLESS شما (ورکر کلودفلر یا سرور خودتان) روی Xray", options.warp == WarpChain.VLESS) { pick(WarpChain.VLESS) }
    }
    if (options.warp == WarpChain.VLESS) {
        SGroup(
            "VLESS زیر WARP",
            footer = "WireGuard با UDP کار می‌کند. ورکر کلودفلر فقط TCP (و DNS) را رد می‌کند، پس دست‌دادن WARP از داخل ورکر معمولاً انجام نمی‌شود. " +
                "اگر وصل نشد، یک لینک VLESS از سرور خودتان بدهید که UDP را رد کند. همین مشخصات در صفحهٔ Cloudflare هم استفاده می‌شود.",
        ) {
            SRow(Icons.Outlined.ContentPaste, "چسباندن لینک vless://", if (cf.workerHost.isBlank()) "هنوز لینکی ذخیره نشده" else cf.workerHost) {
                val cm = context.getSystemService(ClipboardManager::class.java)
                val clip = runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull().orEmpty().trim()
                if (clip.isEmpty()) {
                    note = "کلیپ‌بورد خالی است"
                } else {
                    runCatching { CfEngineSettings.parseVlessLink(clip) }
                        .onSuccess { p ->
                            val ports = if (p.port in CfEngineSettings.HTTPS_PORTS) listOf(p.port) else cf.ports
                            if (saveCf(cf.copy(workerHost = p.host, uuid = p.uuid, wsPath = p.path, ports = ports, sni = p.sni?.takeIf { it != p.host }.orEmpty()))) {
                                note = "لینک VLESS ذخیره شد"
                            }
                        }
                        .onFailure { note = it.message ?: "لینک VLESS نامعتبر است" }
                }
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SText(
                    if (cf.warpAccount != null) "حساب WARP آماده است" else "هنوز حساب WARP ثبت نشده است",
                    size = 13.5.sp,
                    color = if (cf.warpAccount != null) sx.good else sx.textDim,
                )
                SButton(
                    text = if (busyWarp) "در حال ثبت‌نام…" else if (cf.warpAccount != null) "ساخت حساب جدید WARP" else "ثبت‌نام رایگان WARP",
                    onClick = {
                        if (busyWarp) return@SButton
                        busyWarp = true
                        scope.launch {
                            runCatching { CfWarpRegistrar.register() }
                                .onSuccess { reg ->
                                    saveCf(CfEngineSettings.load(context).copy(warpAccount = reg.account, warpEndpoints = reg.endpoints))
                                    note = "حساب WARP ثبت شد"
                                }
                                .onFailure { note = it.message ?: "ثبت‌نام WARP ناموفق بود" }
                            busyWarp = false
                        }
                    },
                    primary = cf.warpAccount == null,
                    enabled = !busyWarp,
                    icon = Icons.Outlined.VpnKey,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        CfWarpOverVless.problem(cf)?.let { SNote(it, tone = sx.warn) }
    }
    note?.let { SNote(it, tone = sx.accent) }
}

/**
 * The chain card at the top of WARP UAC's settings page: WARP's chain options when the page was
 * opened from the WARP row (or WARP is the selected exit), else Psiphon's.
 */
@Composable
internal fun PowChainCard() {
    val context = LocalContext.current
    val pow by remember(context) { com.uacspoofer.mobile.engine.pow.PowEngineStore.get(context) }.settings.collectAsStateWithLifecycle()
    val row = remember { PowSettingsFocus.row }
        ?: if (pow.exitMode == com.uacspoofer.mobile.engine.pow.PowEngineSettings.EXIT_WARP) EngineChoice.WARP else EngineChoice.PSIPHON
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { PowSettingsFocus.row = null } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (row == EngineChoice.WARP) WarpChainSection() else PsiphonChainSection()
    }
}

/** The chain card at the top of Tor's settings page. */
@Composable
internal fun TorChainCard() {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) { TorChainSection() }
}
