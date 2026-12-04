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
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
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
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.amnezia.AmneziaConfig
import com.uacspoofer.mobile.engine.amnezia.AmneziaCore
import com.uacspoofer.mobile.engine.amnezia.AmneziaPhase
import com.uacspoofer.mobile.engine.amnezia.AmneziaStatusStore
import com.uacspoofer.mobile.engine.amnezia.AmneziaStore
import com.uacspoofer.mobile.simorgh.SelectionActions
import com.uacspoofer.mobile.simorgh.Target
import com.uacspoofer.mobile.simorgh.countryName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Amnezia engine: the built-in pool (used by «automatic» after the user's configs, so the engine
 * works with nothing imported), the user's own AmneziaWG configs (a `.conf` or zip of them, a QR
 * image, a `wireguard://` link or an Amnezia `vpn://` key), «automatic» or one picked config, and
 * the junk-packet switch for plain WireGuard configs.
 */
@Composable
internal fun AmneziaPage(onBack: () -> Unit, onConnect: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { AmneziaStore.get(context) }
    val library by store.library.collectAsStateWithLifecycle()
    val status by AmneziaStatusStore.status.collectAsStateWithLifecycle()
    val available = remember(context) { AmneziaCore.available(context) }
    var pasted by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<AmneziaConfig?>(null) }

    fun importText(text: String, name: String? = null) {
        val clean = text.trim()
        if (clean.isEmpty()) { message = "متنی برای وارد کردن پیدا نشد"; return }
        scope.launch {
            message = runCatching {
                val n = withContext(Dispatchers.IO) { store.importText(clean, name).size }
                "$n کانفیگ Amnezia اضافه شد"
            }.getOrElse { it.message ?: "کانفیگ خوانده نشد" }
        }
    }

    fun importZip(bytes: ByteArray) {
        scope.launch {
            message = runCatching {
                val n = withContext(Dispatchers.IO) { store.importZip(bytes).size }
                "$n کانفیگ از فایل zip اضافه شد"
            }.getOrElse { it.message ?: "فایل zip خوانده نشد" }
        }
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
                when {
                    bytes == null -> message = "فایل خوانده نشد"
                    name?.endsWith(".zip", ignoreCase = true) == true || isZip(bytes) -> importZip(bytes)
                    else -> importText(bytes.decodeToString(), name?.substringBeforeLast('.'))
                }
            }
        }
    }
    val qrPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.Default) { decodeQr(context, uri) }
            if (text == null) message = "کد QR در تصویر پیدا نشد" else importText(text)
        }
    }

    SubPage(title = "Amnezia", onBack = onBack, subtitle = "سرورهای داخلی یا کانفیگ AmneziaWG خودتان") {
        if (!available) item(key = "missing") {
            SNote("هستهٔ Amnezia در این نسخه از برنامه نیست (فقط در نسخه‌های arm64-v8a و armeabi-v7a ساخته‌شده در GitHub هست).", tone = LocalSx.current.warn)
        }
        if (library.storageError) item(key = "storage") {
            SNote("فضای امن کانفیگ‌های Amnezia خوانده نشد. با «پاک کردن همه» از نو شروع کنید.", tone = LocalSx.current.bad)
        }
        item(key = "import") {
            SGroup("افزودن کانفیگ", footer = "کانفیگ‌هایی که خودتان دارید: فایل .conf (یا zip چند فایل)، تصویر QR، لینک wireguard:// یا کلید vpn:// برنامهٔ Amnezia. بدون این‌ها هم «خودکار» با سرورهای داخلی برنامه وصل می‌شود؛ کانفیگ‌های شما همیشه اول امتحان می‌شوند.") {
                SRow(Icons.Outlined.ContentPaste, "از کلیپ‌بورد", "متن کانفیگ، لینک یا کلید vpn://") {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    importText(runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull().orEmpty())
                }
                RowDivider()
                SRow(Icons.Outlined.Description, "از فایل", ".conf، .txt یا .zip") {
                    runCatching { picker.launch(arrayOf("*/*")) }
                }
                RowDivider()
                SRow(Icons.Outlined.QrCode, "از تصویر QR", "عکس QR کانفیگ") {
                    runCatching { qrPicker.launch("image/*") }
                }
                Column(Modifier.padding(14.dp)) {
                    SField(pasted, { pasted = it }, "یا متن کانفیگ را این‌جا بچسبانید", singleLine = false, ltr = true, minHeight = 96.dp)
                    Spacer(Modifier.height(10.dp))
                    SButton("افزودن", onClick = { importText(pasted); pasted = "" }, modifier = Modifier.fillMaxWidth(), enabled = pasted.isNotBlank())
                }
            }
        }
        item(key = "tweaks") {
            SGroup("ضد سانسور", footer = "برای کانفیگ WireGuard ساده (بدون Jc/S1/H1…) قبل از دست‌دادن چند بستهٔ بی‌معنی می‌فرستد (Jc=4 · Jmin=40 · Jmax=70). سرور WireGuard آن‌ها را نادیده می‌گیرد. کانفیگ AmneziaWG تنظیمات خودش را نگه می‌دارد.") {
                SToggleRow(Icons.Outlined.Tune, "بسته‌های اضافه برای WireGuard ساده", if (library.junkForPlain) "روشن" else "خاموش", library.junkForPlain) {
                    runCatching { store.setJunkForPlain(it) }
                }
            }
        }
        item(key = "head") { SectionTitle("کانفیگ‌ها (${library.configs.size})") }
        if (library.isEmpty) item(key = "empty") {
            SNote("هنوز کانفیگی نیست. کانفیگ AmneziaWG خودتان را از بالا اضافه کنید.")
        } else item(key = "auto") {
            Row(
                Modifier.fillMaxWidth().sxCard(LocalSx.current, highlight = library.selectedId == null)
                    .sxClick { SelectionActions.apply(context, Target(EngineMode.AMNEZIA, ""), onConnect) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.AutoAwesome, null, tint = LocalSx.current.accent)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SText("خودکار", size = 15.sp)
                    SText(
                        if (library.pool.isEmpty()) "بهترین کانفیگ اول؛ اگر خروجی ایران بود، بعدی"
                        else "کانفیگ‌های شما، بعد ${library.pool.size} سرور داخلی؛ اگر خروجی ایران بود، بعدی",
                        size = 12.sp, color = LocalSx.current.textDim, maxLines = 1,
                    )
                }
            }
        }
        items(library.configs, key = { it.id }) { c ->
            val result = library.results[c.id]
            val selected = library.selectedId == c.id
            val exit = result?.exitCountry.orEmpty()
            val detail = buildString {
                append(if (c.hasObfuscation) "AmneziaWG" else "WireGuard")
                if (exit.isNotEmpty()) append(" · خروجی ").append(countryName(exit).ifEmpty { exit })
                if (result?.badExit == true) append(" · خروجی ایران")
                else if (result != null && !result.ok && result.error.isNotBlank()) append(" · ").append(result.error.take(60))
            }
            Row(
                Modifier.fillMaxWidth().sxCard(LocalSx.current, highlight = selected)
                    .sxClick { SelectionActions.apply(context, Target(EngineMode.AMNEZIA, c.countryCode.orEmpty(), c.id), onConnect) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlagBox(exit.ifEmpty { c.countryCode }, 26.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SText(c.name, size = 15.sp, maxLines = 1)
                    SText(detail, size = 12.sp, color = if (result?.badExit == true) LocalSx.current.bad else LocalSx.current.textDim, maxLines = 1)
                }
                PingPill(result?.takeIf { it.ok }?.latencyMs, failed = result != null && !result.ok)
                Icon(
                    Icons.Outlined.Delete, "حذف", tint = LocalSx.current.textFaint,
                    modifier = Modifier.padding(start = 6.dp).sxClick { confirmDelete = c }.padding(6.dp),
                )
            }
        }
        if (status.phase != AmneziaPhase.IDLE && status.detail.isNotBlank()) item(key = "status") {
            SNote(status.detail, tone = if (status.phase == AmneziaPhase.FAILED) LocalSx.current.bad else LocalSx.current.accent)
        }
        message?.let { m -> item(key = "msg") { SNote(m) } }
        if (library.storageError) item(key = "wipe") {
            SGroup {
                SRow(Icons.Outlined.Delete, "پاک کردن همه", "همهٔ کانفیگ‌های Amnezia از این گوشی حذف می‌شوند", tint = LocalSx.current.bad) {
                    store.wipe(); message = "پاک شد"
                }
            }
        }
    }

    confirmDelete?.let { c ->
        SConfirmDialog(
            "حذف «${c.name}»؟", "این کانفیگ از گوشی حذف می‌شود.", "حذف",
            onConfirm = {
                confirmDelete = null
                runCatching { store.delete(setOf(c.id)) }
                message = "کانفیگ حذف شد"
            },
            onDismiss = { confirmDelete = null },
            destructive = true,
        )
    }
}

private const val MAX_PICK_BYTES = 4 * 1024 * 1024

private fun isZip(bytes: ByteArray): Boolean = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
