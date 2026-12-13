package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.engine.addon.EngineAddon
import com.uacspoofer.mobile.engine.addon.EngineAddons
import com.uacspoofer.mobile.engine.addon.NativeBins
import com.uacspoofer.mobile.engine.download.EngineDownloadException
import com.uacspoofer.mobile.engine.download.EngineDownloadPrefs
import com.uacspoofer.mobile.engine.download.EngineDownloads
import com.uacspoofer.mobile.engine.download.EngineLibraryStore

/*
 * In-app engine downloads on screen: the engine list in Settings › Engine add-ons (size, version,
 * status, update, delete, the two switches), the progress card shown over every tab while an
 * engine downloads, and the mobile-data question. Persian is the source text; English comes from
 * assets/i18n/en-engines.json.
 */

private fun mbText(bytes: Long): String = String.format(java.util.Locale.US, "%.1f", bytes / 1_048_576.0)

/** One sentence per failure reason. */
internal fun engineReasonFa(reason: EngineDownloadException.Reason): String = when (reason) {
    EngineDownloadException.Reason.DISABLED -> "دانلود موتور در این نسخه خاموش است."
    EngineDownloadException.Reason.NO_MANIFEST -> "فهرست موتورها از هیچ آینه‌ای دریافت نشد."
    EngineDownloadException.Reason.BAD_SIGNATURE -> "امضای فهرست موتورها درست نبود؛ چیزی دانلود نشد."
    EngineDownloadException.Reason.STALE_MANIFEST -> "فهرستی قدیمی‌تر از قبلی رسید و رد شد."
    EngineDownloadException.Reason.NOT_IN_MANIFEST -> "این موتور برای این گوشی منتشر نشده است."
    EngineDownloadException.Reason.NOT_PUBLISHED -> "فایل موتور هنوز روی آینه‌ها منتشر نشده است."
    EngineDownloadException.Reason.ALL_MIRRORS_FAILED -> "دانلود از همهٔ آینه‌ها ناموفق بود."
    EngineDownloadException.Reason.SIZE_MISMATCH -> "اندازهٔ فایل با فهرست نمی‌خواند؛ استفاده نشد."
    EngineDownloadException.Reason.HASH_MISMATCH -> "هش فایل با فهرست نمی‌خواند؛ استفاده نشد."
    EngineDownloadException.Reason.TOO_LARGE -> "فایل موتور بیش از حد بزرگ است."
    EngineDownloadException.Reason.STORAGE -> "ذخیره روی گوشی انجام نشد."
    EngineDownloadException.Reason.NEEDS_CONSENT -> "برای دانلود با اینترنت همراه، اجازه لازم است."
    EngineDownloadException.Reason.CANCELLED -> "متوقف شد."
}

private fun statusFa(status: EngineLibraryStore.Status): String = when (status) {
    EngineLibraryStore.Status.NOT_DOWNLOADED -> "دانلود نشده"
    EngineLibraryStore.Status.READY -> "آماده"
    EngineLibraryStore.Status.UPDATE_AVAILABLE -> "به‌روزرسانی هست"
    EngineLibraryStore.Status.BROKEN -> "آسیب‌دیده؛ دوباره دانلود کنید"
}

/** The engines that can come as in-app downloads, in the add-on table's order. */
private fun inAppEngines(): List<EngineAddon> = EngineAddons.listed.filter { it.inApp }

/**
 * «موتورهای درون‌برنامه» group for the add-ons page: every engine with its size, version and
 * status, and Download / Update / Delete; then the Auto and mobile-data switches.
 */
