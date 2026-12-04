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
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import com.uacspoofer.mobile.engine.openvpn.OpenVpnCore
import com.uacspoofer.mobile.engine.openvpn.OpenVpnGateList
import com.uacspoofer.mobile.engine.openvpn.OpenVpnPhase
import com.uacspoofer.mobile.engine.openvpn.OpenVpnProfile
import com.uacspoofer.mobile.engine.openvpn.OpenVpnStatusStore
import com.uacspoofer.mobile.engine.openvpn.OpenVpnStore
import com.uacspoofer.mobile.simorgh.SelectionActions
import com.uacspoofer.mobile.simorgh.Target
import com.uacspoofer.mobile.simorgh.countryName
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * OpenVPN engine: the public VPN Gate list (used by «automatic» after the user's profiles, so the
 * engine works with nothing imported) with a manual refresh, the user's own `.ovpn` profiles (a
 * file, a zip of them or pasted text), and «automatic» or one picked profile.
 */
@Composable
internal fun OpenVpnPage(onBack: () -> Unit, onConnect: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { OpenVpnStore.get(context) }
    val library by store.library.collectAsStateWithLifecycle()
    val status by OpenVpnStatusStore.status.collectAsStateWithLifecycle()
    val available = remember(context) { OpenVpnCore.available(context) }
    var pasted by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var fetchedAt by remember { mutableLongStateOf(OpenVpnGateList.fetchedAt(context)) }
    var confirmDelete by remember { mutableStateOf<OpenVpnProfile?>(null) }

    fun importText(text: String, name: String? = null) {
        val clean = text.trim()
        if (clean.isEmpty()) { message = "متنی برای وارد کردن پیدا نشد"; return }
        scope.launch {
            message = runCatching {
                val n = withContext(Dispatchers.IO) { store.importText(clean, name).size }
                "$n پروفایل OpenVPN اضافه شد"
            }.getOrElse { it.message ?: "پروفایل خوانده نشد" }
        }
    }

    fun importZip(bytes: ByteArray) {
        scope.launch {
            message = runCatching {
                val n = withContext(Dispatchers.IO) { store.importZip(bytes).size }
                "$n پروفایل از فایل zip اضافه شد"
            }.getOrElse { it.message ?: "فایل zip خوانده نشد" }
        }
    }

    fun refreshList() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val n = withContext(Dispatchers.IO) { runCatching { OpenVpnGateList.refresh(context, force = true) }.getOrNull() }
            refreshing = false
            fetchedAt = OpenVpnGateList.fetchedAt(context)
            message = if (n != null) "فهرست VPN Gate به‌روز شد: $n سرور" else "فهرست تازه دریافت نشد؛ فهرست فعلی می‌ماند"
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
                    name?.endsWith(".zip", ignoreCase = true) == true || isZipBytes(bytes) -> importZip(bytes)
                    else -> importText(bytes.decodeToString(), name?.substringBeforeLast('.'))
                }
            }
        }
    }

    SubPage(title = "OpenVPN", onBack = onBack, subtitle = "سرورهای داوطلب VPN Gate یا پروفایل .ovpn خودتان") {
        if (!available) item(key = "missing") {
            SNote("هستهٔ OpenVPN در این نسخه از برنامه نیست (فقط در نسخه‌های arm64-v8a و armeabi-v7a ساخته‌شده در GitHub هست).", tone = LocalSx.current.warn)
        }
        if (library.storageError) item(key = "storage") {
            SNote("فضای امن پروفایل‌های OpenVPN خوانده نشد. با «پاک کردن همه» از نو شروع کنید.", tone = LocalSx.current.bad)
        }
        item(key = "gate") {
            val when_ = if (fetchedAt > 0L) DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(fetchedAt)) else "نسخهٔ داخل برنامه"
            SGroup(
                "سرورهای VPN Gate (${library.gate.size})",
                footer = "VPN Gate فهرست عمومی سرورهای داوطلب یک پروژهٔ دانشگاهی (دانشگاه تسوکوبا) است. «خودکار» بدون هیچ فایلی با همین فهرست وصل می‌شود و اگر خروجی ایران بود، سرور بعدی را امتحان می‌کند. فهرست هر چند ساعت یک بار هنگام اتصال تازه می‌شود.",
            ) {
                SRow(Icons.Outlined.Refresh, if (refreshing) "در حال دریافت…" else "به‌روزرسانی فهرست", "آخرین فهرست: $when_") {
                    refreshList()
                }
            }
        }
        item(key = "import") {
            SGroup("افزودن پروفایل (اختیاری)", footer = "پروفایل .ovpn خودتان با گواهی‌های داخل فایل (<ca>، <cert>/<key>) یا نام کاربری و رمز در بلوک <auth-user-pass>. پروفایل‌های tls-auth و tls-crypt پشتیبانی نمی‌شوند. پروفایل‌های شما همیشه پیش از VPN Gate امتحان می‌شوند.") {
                SRow(Icons.Outlined.ContentPaste, "از کلیپ‌بورد", "متن کامل پروفایل .ovpn") {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    importText(runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull().orEmpty())
                }
                RowDivider()
                SRow(Icons.Outlined.Description, "از فایل", ".ovpn، .conf یا .zip") {
                    runCatching { picker.launch(arrayOf("*/*")) }
                }
                Column(Modifier.padding(14.dp)) {
                    SField(pasted, { pasted = it }, "یا متن پروفایل را این‌جا بچسبانید", singleLine = false, ltr = true, minHeight = 96.dp)
                    Spacer(Modifier.height(10.dp))
                    SButton("افزودن", onClick = { importText(pasted); pasted = "" }, modifier = Modifier.fillMaxWidth(), enabled = pasted.isNotBlank())
                }
            }
        }
        item(key = "head") { SectionTitle("پروفایل‌های شما (${library.profiles.size})") }
        if (library.isEmpty) item(key = "empty") {
            SNote("هنوز سروری نیست. «به‌روزرسانی فهرست» را بزنید یا پروفایل .ovpn خودتان را اضافه کنید.")
        } else item(key = "auto") {
            Row(
                Modifier.fillMaxWidth().sxCard(LocalSx.current, highlight = library.selectedId == null)
                    .sxClick { SelectionActions.apply(context, Target(EngineMode.OPENVPN, ""), onConnect) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.AutoAwesome, null, tint = LocalSx.current.accent)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SText("خودکار", size = 15.sp)
                    SText(
                        if (library.profiles.isEmpty()) "${library.gate.size} سرور VPN Gate؛ اگر خروجی ایران بود، بعدی"
                        else "پروفایل‌های شما، بعد ${library.gate.size} سرور VPN Gate؛ اگر خروجی ایران بود، بعدی",
                        size = 12.sp, color = LocalSx.current.textDim, maxLines = 1,
                    )
                }
            }
        }
        items(library.profiles, key = { it.id }) { p ->
            val result = library.results[p.id]
            val selected = library.selectedId == p.id
            val exit = result?.exitCountry.orEmpty()
            val detail = buildString {
                append(p.proto.uppercase()).append(' ').append(p.port)
                if (exit.isNotEmpty()) append(" · خروجی ").append(countryName(exit).ifEmpty { exit })
                if (result?.badExit == true) append(" · خروجی ایران")
                else if (result != null && !result.ok && result.error.isNotBlank()) append(" · ").append(result.error.take(60))
            }
            Row(
                Modifier.fillMaxWidth().sxCard(LocalSx.current, highlight = selected)
                    .sxClick { SelectionActions.apply(context, Target(EngineMode.OPENVPN, p.countryCode.orEmpty(), p.id), onConnect) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlagBox(exit.ifEmpty { p.countryCode }, 26.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SText(p.name, size = 15.sp, maxLines = 1)
                    SText(detail, size = 12.sp, color = if (result?.badExit == true) LocalSx.current.bad else LocalSx.current.textDim, maxLines = 1)
                }
                PingPill(result?.takeIf { it.ok }?.latencyMs, failed = result != null && !result.ok)
                Icon(
                    Icons.Outlined.Delete, "حذف", tint = LocalSx.current.textFaint,
                    modifier = Modifier.padding(start = 6.dp).sxClick { confirmDelete = p }.padding(6.dp),
                )
            }
        }
        if (status.phase != OpenVpnPhase.IDLE && status.detail.isNotBlank()) item(key = "status") {
            SNote(status.detail, tone = if (status.phase == OpenVpnPhase.FAILED) LocalSx.current.bad else LocalSx.current.accent)
        }
        message?.let { m -> item(key = "msg") { SNote(m) } }
        if (library.storageError) item(key = "wipe") {
            SGroup {
                SRow(Icons.Outlined.Delete, "پاک کردن همه", "همهٔ پروفایل‌های OpenVPN از این گوشی حذف می‌شوند", tint = LocalSx.current.bad) {
                    store.wipe(); message = "پاک شد"
                }
            }
        }
    }

    confirmDelete?.let { p ->
        SConfirmDialog(
            "حذف «${p.name}»؟", "این پروفایل از گوشی حذف می‌شود.", "حذف",
            onConfirm = {
                confirmDelete = null
                runCatching { store.delete(setOf(p.id)) }
                message = "پروفایل حذف شد"
            },
            onDismiss = { confirmDelete = null },
            destructive = true,
        )
    }
}

private const val MAX_PICK_BYTES = 4 * 1024 * 1024

private fun isZipBytes(bytes: ByteArray): Boolean = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
