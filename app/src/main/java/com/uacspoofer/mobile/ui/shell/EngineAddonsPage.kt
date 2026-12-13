package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Link
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.addon.AddonInstaller
import com.uacspoofer.mobile.engine.addon.AddonPrefs
import com.uacspoofer.mobile.engine.addon.EngineAddon
import com.uacspoofer.mobile.engine.addon.EngineAddons
import com.uacspoofer.mobile.engine.addon.NativeBins
import com.uacspoofer.mobile.engine.download.EngineDownloads
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Lets any page ask the shell to open the add-on manager (pages only get onBack). */
internal object AddonNav {
    private val _requests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val requests: SharedFlow<Unit> = _requests.asSharedFlow()
    fun openManager() { _requests.tryEmit(Unit) }
}


/**
 * «موتورهای داخل برنامه»: the separate engines, downloaded INTO the app (stored encrypted in its
 * own storage, decrypted only when one starts). Nothing is installed as a separate app. Add-on
 * APKs an older version installed are only listed so the user can remove them; they keep working
 * until removed.
 */
@Composable
internal fun EngineAddonsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    var tick by remember { mutableIntStateOf(0) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        // Back from Android's app-info screen (an old add-on removed): read the list again.
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    val abi = remember(context) { EngineAddons.abi(context) }
    val oldAddons = remember(tick) { EngineAddons.all.filter { NativeBins.isInstalled(context, it) } }
    var baseUrl by remember { mutableStateOf(AddonPrefs.baseUrl(context)) }
    var urlSaved by remember { mutableStateOf(false) }
    var worker by remember { mutableStateOf(AddonPrefs.workerProxy(context)) }
    var workerSaved by remember { mutableStateOf(false) }

    SubPage(ENGINES_PAGE_TITLE, onBack, subtitle = "موتورها داخل خود برنامه دانلود و رمزگذاری‌شده نگه داشته می‌شوند؛ هیچ برنامهٔ جداگانه‌ای نصب نمی‌شود") {
        item(key = "note") {
            SNote("هر موتور فقط وقتی لازم است دانلود می‌شود، روی گوشی رمزگذاری‌شده می‌ماند و پیش از هر اجرا با فهرست امضاشده بررسی می‌شود. نوع پردازنده: $abi")
        }
        item(key = "engines") { EngineLibrariesGroup() }
        if (oldAddons.isNotEmpty()) {
            item(key = "old") {
                SGroup("افزونه‌های قدیمی", footer = "نسخهٔ قبلی این‌ها را به‌صورت برنامهٔ جدا نصب کرده بود. تا وقتی حذفشان نکنید کار می‌کنند؛ بعد از دانلود همان موتور در بالا، می‌توانید حذفشان کنید.") {
                    oldAddons.forEachIndexed { i, addon ->
                        if (i > 0) RowDivider()
                        SRow(
                            icon = Icons.Outlined.Extension,
                            title = addon.title,
                            subtitle = if (NativeBins.isUntrusted(context, addon)) "امضای آن با برنامه یکی نیست و اجرا نمی‌شود؛ حذفش کنید." else "برنامهٔ جدا · نسخهٔ قدیمی",
                            tint = if (NativeBins.isUntrusted(context, addon)) sx.bad else sx.textDim,
                            titleLtr = true,
                            trailing = { SChip("حذف", onClick = { AddonInstaller.openAppInfo(context, addon) }) },
                            onClick = { AddonInstaller.openAppInfo(context, addon) },
                        )
                    }
                }
            }
        }
        item(key = "url") {
            SGroup("آینهٔ خودتان", footer = "پوشه‌ای که engines.json، امضای آن و فایل‌های موتور در آن هستند. بعد از آینه‌های داخلی امتحان می‌شود. فقط https.") {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SField(baseUrl, { baseUrl = it; urlSaved = false }, placeholder = AddonPrefs.DEFAULT_BASE_URL, ltr = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SButton(
                            if (urlSaved) "ذخیره شد" else "ذخیره",
                            {
                                AddonPrefs.setBaseUrl(context, baseUrl)
                                baseUrl = AddonPrefs.baseUrl(context)
                                urlSaved = true
                                EngineDownloads.refreshManifest(context)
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
                                EngineDownloads.refreshManifest(context)
                            },
                            Modifier.weight(1f),
                            primary = false,
                        )
                    }
                }
            }
        }
        item(key = "worker") {
            SGroup("پراکسی ورکر کلودفلر", footer = "اگر آینه‌ها باز نشدند، دانلود از راه ورکر خودتان انجام می‌شود. نشانی ورکر، یا الگویی با {url}. فقط https.") {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SField(worker, { worker = it; workerSaved = false }, placeholder = "https://addons.example.workers.dev/", ltr = true)
                    SButton(
                        if (workerSaved) "ذخیره شد" else "ذخیره",
                        {
                            AddonPrefs.setWorkerProxy(context, worker)
                            worker = AddonPrefs.workerProxy(context)
                            workerSaved = true
                            EngineDownloads.refreshManifest(context)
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

/** Title of the in-app engines page (and the Settings row that opens it). */
internal const val ENGINES_PAGE_TITLE = "موتورهای داخل برنامه"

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
    val libChanges by com.uacspoofer.mobile.engine.download.EngineDownloads.changes.collectAsStateWithLifecycle()
    val engineOps by com.uacspoofer.mobile.engine.download.EngineDownloads.ops.collectAsStateWithLifecycle()
    val missing = remember(mode, tick, changes, libChanges) { EngineAddons.forMode(mode).filter { !NativeBins.isAvailable(context, it) } }
    if (missing.isEmpty()) return
    val downloadable = remember(missing) { missing.all { com.uacspoofer.mobile.engine.download.EngineDownloads.downloadable(context, it) } }
    val sizeBytes = remember(missing) {
        missing.sumOf { com.uacspoofer.mobile.engine.download.EngineDownloads.entryFor(context, it)?.size ?: 0L }
    }
    Column(modifier.fillMaxWidth()) {
        SNote(NativeBins.missingMessage(missing.first()), tone = sx.warn, icon = Icons.Outlined.Extension)
        Spacer(Modifier.height(8.dp))
        val op = engineOps[missing.first().id]
        when {
            downloadable && op != null && op !is com.uacspoofer.mobile.engine.download.EngineDownloads.Op.Failed ->
                EngineProgressLine(op, sizeBytes)
            downloadable -> SButton(
                if (sizeBytes > 0) "دانلود موتور (${String.format(java.util.Locale.US, "%.1f", sizeBytes / 1_048_576.0)} مگابایت)" else "دانلود موتور",
                { com.uacspoofer.mobile.engine.download.EngineDownloads.request(context, missing, connectAfter = false) },
                icon = Icons.Outlined.Download,
            )
            // Not downloadable (downloads off in this build, or not published for this engine):
            // nothing to install; the note above says why.
            else -> SButton(ENGINES_PAGE_TITLE, { AddonNav.openManager() }, primary = false, icon = Icons.Outlined.Extension)
        }
    }
}

/** The add-ons [mode] needs that are not installed yet (empty when it can run). */
internal fun missingAddons(context: android.content.Context, mode: EngineMode?): List<EngineAddon> =
    EngineAddons.forMode(mode).filter { !NativeBins.isAvailable(context, it) }
