package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/*
 * The two designs. The default keeps the Blackdey colours as they are. «رابط کاربری ۲» brings back
 * the old app's palette: navy (dark), true black (AMOLED) or off-white (light) pages, flat cards
 * with a hairline border, and violet as the default accent. Every page reads these through LocalSx,
 * so all screens follow the chosen design.
 */

/** Old app violet; the default accent of design 2 when the user has not picked one. */
internal val CLASSIC_VIOLET = Color(0xFF7C6CF2)
private val CLASSIC_VIOLET_LIGHT = Color(0xFF5E4FE0)

internal fun SxColors.withDesign(p: ShellPrefs): SxColors = when (p.design) {
    UiDesign.BLACKDEY -> this
    UiDesign.CLASSIC -> classic(p)
}.copy(design = p.design)

private fun SxColors.classic(p: ShellPrefs): SxColors {
    if (p.skin == Skin.MONO) return this
    val customAccent = p.accent != ShellPrefs.DEFAULT_ACCENT
    val amoled = p.skin == Skin.AMOLED
    return when {
        light -> {
            val accent = if (customAccent) this.accent else CLASSIC_VIOLET_LIGHT
            copy(
                bgTop = Color(0xFFF5F5F2), bgBottom = Color(0xFFF5F5F2),
                surface = Color.White, surfaceHigh = Color(0xFFEDEDE8), stroke = Color(0xFFE6E6E1),
                text = Color(0xFF16191D), textDim = Color(0xFF5F6670), textFaint = Color(0xFF9AA0A8),
                accent = accent, onAccent = Color.White,
                good = Color(0xFF0B9A74), warn = Color(0xFFE07B00), bad = Color(0xFFD93B30),
                nav = Color.White, mapSea = Color(0xFFE3E7EE), mapLand = Color.White, mapBorder = Color(0xFFE3E7EE),
            )
        }
        amoled -> {
            val accent = if (customAccent) this.accent else lerp(CLASSIC_VIOLET, Color.White, 0.08f)
            copy(
                bgTop = Color(0xFF050505), bgBottom = Color(0xFF050505),
                surface = Color(0xFF141416), surfaceHigh = Color(0xFF202024), stroke = Color(0xFF26262B),
                text = Color(0xFFF5F5F7), textDim = Color(0xFF9C9CA3), textFaint = Color(0xFF64646B),
                accent = accent, onAccent = Color.White,
                good = Color(0xFF30D158), warn = Color(0xFFFF9F0A), bad = Color(0xFFFF453A),
                nav = Color(0xFF101013), mapSea = Color(0xFF0C0D12), mapLand = Color(0xFF26272E), mapBorder = Color(0xFF0C0D12),
            )
        }
        else -> {
            val accent = if (customAccent) this.accent else lerp(CLASSIC_VIOLET, Color.White, 0.08f)
            copy(
                bgTop = Color(0xFF0B1220), bgBottom = Color(0xFF0B1220),
                surface = Color(0xFF151E2C), surfaceHigh = Color(0xFF1C2738), stroke = Color(0xFF223047),
                text = Color(0xFFEEF2F7), textDim = Color(0xFF9AA6B8), textFaint = Color(0xFF5F6B7E),
                accent = accent, onAccent = Color.White,
                good = Color(0xFF3FD1AE), warn = Color(0xFFFFA43A), bad = Color(0xFFFF6B66),
                nav = Color(0xFF111A28), mapSea = Color(0xFF0E1626), mapLand = Color(0xFF263349), mapBorder = Color(0xFF0E1626),
            )
        }
    }
}

/** Page background for the chosen design (both are flat). */
internal fun Modifier.sxBackdrop(sx: SxColors): Modifier = this.background(sx.bgTop)

/**
 * The look of «شخصی‌سازی» in both designs: design 2's palette (navy / black / off-white pages,
 * its surfaces, strokes and text colours) with the accent the user really has, so every
 * selection mark shows the true main colour. In design 2 this is simply the current look.
 */
internal fun SxColors.personalizeLook(p: ShellPrefs): SxColors {
    if (design == UiDesign.CLASSIC) return this
    val d2 = withDesign(p.copy(design = UiDesign.CLASSIC))
    return d2.copy(accent = accent, onAccent = onAccent, design = UiDesign.CLASSIC)
}
