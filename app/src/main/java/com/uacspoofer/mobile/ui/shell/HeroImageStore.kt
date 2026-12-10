package com.uacspoofer.mobile.ui.shell

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * The user's own picture for the top of home (HeroStyle.IMAGE). Picked from the gallery, scaled
 * once to at most [MAX_W] px wide and saved as one JPEG in app storage, so home only ever decodes
 * a small file. Built-in pictures (added later) go through [setBuiltIn].
 */
object HeroImageStore {
    private const val FILE = "hero_bg.jpg"
    private const val MAX_W = 1080
    private val mutable = MutableStateFlow<ImageBitmap?>(null)
    val image: StateFlow<ImageBitmap?> = mutable.asStateFlow()
    @Volatile private var loaded = false

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE)

    fun hasImage(context: Context): Boolean = file(context).length() > 0

    suspend fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        mutable.value = withContext(Dispatchers.IO) { decode(file(context)) }
    }

    /** Copies and shrinks the picked picture. Returns false when it could not be read. */
    suspend fun setFromUri(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return@withContext false
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext false
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MAX_W) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return@withContext false
        save(app, raw)
    }

    /** For pictures shipped with the app (drawable res id). */
    suspend fun setBuiltIn(context: Context, resId: Int): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val raw = BitmapFactory.decodeResource(app.resources, resId) ?: return@withContext false
        save(app, raw)
    }

    fun clear(context: Context) {
        runCatching { file(context).delete() }
        mutable.value = null
    }

    private fun save(app: Context, raw: Bitmap): Boolean {
        val scaled = if (raw.width > MAX_W) {
            Bitmap.createScaledBitmap(raw, MAX_W, (raw.height * MAX_W.toFloat() / raw.width).toInt().coerceAtLeast(1), true)
        } else raw
        val tmp = File(app.filesDir, "$FILE.tmp")
        val ok = runCatching { tmp.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 86, it) } }.getOrDefault(false)
        if (!ok || !tmp.renameTo(file(app))) {
            tmp.delete()
            return false
        }
        mutable.value = scaled.asImageBitmap()
        loaded = true
        if (scaled !== raw) raw.recycle()
        return true
    }

    private fun decode(f: File): ImageBitmap? =
        if (f.length() > 0) runCatching { BitmapFactory.decodeFile(f.path)?.asImageBitmap() }.getOrNull() else null
}
