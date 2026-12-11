package com.uacspoofer.mobile.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.engine.foxy.FoxyQuota
import com.uacspoofer.mobile.engine.foxy.FoxyQuotaStore
import com.uacspoofer.mobile.ui.homeLtr

/** Persian text of the remaining-data line (English through assets/i18n/en-p11.json). */
internal fun foxyQuotaText(quota: FoxyQuota): String = when {
    !quota.known -> ""
    quota.unlimited -> "حجم Firefox VPN: نامحدود"
    quota.exhausted -> "حجم رایگان Firefox VPN این دوره تمام شده"
    else -> "حجم باقی‌ماندهٔ Firefox VPN: " + homeLtr(quota.amountText())
}

/** Second line under it when the allowance is under 10%. */
internal fun foxyQuotaWarning(quota: FoxyQuota): String =
    if (quota.low && !quota.exhausted) "کمتر از ۱۰٪ حجم Firefox VPN مانده؛ موتور دیگری را آماده داشته باش." else ""

/**
 * Remaining Firefox VPN data, from Mozilla's own quota headers (last reading, kept across
 * restarts). Shows nothing until Mozilla has reported a number. Warning colour under 10%.
 */
@Composable
internal fun FoxyQuotaLine(size: Float = 12.5f) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { FoxyQuotaStore.load(context) }
    val quota by FoxyQuotaStore.quota.collectAsStateWithLifecycle()
    val text = foxyQuotaText(quota)
    if (text.isEmpty()) return
    val sx = LocalSx.current
    SText(text, size = size.sp, color = when {
        quota.exhausted -> sx.bad
        quota.low -> sx.warn
        else -> sx.textDim
    })
    val warning = foxyQuotaWarning(quota)
    if (warning.isNotEmpty()) SText(warning, size = (size - 0.5f).sp, color = sx.warn, maxLines = 2)
}