@Composable
internal fun EngineLibrariesGroup() {
    val context = LocalContext.current
    val sx = LocalSx.current
    val ops by EngineDownloads.ops.collectAsStateWithLifecycle()
    val changes by EngineDownloads.changes.collectAsStateWithLifecycle()
    val manifestState by EngineDownloads.manifest.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (EngineDownloads.enabled) EngineDownloads.refreshManifest(context) }

    if (!EngineDownloads.enabled) {
        SNote(
            "دانلود موتور درون برنامه در این نسخه خاموش است.",
            tone = sx.warn,
            icon = Icons.Outlined.WarningAmber,
        )
        return
    }
    val manifest = remember(manifestState, changes) { EngineDownloads.known(context) }
    val engines = remember { inAppEngines() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        (manifestState as? EngineDownloads.ManifestState.Error)?.let { err ->
            if (manifest == null) SNote(engineReasonFa(err.reason), tone = sx.warn, icon = Icons.Outlined.WarningAmber)
        }
        SGroup(
            "موتورهای درون‌برنامه",
            footer = "موتور بدون نصب جداگانه داخل برنامه دانلود می‌شود، رمزگذاری‌شده نگه داشته می‌شود و قبل از هر اجرا با فهرست امضاشده بررسی می‌شود.",
        ) {
            engines.forEachIndexed { i, addon ->
                if (i > 0) RowDivider()
                val entry = manifest?.entry(addon.id, EngineDownloads.store(context).abi)
                val status = remember(changes, manifest) { EngineDownloads.status(context, addon) }
                val installed = remember(changes) { EngineDownloads.store(context).installedFor(addon.id) }
                val fromApp = remember(changes) {
                    status == EngineLibraryStore.Status.NOT_DOWNLOADED && NativeBins.find(context, addon.lib) != null
                }
                EngineLibraryRow(
                    title = addon.title,
                    version = entry?.version ?: installed?.version,
                    sizeBytes = entry?.size ?: installed?.size,
                    status = status,
                    otherSource = fromApp,
                    op = ops[addon.id],
                    available = entry != null,
                    onDownload = { EngineDownloads.request(context, listOf(addon), connectAfter = false, includeUpdates = true) },
                    onUpdate = { EngineDownloads.update(context, addon) },
                    onDelete = { EngineDownloads.delete(context, addon) },
                    onCancel = { EngineDownloads.cancel(addon.id) },
                )
            }
        }
        EngineDownloadSwitches()
    }
}

@Composable
internal fun EngineDownloadSwitches() {
    val context = LocalContext.current
    var auto by remember { mutableStateOf(EngineDownloadPrefs.autoDownload(context)) }
    var metered by remember { mutableStateOf(EngineDownloadPrefs.meteredAlways(context)) }
    SGroup {
        SToggleRow(
            Icons.Outlined.CloudDownload,
            "دانلود خودکار در حالت Auto",
            "اگر خاموش باشد، Auto موتورهایی را که روی گوشی نیستند رد می‌کند.",
            auto,
        ) {
            auto = it
            EngineDownloadPrefs.setAutoDownload(context, it)
        }
        RowDivider()
        SToggleRow(
            Icons.Outlined.SignalCellularAlt,
            "دانلود با اینترنت همراه بدون پرسش",
            "اگر خاموش باشد، پیش از دانلود روی اینترنت همراه می‌پرسیم.",
            metered,
        ) {
            metered = it
            EngineDownloadPrefs.setMeteredAlways(context, it)
            if (!it) EngineDownloadPrefs.meteredThisSession = false
        }
    }
}

