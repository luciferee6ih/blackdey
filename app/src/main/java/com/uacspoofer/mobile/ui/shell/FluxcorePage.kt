package com.uacspoofer.mobile.ui.shell

import android.content.ClipboardManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Shield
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
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.fluxcore.FluxcorePhase
import com.uacspoofer.mobile.engine.fluxcore.FluxcoreProcess
import com.uacspoofer.mobile.engine.fluxcore.FluxcoreSettings
import com.uacspoofer.mobile.engine.fluxcore.FluxcoreStatusStore
import com.uacspoofer.mobile.engine.fluxcore.FluxcoreTransport
import com.uacspoofer.mobile.simorgh.SelectionActions
import com.uacspoofer.mobile.simorgh.Target
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun FluxcorePage(onBack: () -> Unit, onConnect: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val scope = rememberCoroutineScope()
    val status by FluxcoreStatusStore.status.collectAsStateWithLifecycle()
    val bundled = remember(context) { FluxcoreProcess.isBundled(context) }

    var saved by remember(context) { mutableStateOf(FluxcoreSettings.load(context)) }
    var country by remember { mutableStateOf(saved.country) }
    var upstream by remember { mutableStateOf(saved.upstreamProxy.orEmpty()) }
    var importInput by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    fun persist(next: FluxcoreSettings): Boolean {
        val problem = FluxcoreSettings.problem(next.country, next.upstreamProxy)
        if (problem != null) {
            message = "تنظیم نامعتبر است: $problem"
            return false
        }
        FluxcoreSettings.save(context, next)
        saved = next
        return true
    }

    fun importConfigOrKey(raw: String) {
        val clean = raw.trim()
        if (clean.isEmpty()) {
            message = "متنی برای وارد کردن وجود ندارد"
            return
        }
        scope.launch {
            if (clean.startsWith("{")) {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        FluxcoreProcess.configFile(context).writeText(clean + "\n")
                    }
                }
                message = ok.fold(
                    onSuccess = { "فایل config.json برای Fluxcore ذخیره شد" },
                    onFailure = { "ذخیره فایل ناموفق بود: ${it.message.orEmpty().take(100)}" },
                )
            } else {
                val res = FluxcoreProcess.importRecoveryKey(context, clean)
                message = res.fold(
                    onSuccess = {
                        persist(saved.copy(recoveryKey = clean))
                        "هویت Fluxcore وارد شد"
                    },
                    onFailure = { "وارد کردن کلید ناموفق بود: ${it.message.orEmpty().take(120)}" },
                )
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val text: String? = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input: java.io.InputStream ->
                            val bytes: ByteArray = input.readBytes()
                            String(bytes.copyOf(minOf(bytes.size, 512 * 1024)), Charsets.UTF_8)
                        }
                    }.getOrNull()
                }
                if (text.isNullOrBlank()) {
                    message = "فایل خوانده نشد"
                } else {
                    importConfigOrKey(text)
                }
            }
        }
    }

    SubPage(title = "Fluxcore", onBack = onBack, subtitle = "پراکسی رایگان WireGuard / AmneziaWG / WG-TLS") {
        if (!bundled) {
            item(key = "missing") {
                SNote(
                    "فایل libfluxcore.so در این بیلد نیست. ابتدا workflow «Build Fluxcore Binary» را اجرا کنید.",
                    tone = sx.warn,
                )
            }
        }

        item(key = "transport") {
            SGroup(
                "حالت انتقال (Transport)",
                footer = "در CLI رسمی Fluxcore سه حالت خودکار، سریع (WG) و ضد فیلتر (WG-TLS / AWG) پشتیبانی می‌شود.",
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FluxcoreTransport.entries.forEach { tr ->
                            val short = when (tr) {
                                FluxcoreTransport.AUTO -> "خودکار"
                                FluxcoreTransport.SPEED -> "WG"
                                FluxcoreTransport.STEALTH -> "AWG / WG-TLS"
                            }
                            SChip(
                                text = short,
                                selected = saved.transport == tr,
                                icon = Icons.Outlined.Shield,
                                modifier = Modifier.weight(1f),
                                onClick = { persist(saved.copy(transport = tr)) },
                            )
                        }
                    }
                    SText(saved.transport.labelFa, size = 12.sp, color = sx.textDim)
                }
            }
        }

        item(key = "route") {
            SGroup("کشور و پراکسی بالادستی (اختیاری)") {
                Column(Modifier.padding(14.dp)) {
                    SText("کد کشور یا شهر (خالی = سریع‌ترین)", size = 13.sp, color = sx.textDim)
                    Spacer(Modifier.height(6.dp))
                    SField(
                        value = country,
                        onChange = { country = it.take(40) },
                        placeholder = "مثلاً DE یا US:New York",
                        ltr = true,
                    )
                    Spacer(Modifier.height(12.dp))
                    SText("پراکسی بالادستی (Upstream)", size = 13.sp, color = sx.textDim)
                    Spacer(Modifier.height(6.dp))
                    SField(
                        value = upstream,
                        onChange = { upstream = it.take(160) },
                        placeholder = "مثلاً socks5://127.0.0.1:10808",
                        ltr = true,
                    )
                    Spacer(Modifier.height(12.dp))
                    SButton(
                        text = "ذخیره تنظیمات",
                        onClick = {
                            if (persist(
                                    saved.copy(
                                        country = country.trim(),
                                        upstreamProxy = upstream.trim().ifEmpty { null },
                                    ),
                                )
                            ) {
                                message = "تنظیمات Fluxcore ذخیره شد"
                            }
                        },
                        primary = false,
                        icon = Icons.Outlined.Save,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "import") {
            SGroup(
                "وارد کردن کانفیگ / کلید بازیابی",
                footer = "می‌توانید کلید بازیابی CVPN-... یا فایل config.json خودتان را وارد کنید (بدون وارد کردن هم هویت رایگان خودکار ساخته می‌شود).",
            ) {
                SRow(Icons.Outlined.ContentPaste, "از کلیپ‌بورد", "کلید بازیابی CVPN یا متن config.json") {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    val clip = runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull().orEmpty()
                    importConfigOrKey(clip)
                }
                RowDivider()
                SRow(Icons.Outlined.Description, "از فایل", "فایل .json یا .txt") {
                    runCatching { filePicker.launch(arrayOf("*/*")) }
                }
                Column(Modifier.padding(14.dp)) {
                    SField(
                        value = importInput,
                        onChange = { importInput = it },
                        placeholder = "کلید CVPN-... یا محتوای JSON را اینجا بچسبانید",
                        singleLine = false,
                        ltr = true,
                        minHeight = 84.dp,
                    )
                    Spacer(Modifier.height(10.dp))
                    SButton(
                        text = "وارد کردن",
                        onClick = {
                            importConfigOrKey(importInput)
                            importInput = ""
                        },
                        primary = false,
                        enabled = importInput.isNotBlank() && bundled,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "connect") {
            SGroup("اتصال") {
                Column(Modifier.padding(14.dp)) {
                    SButton(
                        text = "اتصال با Fluxcore",
                        onClick = {
                            val next = saved.copy(
                                country = country.trim(),
                                upstreamProxy = upstream.trim().ifEmpty { null },
                            )
                            if (persist(next)) {
                                SelectionActions.apply(context, Target(EngineMode.FLUXCORE, next.country), onConnect)
                            }
                        },
                        primary = true,
                        enabled = bundled,
                        icon = Icons.Outlined.Public,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (status.phase != FluxcorePhase.IDLE && status.detail.isNotBlank()) {
            item(key = "status") {
                SNote(status.detail, tone = if (status.phase == FluxcorePhase.FAILED) sx.bad else sx.accent)
            }
        }
        message?.let { m -> item(key = "msg") { SNote(m) } }
    }
}

