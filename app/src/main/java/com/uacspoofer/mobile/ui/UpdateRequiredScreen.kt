package com.uacspoofer.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uacspoofer.mobile.ui.i18n.Text
import com.uacspoofer.mobile.ui.shell.openExternalLink
import com.uacspoofer.mobile.ui.theme.UacColors

/**
 * Non-dismissible screen shown instead of the app when the forced-update gate
 * reports this build is older than the required minimum. There is no way back
 * into the app from here; the only action opens the download page.
 */
@Composable
internal fun UpdateRequiredScreen(downloadUrl: String) {
    val context = LocalContext.current
    GlassBackdrop(accent = UacColors.NeonMagenta) {
        Column(
            modifier = Modifier.fillMaxWidth().align(Alignment.Center).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Outlined.SystemUpdate, null, tint = UacColors.NeonMagenta, modifier = Modifier.size(56.dp))
            Spacer(Modifier.height(18.dp))
            Text("نسخه‌ی جدید لازم است", color = UacColors.TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                "این نسخه دیگر پشتیبانی نمی‌شود. برای ادامه، آخرین نسخه را نصب کن.",
                color = UacColors.TextSecondary, fontSize = 13.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(22.dp))
            Text(
                "دریافت نسخه‌ی جدید",
                color = UacColors.NeonMagenta,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .glassSurface(RoundedCornerShape(16.dp))
                    .clickable { openExternalLink(context, downloadUrl) }
                    .padding(horizontal = 18.dp, vertical = 12.dp),
            )
        }
    }
}