/** One engine row: what it is, how big, which version, its state, and what can be done. */
@Composable
internal fun EngineLibraryRow(
    title: String,
    version: String?,
    sizeBytes: Long?,
    status: EngineLibraryStore.Status,
    otherSource: Boolean,
    op: EngineDownloads.Op?,
    available: Boolean,
    onDownload: () -> Unit,
    onUpdate: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val sx = LocalSx.current
    val stateText = when {
        otherSource -> "از نسخهٔ قدیمی (برنامهٔ جدا)"
        else -> statusFa(status)
    }
    val details = buildString {
        if (!version.isNullOrBlank()) append("نسخهٔ ").append(version).append(" · ")
        if (sizeBytes != null && sizeBytes > 0) append(mbText(sizeBytes)).append(" مگابایت · ")
        append(stateText)
    }
    val busy = op is EngineDownloads.Op.Waiting || op is EngineDownloads.Op.Downloading || op is EngineDownloads.Op.Installing
    Column(Modifier.fillMaxWidth()) {
        SRow(
            icon = when (status) {
                EngineLibraryStore.Status.READY -> Icons.Outlined.CheckCircle
                EngineLibraryStore.Status.UPDATE_AVAILABLE -> Icons.Outlined.Update
                EngineLibraryStore.Status.BROKEN -> Icons.Outlined.WarningAmber
                EngineLibraryStore.Status.NOT_DOWNLOADED -> if (otherSource) Icons.Outlined.CheckCircle else Icons.Outlined.Extension
            },
            title = title,
            subtitle = when (op) {
                is EngineDownloads.Op.Failed -> engineReasonFa(op.reason)
                else -> details
            },
            tint = when (status) {
                EngineLibraryStore.Status.READY -> sx.good
                EngineLibraryStore.Status.UPDATE_AVAILABLE -> sx.accent
                EngineLibraryStore.Status.BROKEN -> sx.bad
                EngineLibraryStore.Status.NOT_DOWNLOADED -> if (otherSource) sx.good else sx.accent
            },
            subtitleColor = if (op is EngineDownloads.Op.Failed) sx.bad else sx.textDim,
            titleLtr = true,
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    when {
                        busy -> SChip("توقف", onClick = onCancel)
                        // Two actions stack, so the engine name keeps its width.
                        status == EngineLibraryStore.Status.UPDATE_AVAILABLE -> Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalAlignment = Alignment.End,
                        ) {
                            SChip("به‌روزرسانی", icon = Icons.Outlined.Update, selected = true, onClick = onUpdate)
                            SChip("حذف", icon = Icons.Outlined.DeleteOutline, color = sx.bad, onClick = onDelete)
                        }
                        status == EngineLibraryStore.Status.READY ->
                            SChip("حذف", icon = Icons.Outlined.DeleteOutline, color = sx.bad, onClick = onDelete)
                        available -> SChip(
                            if (op is EngineDownloads.Op.Failed) "تلاش دوباره" else "دانلود",
                            icon = Icons.Outlined.Download,
                            selected = true,
                            onClick = onDownload,
                        )
                        status == EngineLibraryStore.Status.BROKEN ->
                            SChip("حذف", icon = Icons.Outlined.DeleteOutline, color = sx.bad, onClick = onDelete)
                        else -> Unit
                    }
                }
            },
        )
        if (busy) EngineProgressLine(op, sizeBytes ?: 0L, Modifier.padding(start = 64.dp, end = 14.dp, bottom = 12.dp))
    }
}

/** Progress bar with "x٪ · a از b مگابایت". */
@Composable
internal fun EngineProgressLine(op: EngineDownloads.Op?, sizeBytes: Long, modifier: Modifier = Modifier) {
    val sx = LocalSx.current
    Column(modifier.fillMaxWidth()) {
        val shape = RoundedCornerShape(3.dp)
        when (op) {
            is EngineDownloads.Op.Downloading -> {
                LinearProgressIndicator(
                    progress = { op.percent / 100f },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(shape),
                    color = sx.accent,
                    trackColor = sx.surfaceHigh,
                )
                Spacer(Modifier.height(5.dp))
                val total = if (op.total > 0) op.total else sizeBytes
                SText("در حال دانلود… ${op.percent}٪ · ${mbText(op.bytes)} از ${mbText(total)} مگابایت", size = 12.sp, color = sx.textDim)
            }
            else -> {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(5.dp).clip(shape), color = sx.accent, trackColor = sx.surfaceHigh)
                Spacer(Modifier.height(5.dp))
                SText(if (op is EngineDownloads.Op.Installing) "در حال بررسی و نصب…" else "در صف دانلود", size = 12.sp, color = sx.textDim)
            }
        }
    }
}

/**
 * Over every tab: the progress card while engines download (with stop), the mobile-data
 * question, and the connect that follows a download started by picking or connecting an engine.
 */
