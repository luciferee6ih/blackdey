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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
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
import com.uacspoofer.mobile.engine.chain.CoreInputStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Building blocks for the single-core engines' pages: a saved setting field and a list of
 * imported entries (paste, clipboard, file). What an entry is (a config, a link, a bridge line)
 * is decided by the [parse] the engine hands in; nothing is ever added that the user did not give.
 */
@Composable
internal fun CoreFieldEditor(
    mode: EngineMode,
    field: String,
    title: String,
    hint: String,
    footer: String? = null,
    multiline: Boolean = false,
    ltr: Boolean = true,
    password: Boolean = false,
    validate: (String) -> String? = { null },
) {
    val context = LocalContext.current
    val store = remember(context) { CoreInputStore.get(context) }
    val all by store.all.collectAsStateWithLifecycle()
    val saved = all[mode.id]?.fields?.get(field).orEmpty()
    var text by remember(saved) { mutableStateOf(saved) }
    var note by remember { mutableStateOf<String?>(null) }
    SGroup(title, footer = footer) {
        Column(Modifier.padding(14.dp)) {
            SField(text, { text = it; note = null }, hint, singleLine = !multiline, ltr = ltr, minHeight = if (multiline) 96.dp else 48.dp, password = password)
            Spacer(Modifier.height(10.dp))
            SButton(
                if (text.trim() == saved.trim()) "ذخیره شده" else "ذخیره",
                onClick = {
                    val problem = text.trim().takeIf { it.isNotEmpty() }?.let(validate)
                    note = problem ?: runCatching { store.setField(mode, field, text); "ذخیره شد" }.getOrElse { it.message ?: "ذخیره نشد" }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = text.trim() != saved.trim(),
            )
            note?.let { Spacer(Modifier.height(8.dp)); SText(it, size = 12.sp, color = LocalSx.current.textDim) }
        }
    }
}

@Composable
internal fun CoreItemsEditor(
    mode: EngineMode,
    title: String,
    footer: String,
    pasteHint: String,
    showItems: Boolean = true,
    parse: (text: String, fileName: String?) -> CoreParse,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { CoreInputStore.get(context) }
    val all by store.all.collectAsStateWithLifecycle()
    val items = all[mode.id]?.items.orEmpty()
    var pasted by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    fun import(text: String, fileName: String? = null) {
        if (text.isBlank()) { message = "متنی برای وارد کردن پیدا نشد"; return }
        scope.launch {
            message = runCatching {
                val result = withContext(Dispatchers.Default) { parse(text, fileName) }
                val n = withContext(Dispatchers.IO) { store.add(mode, result.items) }
                buildString {
                    append("$n مورد تازه اضافه شد")
                    if (result.items.size > n) append(" (${result.items.size - n} تکراری)")
                    result.note?.let { append(" · ").append(it) }
                }
            }.getOrElse { it.message ?: "خوانده نشد" }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        uris.take(20).forEach { uri ->
            scope.launch {
                val (name, bytes) = withContext(Dispatchers.IO) {
                    val n = runCatching {
                        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    }.getOrNull()
                    val b = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().take(MAX_FILE_BYTES).toByteArray() } }.getOrNull()
                    n to b
                }
                if (bytes == null) message = "فایل خوانده نشد" else import(String(bytes, Charsets.UTF_8), name)
            }
        }
    }

    SGroup(title, footer = footer) {
        SRow(Icons.Outlined.ContentPaste, "از کلیپ‌بورد", null) {
            val cm = context.getSystemService(ClipboardManager::class.java)
            import(runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull().orEmpty())
        }
        RowDivider()
        SRow(Icons.Outlined.Description, "از فایل", ".txt، .json، .conf یا فایل اشتراک") {
            runCatching { picker.launch(arrayOf("*/*")) }
        }
        Column(Modifier.padding(14.dp)) {
            SField(pasted, { pasted = it }, pasteHint, singleLine = false, ltr = true, minHeight = 96.dp)
            Spacer(Modifier.height(10.dp))
            SButton("افزودن", onClick = { import(pasted); pasted = "" }, modifier = Modifier.fillMaxWidth(), enabled = pasted.isNotBlank())
        }
    }
    message?.let { SNote(it) }
    if (showItems && items.isNotEmpty()) {
        SGroup("واردشده‌ها (${items.size})") {
            items.takeLast(MAX_SHOWN).reversed().forEachIndexed { i, item ->
                if (i > 0) RowDivider(16.dp)
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SText(item.name, size = 14.sp, maxLines = 1, modifier = Modifier.weight(1f), ltr = true)
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        Icons.Outlined.Delete, "حذف", tint = LocalSx.current.textFaint,
                        modifier = Modifier.sxClick { runCatching { store.remove(mode, setOf(item.id)) } }.padding(6.dp),
                    )
                }
            }
            if (items.size > MAX_SHOWN) SText("و ${items.size - MAX_SHOWN} مورد دیگر", size = 12.sp, color = LocalSx.current.textDim, modifier = Modifier.padding(14.dp))
            RowDivider(16.dp)
            SRow(Icons.Outlined.Delete, "حذف همه", null, tint = LocalSx.current.bad) { runCatching { store.clearItems(mode) } }
        }
    }
}

/** What an engine's parser found in imported text: entries (text, display name) and an optional note for the user. */
internal data class CoreParse(val items: List<Pair<String, String>>, val note: String? = null)

private const val MAX_FILE_BYTES = 2 * 1024 * 1024
private const val MAX_SHOWN = 40
