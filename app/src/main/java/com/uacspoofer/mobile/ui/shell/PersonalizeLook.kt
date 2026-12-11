package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Design 2 pieces for «شخصی‌سازی»: frosted cards with the same sheen and light rim as design 2's
 * floating bar, pill segmented controls with a frosted "bubble" on the chosen option, and pill
 * chips. Drawn with whatever LocalSx is provided (the Personalize screen provides design 2's
 * palette in both designs, see [personalizeLook]).
 */

/** Corner of design 2 cards; follows the user's radius but never sharper than design 2's own. */
internal fun SxColors.d2Corner() = radius.coerceAtLeast(18.dp)

/** Design 2 frosted card: its flat card, a top sheen and a light rim, like the floating bar. */
internal fun Modifier.d2Frost(sx: SxColors, highlight: Boolean = false, shape: Shape = RoundedCornerShape(sx.d2Corner())): Modifier {
    val glass = ClassicNavStyle.of(!sx.light, ShellPrefs.DEFAULT_GLASS, blur = false, nav = sx.nav)
    return this
        .sxCard(sx, shape, highlight)
        .drawBehind {
            drawRect(Brush.verticalGradient(listOf(glass.sheen, Color.Transparent), 0f, size.height * 0.55f))
        }
        .then(
            if (sx.light) Modifier
            else Modifier.border(1.dp, Brush.verticalGradient(listOf(glass.rimTop.copy(alpha = 0.16f), glass.rimBottom)), shape),
        )
}

/** Design 2 segmented control: a pill track with a frosted pill on the chosen option. */
@Composable
internal fun <T> D2Segmented(options: List<T>, selected: T, label: (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    val sx = LocalSx.current
    val glass = ClassicNavStyle.of(!sx.light, ShellPrefs.DEFAULT_GLASS, blur = false, nav = sx.nav)
    val pill = RoundedCornerShape(50)
    Row(
        modifier.fillMaxWidth().clip(pill).background(sx.surfaceHigh.copy(alpha = if (sx.light) 0.9f else 0.75f)).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { o ->
            val on = o == selected
            Box(
                Modifier.weight(1f).clip(pill)
                    .then(
                        if (on) Modifier
                            .background(if (sx.light) Color.White else lerpBubble(sx, glass.bubble))
                            .border(1.dp, Brush.verticalGradient(listOf(glass.bubbleRimTop, glass.bubbleRimBottom)), pill)
                        else Modifier,
                    )
                    .sxClick { onSelect(o) }.padding(vertical = 9.dp, horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                SText(label(o), size = 13.5.sp, weight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) sx.accent else sx.textDim)
            }
        }
    }
}

/** Frosted bubble over the track: the accent shows through a little, as on design 2's bar. */
private fun lerpBubble(sx: SxColors, bubble: Color): Color =
    androidx.compose.ui.graphics.lerp(sx.surface, sx.accent, 0.16f).copy(alpha = 0.95f).compositeOver(bubble)