@Composable
internal fun EngineDownloadHost(onConnect: () -> Unit, showCard: Boolean = true, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val ops by EngineDownloads.ops.collectAsStateWithLifecycle()
    val consent by EngineDownloads.consent.collectAsStateWithLifecycle()
    val connect by rememberUpdatedState(onConnect)
    LaunchedEffect(Unit) { EngineDownloads.connectRequests.collect { connect() } }

    consent?.let { req ->
        val names = req.ids.mapNotNull { EngineAddons.byId(it)?.title }.joinToString("، ")
        EngineMeteredConsentDialog(
            sizeText = mbText(req.totalBytes),
            names = names,
            onOnce = { EngineDownloads.answerConsent(context, allow = true, always = false) },
            onAlways = { EngineDownloads.answerConsent(context, allow = true, always = true) },
            onCancel = { EngineDownloads.answerConsent(context, allow = false, always = false) },
        )
    }

    if (!showCard) return
    val active = ops.entries.firstOrNull { it.value !is EngineDownloads.Op.Failed }
    val failed = ops.entries.firstOrNull { it.value is EngineDownloads.Op.Failed }
    val shown = active ?: failed ?: return
    val addon = EngineAddons.byId(shown.key) ?: return
    val op = shown.value
    EngineDownloadCard(
        title = addon.title,
        op = op,
        sizeBytes = remember(shown.key) { EngineDownloads.entryFor(context, addon)?.size ?: 0L },
        queued = ops.count { it.value !is EngineDownloads.Op.Failed } - 1,
        onStop = { EngineDownloads.cancel(addon.id) },
        onRetry = { EngineDownloads.request(context, listOf(addon), connectAfter = false, includeUpdates = true) },
        onClose = { EngineDownloads.cancel(addon.id) },
        modifier = modifier,
    )
}

/** The floating card: engine name, bar, numbers, and stop (or retry / close after a failure). */
@Composable
internal fun EngineDownloadCard(
    title: String,
    op: EngineDownloads.Op,
    sizeBytes: Long,
    queued: Int,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sx = LocalSx.current
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(sx.radius.coerceIn(14.dp, 20.dp)))
            .background(sx.surface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (op is EngineDownloads.Op.Failed) Icons.Outlined.WarningAmber else Icons.Outlined.CloudDownload,
                null,
                tint = if (op is EngineDownloads.Op.Failed) sx.bad else sx.accent,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                SText(
                    if (op is EngineDownloads.Op.Failed) "دانلود موتور ناموفق بود" else "دانلود موتور",
                    size = 14.sp,
                    weight = FontWeight.Bold,
                )
                SText(
                    if (queued > 0) "$title · $queued موتور دیگر در صف" else title,
                    size = 12.5.sp,
                    color = sx.textDim,
                )
            }
            if (op is EngineDownloads.Op.Failed) {
                SChip("تلاش دوباره", icon = Icons.Outlined.Download, selected = true, onClick = onRetry)
                Spacer(Modifier.width(6.dp))
                SChip("بستن", onClick = onClose)
            } else {
                SChip("توقف", onClick = onStop)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (op is EngineDownloads.Op.Failed) {
            SText(engineReasonFa(op.reason), size = 12.5.sp, color = sx.bad, maxLines = 3)
        } else {
            EngineProgressLine(op, sizeBytes)
        }
    }
}

/** Asked before downloading on mobile data: this time only, always, or not now. */
@Composable
internal fun EngineMeteredConsentDialog(
    sizeText: String,
    names: String,
    onOnce: () -> Unit,
    onAlways: () -> Unit,
    onCancel: () -> Unit,
) {
    val sx = LocalSx.current
    SDialog(visible = true, title = "دانلود با اینترنت همراه؟", onDismissRequest = onCancel, icon = Icons.Outlined.SignalCellularAlt) {
        SParagraph("حدود $sizeText مگابایت دانلود می‌شود ($names). الان روی اینترنت همراه هستید.", color = sx.textDim)
        Spacer(Modifier.height(18.dp))
        SButton("دانلود (این بار)", onOnce, Modifier.fillMaxWidth(), icon = Icons.Outlined.Download)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SButton("همیشه دانلود کن", onAlways, Modifier.weight(1f), primary = false)
            SButton("انصراف", onCancel, Modifier.weight(1f), primary = false)
        }
    }
}

/**
 * What picking an engine does when its engine is not on the phone: start the in-app download
 * (which connects when done) when every missing part can be downloaded; true when it did.
 */
internal fun startEngineDownloadForPick(context: android.content.Context, missing: List<EngineAddon>): Boolean {
    if (missing.isEmpty() || !EngineDownloads.enabled) return false
    if (missing.any { !EngineDownloads.downloadable(context, it) }) return false
    EngineDownloads.request(context, missing, connectAfter = true)
    return true
}
