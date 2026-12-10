package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.addon.AddonInstaller
import com.uacspoofer.mobile.engine.addon.AddonOp
import com.uacspoofer.mobile.engine.addon.AddonPrefs
import com.uacspoofer.mobile.engine.addon.EngineAddon
import com.uacspoofer.mobile.engine.addon.EngineAddons
import com.uacspoofer.mobile.engine.addon.NativeBins
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/** Lets any page ask the shell to open the add-on manager (pages only get onBack). */
internal object AddonNav {
    private val _requests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val requests: SharedFlow<Unit> = _requests.asSharedFlow()
    fun openManager() { _requests.tryEmit(Unit) }
}

/** What one add-on row shows. */
private enum class AddonStatus { BUNDLED, INSTALLED, UNTRUSTED, MISSING }

private fun statusOf(context: android.content.Context, addon: EngineAddon): AddonStatus = when {
    NativeBins.isBundledInApp(context, addon.lib) -> AddonStatus.BUNDLED
    NativeBins.fromAddon(context, addon) != null -> AddonStatus.INSTALLED
    NativeBins.isUntrusted(context, addon) -> AddonStatus.UNTRUSTED
    else -> AddonStatus.MISSING
}

private fun mb(bytes: Long): String = String.format(java.util.Locale.US, "%.1f", bytes / 1_048_576.0)

/** «افزونه موتورها»: each heavy engine as a separately installed add-on. */
@Composable
internal fun EngineAddonsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val scope = rememberCoroutineScope()
    val ops by AddonInstaller.ops.collectAsStateWithLifecycle()
    val changes by AddonInstaller.changes.collectAsStateWithLifecycle()
    var tick by remember { mutableIntStateOf(0) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    // While Android's installer is open, re-read what is installed every second.
    val installing = ops.values.any { it == AddonOp.Installing }
    LaunchedEffect(installing) {
        while (installing) { delay(1_000L); tick++ }
    }
    val abi = remember(context) { EngineAddons.abi(context) }
    val addons = EngineAddons.listed
    val statuses = remember(tick, changes) { addons.associate { it.id to statusOf(context, it) } }
    var baseUrl by remember { mutableStateOf(AddonPrefs.baseUrl(context)) }
    var urlSaved by remember { mutableStateOf(false) }
    var worker by remember { mutableStateOf(AddonPrefs.workerProxy(context)) }
    var workerSaved by remember { mutableStateOf(false) }

    SubPage("افزونه موتورها", onBack, subtitle = "موتورهای سنگین جدا نصب می‌شوند تا برنامه سبک بماند") {
        item(key = "note") {
            SNote("هر افزونه یک بستهٔ کوچک بدون کد است که فقط فایل موتور را دارد و با همان امضای برنامه ساخته شده است. بعد از نصب، موتورش بدون نیاز به کار دیگری کار می‌کند. نوع پردازنده: $abi")
        }
        if (ops.values.any { it == AddonOp.NeedsPermission } && !AddonInstaller.canInstall(context)) {
            item(key = "perm") {
                Column(Modifier.fillMaxWidth()) {
                    SNote("برای نصب افزونه، اجازهٔ «نصب برنامه‌های ناشناس» را برای بلک دی روشن کنید و دوباره «دانلود و نصب» را بزنید.", tone = sx.warn, icon = Icons.Outlined.WarningAmber)
                    Spacer(Modifier.height(8.dp))
                    SButton("باز کردن تنظیمات اجازه", { AddonInstaller.openInstallPermission(context) }, primary = false)
                }
            }
        }
        item(key = "list") {
            SGroup("افزونه‌ها") {
                addons.forEachIndexed { i, addon ->
                    if (i > 0) RowDivider()
                    AddonRow(
                        addon = addon,
                        status = statuses[addon.id] ?: AddonStatus.MISSING,
                        op = ops[addon.id],
                        onInstall = { AddonInstaller.enqueue(context, addon) },
                        onManage = { AddonInstaller.openAppInfo(context, addon) },
                    )
                }
            }
        }
        item(key = "url") {
            SGroup("آینهٔ خودتان", footer = "پوشه‌ای که addons.json و فایل‌های blackdey-addon-<id>-<abi>.apk در آن هستند. بعد از آینه‌های داخلی امتحان می‌شود. فقط https.") {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SField(baseUrl, { baseUrl = it; urlSaved = false }, placeholder = AddonPrefs.DEFAULT_BASE_URL, ltr = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SButton(
                            if (urlSaved) "ذخیره شد" else "ذخیره",
                            {
                                AddonPrefs.setBaseUrl(context, baseUrl)
                                baseUrl = AddonPrefs.baseUrl(context)
                                urlSaved = true
                            },
                            Modifier.weight(1f),
                            enabled = AddonPrefs.isAllowedUrl(baseUrl.trim()),
                            icon = Icons.Outlined.Link,
                        )
                        SButton(
                            "پیش‌فرض",
                            {
                                AddonPrefs.setBaseUrl(context, "")
                                baseUrl = AddonPrefs.baseUrl(context)
                                urlSaved = true
                            },
                            Modifier.weight(1f),
                            primary = false,
                        )
                    }
                }
            }
        }
        item(key = "worker") {
            SGroup("پراکسی ورکر کلودفلر", footer = "اگر گیت‌هاب و jsDelivr باز نشدند، دانلود از راه ورکر خودتان انجام می‌شود. نشانی ورکر، یا الگویی با {url}. فقط https.") {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SField(worker, { worker = it; workerSaved = false }, placeholder = "https://addons.example.workers.dev/", ltr = true)
                    SButton(
                        if (workerSaved) "ذخیره شد" else "ذخیره",
                        {
                            AddonPrefs.setWorkerProxy(context, worker)
                            worker = AddonPrefs.workerProxy(context)
                            workerSaved = true
                        },
                        Modifier.fillMaxWidth(),
                        enabled = worker.isBlank() || AddonPrefs.isAllowedUrl(worker.trim().replace("{url}", "x")),
                        icon = Icons.Outlined.Link,
                    )
                }
            }
        }
    }
}

