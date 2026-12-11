package com.uacspoofer.mobile.ui.shell

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.uacspoofer.mobile.R

/** The adaptive launcher icon behind each [AppIcon]. */
internal fun AppIcon.mipmap(): Int = when (this) {
    AppIcon.DEFAULT -> R.mipmap.ic_launcher
    AppIcon.SHIELD -> R.mipmap.ic_launcher_icon1
    AppIcon.POWER -> R.mipmap.ic_launcher_icon2
    AppIcon.PRISM -> R.mipmap.ic_launcher_icon3
    AppIcon.NEON -> R.mipmap.ic_launcher_icon4
    AppIcon.NIGHT -> R.mipmap.ic_launcher_icon5
}

/** Adaptive icons are not drawable by painterResource; rasterised once per size. */
internal fun appIconBitmap(context: Context, icon: AppIcon, px: Int): ImageBitmap? = runCatching {
    androidx.core.content.ContextCompat.getDrawable(context, icon.mipmap())?.let { d ->
        val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        d.setBounds(0, 0, px, px)
        d.draw(canvas)
        bmp.asImageBitmap()
    }
}.getOrNull()

@Composable
internal fun rememberAppIconBitmap(icon: AppIcon, px: Int = 168): ImageBitmap? {
    val context = LocalContext.current
    return remember(icon, px) { appIconBitmap(context, icon, px) }
}
