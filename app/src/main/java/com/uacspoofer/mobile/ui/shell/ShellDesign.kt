package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.max

/*
 * The three designs. Blackdey keeps the colours as they are. Aurora brings back the old app's night
 * palette (violet, mint, rose) with its soft aurora glow. Liquid Glass turns cards and the bottom bar
 * into frosted, see-through panes over a coloured backdrop. Every page reads these through LocalSx,
 * so all screens follow the chosen design.
 */

private val AURORA_VIOLET = Color(0xFF7C6CF2)
private val AURORA_MINT = Color(0xFF4FE3C1)
private val AURORA_ROSE = Color(0xFFFF6B8B)

internal fun SxColors.withDesign(p: ShellPrefs): SxColors = when (p.design) {
    UiDesign.BLACKDEY -> this
    UiDesign.AURORA -> aurora(p)
    UiDesign.GLASS -> glass()
}.copy(design = p.design)

private fun SxColors.aurora(p: ShellPrefs): SxColors {
    // The user's own accent wins; the default green becomes the old violet.
    val customAccent = p.accent != ShellPrefs.DEFAULT_ACCENT
    return if (light) {
        val accent = if (customAccent) this.accent else Color(0xFF5E4FE0)
        copy(
            bgTop = Color(0xFFF4F2FF), bgBottom = Color(0xFFEFFAF7),
            surface = Color.White, surfaceHigh = Color(0xFFF0EEFB), stroke = Color(0xFFE4E1F5),
            text = Color(0xFF1A1838), textDim = Color(0xFF64627E), textFaint = Color(0xFF9C9AB2),
            accent = accent, onAccent = Color.White, good = Color(0xFF0B9A74),
            nav = Color.White, mapSea = Color(0xFFE6E3FA), mapLand = Color.White, mapBorder = Color(0xFFE6E3FA),
        )
    } else {
        val accent = if (customAccent) this.accent else AURORA_VIOLET
        copy(
            bgTop = Color(0xFF07091A), bgBottom = Color(0xFF0D1030),
            surface = Color(0xFF13163A), surfaceHigh = Color(0xFF1C2050), stroke = Color(0xFF262A5C),
            text = Color(0xFFF5F6FF), textDim = Color(0xFFB0B3D6), textFaint = Color(0xFF7A7DA6),
            accent = accent, onAccent = Color.White, good = AURORA_MINT, warn = Color(0xFFFFB547), bad = AURORA_ROSE,
            nav = Color(0xFF0C0E28), mapSea = Color(0xFF0B0E2A), mapLand = Color(0xFF2A2E62), mapBorder = Color(0xFF0B0E2A),
        )
    }
}

private fun SxColors.glass(): SxColors {
    val r = max(radius.value, 22f).dp
    return if (light) {
        copy(
            bgTop = Color(0xFFE6EDF8), bgBottom = Color(0xFFF5EFFA),
            surface = Color.White.copy(alpha = 0.62f), surfaceHigh = Color.White.copy(alpha = 0.46f),
            stroke = Color.White.copy(alpha = 0.85f), radius = r,
            nav = Color.White.copy(alpha = 0.55f),
        )
    } else {
        copy(
            bgTop = Color(0xFF0A0F1E), bgBottom = Color(0xFF151A34),
            surface = Color.White.copy(alpha = 0.075f), surfaceHigh = Color.White.copy(alpha = 0.12f),
            stroke = Color.White.copy(alpha = 0.16f), radius = r,
            nav = Color(0xFF101528).copy(alpha = 0.6f),
            mapSea = Color(0xFF0E1428), mapLand = Color(0xFF2B3352), mapBorder = Color(0xFF0E1428),
        )
    }
}

/** Page background for the chosen design: flat for Blackdey, glow or coloured backdrop for the others. */
internal fun Modifier.sxBackdrop(sx: SxColors): Modifier = when (sx.design) {
    UiDesign.BLACKDEY -> this.background(sx.bgTop)
    UiDesign.AURORA -> this
        .background(Brush.verticalGradient(listOf(sx.bgTop, sx.bgBottom)))
        .drawBehind {
            val a = if (sx.light) 0.16f else 0.28f
            glow(AURORA_VIOLET.copy(alpha = a), Offset(size.width * 0.15f, size.height * 0.08f), size.width * 0.8f)
            glow(AURORA_MINT.copy(alpha = a * 0.8f), Offset(size.width * 0.95f, size.height * 0.32f), size.width * 0.7f)
            glow(AURORA_ROSE.copy(alpha = a * 0.6f), Offset(size.width * 0.3f, size.height * 0.85f), size.width * 0.75f)
        }
    UiDesign.GLASS -> this
        .background(Brush.verticalGradient(listOf(sx.bgTop, sx.bgBottom)))
        .drawBehind {
            val a = if (sx.light) 0.30f else 0.34f
            glow(sx.accent.copy(alpha = a), Offset(size.width * 0.85f, size.height * 0.12f), size.width * 0.75f)
            glow(Color(0xFF4F8DF7).copy(alpha = a), Offset(size.width * 0.05f, size.height * 0.45f), size.width * 0.8f)
            glow(Color(0xFFF0588A).copy(alpha = a * 0.75f), Offset(size.width * 0.75f, size.height * 0.9f), size.width * 0.7f)
        }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.glow(color: Color, center: Offset, radius: Float) {
    drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center = center, radius = radius), radius = radius, center = center)
}
