package com.uacspoofer.mobile.ui

import androidx.compose.runtime.Composable
import com.uacspoofer.mobile.ui.theme.AppTheme

/*
 * The old neumorphic appearance panel (with its glass slider) was removed: Personalize replaced it
 * and nothing opened it any more. Only the theme names, still used by Settings, remain.
 */

@Composable
internal fun neoThemeName(theme: AppTheme): String = when (theme) {
    AppTheme.CLASSIC -> homeText("Graphite", "گرافیت")
    AppTheme.MIST -> homeText("Mist", "مه")
    AppTheme.NEON -> homeText("Neon", "نئون")
    AppTheme.SOLARIS -> homeText("Solaris", "سولاریس")
    AppTheme.MIDNIGHT -> homeText("Midnight", "نیمه‌شب")
    AppTheme.SAHAR -> homeText("Sahar", "سحر")
    AppTheme.JANGAL -> homeText("Jangal", "جنگل")
    AppTheme.FIROUZEH -> homeText("Firouzeh", "فیروزه")
}