@Composable
private fun AddonRow(
    addon: EngineAddon,
    status: AddonStatus,
    op: AddonOp?,
    onInstall: () -> Unit,
    onManage: () -> Unit,
) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val installedBytes = remember(status) {
        if (status == AddonStatus.INSTALLED) NativeBins.fromAddon(context, addon)?.length() ?: 0L else 0L
    }
    val subtitle = when {
        op is AddonOp.Downloading -> if (op.percent != null) "در حال دانلود… ${op.percent}٪" else "در حال دانلود… ${mb(op.bytes)} مگابایت"
        op == AddonOp.Installing -> "در حال نصب… در پنجرهٔ اندروید «نصب» را بزنید"
        op is AddonOp.Failed -> op.message
        status == AddonStatus.BUNDLED -> "داخل خود برنامه است"
        status == AddonStatus.INSTALLED -> "نصب شده · ${mb(installedBytes)} مگابایت"
        status == AddonStatus.UNTRUSTED -> "امضای این افزونه با برنامه یکی نیست؛ اجرا نمی‌شود. حذفش کنید و دوباره نصب کنید."
        else -> "نصب نشده · حدود ${addon.approxMb} مگابایت"
    }
    val busy = op is AddonOp.Downloading || op == AddonOp.Installing
    SRow(
        icon = when (status) {
            AddonStatus.BUNDLED, AddonStatus.INSTALLED -> Icons.Outlined.CheckCircle
            AddonStatus.UNTRUSTED -> Icons.Outlined.WarningAmber
            AddonStatus.MISSING -> Icons.Outlined.Extension
        },
        title = addon.title,
        subtitle = addon.summaryFa + "\n" + subtitle,
        tint = when (status) {
            AddonStatus.BUNDLED, AddonStatus.INSTALLED -> sx.good
            AddonStatus.UNTRUSTED -> sx.bad
            AddonStatus.MISSING -> sx.accent
        },
        subtitleColor = if (op is AddonOp.Failed) sx.bad else sx.textDim,
        titleLtr = true,
        trailing = {
            when {
                status == AddonStatus.BUNDLED -> Unit
                busy -> STag(if (op == AddonOp.Installing) "نصب" else "دانلود")
                status == AddonStatus.INSTALLED || status == AddonStatus.UNTRUSTED ->
                    SChip("مدیریت", onClick = onManage)
                else -> SChip(if (op is AddonOp.Failed) "تلاش دوباره" else "دانلود و نصب", icon = Icons.Outlined.Download, selected = true, onClick = onInstall)
            }
        },
        onClick = when {
            busy || status == AddonStatus.BUNDLED -> null
            status == AddonStatus.MISSING -> onInstall
            else -> onManage
        },
    )
}

/**
 * Shown on an engine's page (and after picking it) when its add-on is not installed:
 * one line and a button that opens the add-on manager. Draws nothing when all is present.
 */
@Composable
internal fun AddonMissingNote(mode: EngineMode, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val changes by AddonInstaller.changes.collectAsStateWithLifecycle()
    var tick by remember { mutableIntStateOf(0) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    val missing = remember(mode, tick, changes) { EngineAddons.forMode(mode).filter { !NativeBins.isAvailable(context, it) } }
    if (missing.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        SNote(NativeBins.missingMessage(missing.first()), tone = sx.warn, icon = Icons.Outlined.Extension)
        Spacer(Modifier.height(8.dp))
        SButton("نصب افزونه", { AddonNav.openManager() }, icon = Icons.Outlined.Download)
    }
}

/** The add-ons [mode] needs that are not installed yet (empty when it can run). */
internal fun missingAddons(context: android.content.Context, mode: EngineMode?): List<EngineAddon> =
    EngineAddons.forMode(mode).filter { !NativeBins.isAvailable(context, it) }
