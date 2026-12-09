package com.uacspoofer.mobile.ui.shell

import android.content.ClipboardManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.NetworkPing
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.outline.OutlineCore
import com.uacspoofer.mobile.engine.outline.OutlineKey
import com.uacspoofer.mobile.engine.outline.OutlinePhase
import com.uacspoofer.mobile.engine.outline.OutlinePrefixPreset
import com.uacspoofer.mobile.engine.outline.OutlinePrefixStore
import com.uacspoofer.mobile.engine.outline.OutlineProbe
import com.uacspoofer.mobile.engine.outline.OutlineStatusStore
import com.uacspoofer.mobile.engine.outline.OutlineStore
import com.uacspoofer.mobile.engine.pow.PowNetworkScoreboard
import com.uacspoofer.mobile.simorgh.SelectionActions
import com.uacspoofer.mobile.simorgh.Target
import com.uacspoofer.mobile.simorgh.countryName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Outline engine: the built-in pool (used by «automatic» after the user's keys, so the engine
 * works with nothing imported), the user's own Outline access keys (an `ss://` key, an
 * `ssconf://` dynamic key, a QR image, a `.txt`/`.json` file or pasted text), real parallel
 * ping testing, per-network auto-prefix discovery, and «automatic» or one picked key.
 */
@Composable
internal fun OutlinePage(onBack: () -> Unit, onConnect: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { OutlineStore.get(context) }
    val prefixStore = remember(context) { OutlinePrefixStore.get(context) }
    val library by store.library.collectAsStateWithLifecycle()
    val status by OutlineStatusStore.status.collectAsStateWithLifecycle()
    val connection by ConnectionStateStore.state.collectAsStateWithLifecycle()
    val available = remember(context) { OutlineCore.available(context) }
    val networkKey = remember(context) { runCatching { PowNetworkScoreboard.networkKey(context) }.getOrNull() }
    var rememberedPrefix by remember(networkKey) { mutableStateOf(prefixStore.winnerPreset(networkKey)) }
    var pasted by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<OutlineKey?>(null) }
    var probing by remember { mutableStateOf(false) }
    var probeJob by remember { mutableStateOf<Job?>(null) }
    val connected = connection == ConnectionState.CONNECTED || connection == ConnectionState.CONNECTING

    DisposableEffect(Unit) {
        onDispose { probeJob?.cancel() }
    }

    fun importText(text: String, name: String? = null) {
        val clean = text.trim()
        if (clean.isEmpty()) { message = "متنی برای وارد کردن پیدا نشد"; return }
        scope.launch {
            message = "در حال خواندن کلید…"
            // Dynamic keys are fetched over the network here, so off the main thread.
            message = runCatching {
                val n = withContext(Dispatchers.IO) { store.importText(clean, name).size }
                "$n کلید Outline اضافه شد"
            }.getOrElse { it.message ?: "کلید خوانده نشد" }
        }
    }

    fun runRealPing() {
        if (probing) {
            probeJob?.cancel()
            probeJob = null
            probing = false
            message = "تست پینگ واقعی متوقف شد"
            return
        }
        if (!available) {
            message = "هستهٔ Outline در این نسخه موجود نیست"
            return
        }
        if (connected) {
            message = "برای پینگ واقعی دقیق، اول اتصال فعلی را قطع کنید"
            return
        }
        val targets = if (library.keys.isNotEmpty()) {
            library.keys.take(40)
        } else {
            library.pool.take(12)
        }
        if (targets.isEmpty()) {
            message = "کلیدی برای تست وجود ندارد"
            return
        }
        probing = true
        val scopeLabel = if (library.keys.isNotEmpty()) "کلیدهای شما" else "سرورهای داخلی"
        message = "در حال تست واقعی ${targets.size} مورد از $scopeLabel…"
        val job = scope.launch {
            try {
                val outcomes = OutlineProbe.measureKeys(
                    context = context,
                    keys = targets,
                    concurrency = OutlineProbe.UI_PING_CONCURRENCY,
                ) { done, total, _ ->
                    scope.launch {
                        message = "در حال تست واقعی: $done از $total…"
                    }
                }
                rememberedPrefix = prefixStore.winnerPreset(networkKey)
                val okList = outcomes.filter { it.ok }
                val best = okList.minByOrNull { it.latencyMs ?: Long.MAX_VALUE }
                message = if (best != null) {
                    val country = countryName(best.exitCountry).ifEmpty { best.exitCountry }
                    val place = if (country.isNotEmpty()) " · $country" else ""
                    "${okList.size} از ${outcomes.size} پاسخ داد · سریع‌ترین: ${best.key.name}$place (${best.latencyMs} ms)"
                } else {
                    "هیچ‌کدام از ${outcomes.size} سرور تست‌شده پاسخ ندادند"
                }
            } catch (_: CancellationException) {
                // Handled by stop button or dispose.
            } catch (error: Throwable) {
                message = "تست پینگ ناموفق بود: ${error.message.orEmpty().take(120)}"
            } finally {
                probing = false
                probeJob = null
            }
        }
        probeJob = job
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        uris.take(50).forEach { uri ->
            scope.launch {
                val (name, bytes) = withContext(Dispatchers.IO) {
                    val n = runCatching {
                        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    }.getOrNull()
                    val b = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().take(MAX_PICK_BYTES).toByteArray() } }.getOrNull()
                    n to b
                }
                if (bytes == null) message = "فایل خوانده نشد" else importText(bytes.decodeToString(), name?.substringBeforeLast('.'))
            }
        }
    }
    val qrPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.Default) { decodeQr(context, uri) }
            if (text == null) message = "کد QR در تصویر پیدا نشد" else importText(text)
        }
    }

    SubPage(title = "Outline", onBack = onBack, subtitle = "سرورهای داخلی یا کلید Outline خودتان") {
        if (!available) item(key = "missing") {
            SNote("هستهٔ Outline در این نسخه از برنامه نیست (فقط در نسخه‌های arm64-v8a و armeabi-v7a ساخته‌شده در GitHub هست).", tone = LocalSx.current.warn)
        }
        if (library.storageError) item(key = "storage") {
            SNote("فضای امن کلیدهای Outline خوانده نشد. با «پاک کردن همه» از نو شروع کنید.", tone = LocalSx.current.bad)
        }
        item(key = "import") {
            SGroup("افزودن کلید", footer = "کلیدهایی که خودتان دارید: کلید ss:// یا کلید پویای ssconf:// (از Outline Manager یا سرور خودتان)، تصویر QR، یا فایل .txt / .json. اگر کلید prefix نداشته باشد، پیشوندهای رایج ضد فیلتر خودکار آزمایش و برای همین شبکه ذخیره می‌شوند.") {
                SRow(Icons.Outlined.ContentPaste, "از کلیپ‌بورد", "کلید ss:// یا ssconf://") {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    importText(runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull().orEmpty())
                }
                RowDivider()
                SRow(Icons.Outlined.Description, "از فایل", ".txt یا .json") {
                    runCatching { picker.launch(arrayOf("*/*")) }
                }
                RowDivider()
                SRow(Icons.Outlined.QrCode, "از تصویر QR", "عکس QR کلید") {
                    runCatching { qrPicker.launch("image/*") }
                }
                Column(Modifier.padding(14.dp)) {
                    SField(pasted, { pasted = it }, "یا کلید را این‌جا بچسبانید", singleLine = false, ltr = true, minHeight = 96.dp)
                    Spacer(Modifier.height(10.dp))
                    SButton("افزودن", onClick = { importText(pasted); pasted = "" }, modifier = Modifier.fillMaxWidth(), enabled = pasted.isNotBlank())
                }
            }
        }
        rememberedPrefix?.takeIf { it != OutlinePrefixPreset.NONE }?.let { preset ->
            item(key = "prefix-mem") {
                SGroup("پیشوند (Prefix) این شبکه") {
                    SRow(
                        Icons.Outlined.Refresh,
                        "پیشوند برنده: ${preset.label}",
                        "برای پاک کردن و آزمایش دوباره روی این شبکه لمس کنید",
                    ) {
                        prefixStore.forget(networkKey)
                        rememberedPrefix = null
                        message = "حافظهٔ prefix این شبکه پاک شد"
                    }
                }
            }
        }
        item(key = "head") {
            SectionTitle("کلیدها (${library.keys.size})") {
                if (!library.isEmpty) {
                    SChip(
                        if (probing) "توقف پینگ" else "پینگ واقعی",
                        icon = if (probing) Icons.Outlined.Sync else Icons.Outlined.NetworkPing,
                        selected = probing,
                    ) { runRealPing() }
                }
            }
        }
        if (library.isEmpty) item(key = "empty") {
            SNote("هنوز کلیدی نیست. کلید Outline خودتان را از بالا اضافه کنید.")
        } else item(key = "auto") {
            Row(
                Modifier.fillMaxWidth().sxCard(LocalSx.current, highlight = library.selectedId == null)
                    .sxClick { SelectionActions.apply(context, Target(EngineMode.OUTLINE, ""), onConnect) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.AutoAwesome, null, tint = LocalSx.current.accent)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SText("خودکار (تست موازی)", size = 15.sp)
                    SText(
                        if (library.pool.isEmpty()) "بهترین کلید اول؛ سرور مرده زود کنار می‌رود"
                        else "کلیدهای شما، بعد ${library.pool.size} سرور داخلی؛ تست موازی و حذف خروجی ایران",
                        size = 12.sp, color = LocalSx.current.textDim, maxLines = 1,
                    )
                }
            }
        }
        items(library.keys, key = { it.id }) { k ->
            val result = library.results[k.id]
            val selected = library.selectedId == k.id
            val exit = result?.exitCountry.orEmpty()
            val detail = buildString {
                append(k.method)
                if (k.dynamic) append(" · پویا")
                if (k.prefix != null) append(" · prefix")
                else if (!result?.appliedPrefix.isNullOrBlank()) append(" · prefix: ").append(result?.appliedPrefix)
                if (exit.isNotEmpty()) append(" · خروجی ").append(countryName(exit).ifEmpty { exit })
                if (result?.badExit == true) append(" · خروجی ایران")
                else if (result != null && !result.ok && result.error.isNotBlank()) append(" · ").append(result.error.take(60))
            }
            Row(
                Modifier.fillMaxWidth().sxCard(LocalSx.current, highlight = selected)
                    .sxClick { SelectionActions.apply(context, Target(EngineMode.OUTLINE, k.countryCode.orEmpty(), k.id), onConnect) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlagBox(exit.ifEmpty { k.countryCode }, 26.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SText(k.name, size = 15.sp, maxLines = 1)
                    SText(detail, size = 12.sp, color = if (result?.badExit == true) LocalSx.current.bad else LocalSx.current.textDim, maxLines = 1)
                }
                PingPill(result?.takeIf { it.ok }?.latencyMs, measuring = probing && result == null, failed = result != null && !result.ok)
                Icon(
                    Icons.Outlined.Delete, "حذف", tint = LocalSx.current.textFaint,
                    modifier = Modifier.padding(start = 6.dp).sxClick { confirmDelete = k }.padding(6.dp),
                )
            }
        }
        if (status.phase != OutlinePhase.IDLE && status.detail.isNotBlank()) item(key = "status") {
            SNote(status.detail, tone = if (status.phase == OutlinePhase.FAILED) LocalSx.current.bad else LocalSx.current.accent)
        }
        message?.let { m -> item(key = "msg") { SNote(m) } }
        if (library.storageError) item(key = "wipe") {
            SGroup {
                SRow(Icons.Outlined.Delete, "پاک کردن همه", "همهٔ کلیدهای Outline از این گوشی حذف می‌شوند", tint = LocalSx.current.bad) {
                    store.wipe(); message = "پاک شد"
                }
            }
        }
    }

    confirmDelete?.let { k ->
        SConfirmDialog(
            "حذف «${k.name}»؟", "این کلید از گوشی حذف می‌شود.", "حذف",
            onConfirm = {
                confirmDelete = null
                runCatching { store.delete(setOf(k.id)) }
                message = "کلید حذف شد"
            },
            onDismiss = { confirmDelete = null },
            destructive = true,
        )
    }
}

private const val MAX_PICK_BYTES = 1024 * 1024

