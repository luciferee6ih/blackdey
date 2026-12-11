package com.uacspoofer.mobile.ui.shell

import com.uacspoofer.mobile.ui.tour.tourTarget
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/*
 * The floating glass tab bar of «رابط کاربری ۲», ported from the old app: a rounded pill that blurs
 * the page behind it (RenderEffect, API 31+), a translucent tint with a bright rim, and the selected
 * tab as a glass bubble that slides on a spring and stretches a little while it moves. Older phones,
 * power saving or reduced motion get the same pill with a translucent solid fill (no blur).
 */

/** What the bar blurs: the tab content, recorded into a layer by [Modifier.navBackdropSource]. */
internal class NavBackdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}

internal val LocalNavBackdrop = staticCompositionLocalOf<NavBackdrop?> { null }

@Composable
internal fun rememberNavBackdrop(): NavBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { NavBackdrop(layer) }
}

/** Records the content it is applied to (a RenderNode drawn by reference) and draws it as usual. */
internal fun Modifier.navBackdropSource(backdrop: NavBackdrop?): Modifier =
    if (backdrop == null) this else this
        .onGloballyPositioned { backdrop.origin = it.boundsInRoot().topLeft }
        .drawWithContent {
            backdrop.layer.record { this@drawWithContent.drawContent() }
            drawLayer(backdrop.layer)
        }

/** Height of the floating pill; pages keep this much (plus the system bar) free at the bottom. */
internal val ClassicNavHeight: Dp = 64.dp
internal val ClassicNavClearance: Dp = ClassicNavHeight + 16.dp

internal data class NavSpec(val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

@Composable
internal fun ClassicNavBar(
    tabs: List<NavSpec>,
    selected: Int,
    onSelect: (Int) -> Unit,
    bottomInset: Dp,
    liveBlur: Boolean,
    modifier: Modifier = Modifier,
    backdrop: NavBackdrop? = LocalNavBackdrop.current,
) {
    val sx = LocalSx.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val k = sx.glass.coerceIn(0f, 1f)
    val blurOn = liveBlur && backdrop != null && k > 0.05f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val style = remember(sx.light, k, blurOn, sx.nav) { ClassicNavStyle.of(!sx.light, k, blurOn, sx.nav) }
    val blurLayer = rememberGraphicsLayer()
    var navOrigin by remember { mutableStateOf(Offset.Zero) }
    val corner = 32.dp
    val pos = remember { Animatable(selected.toFloat()) }
    LaunchedEffect(selected) {
        if (sx.anim == AnimLevel.OFF) pos.snapTo(selected.toFloat())
        else pos.animateTo(selected.toFloat(), spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow))
    }
    Box(modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = bottomInset + 10.dp)) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(ClassicNavHeight)
                .shadow(style.shadowElevation, RoundedCornerShape(corner), ambientColor = style.shadowColor, spotColor = style.shadowColor)
                .onGloballyPositioned { navOrigin = it.boundsInRoot().topLeft }
                .drawBehind {
                    val r = corner.toPx().coerceAtMost(size.height / 2f)
                    val pill = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r, r))) }
                    clipPath(pill) {
                        if (blurOn) {
                            val radius = (10f + 22f * k).dp.toPx()
                            blurLayer.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
                            val dx = navOrigin.x - backdrop.origin.x
                            val dy = navOrigin.y - backdrop.origin.y
                            blurLayer.record(size = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))) {
                                translate(-dx, -dy) { drawLayer(backdrop.layer) }
                            }
                            drawLayer(blurLayer)
                        }
                        drawRect(style.tint)
                        drawRect(Brush.verticalGradient(listOf(style.sheen, Color.Transparent), 0f, size.height * 0.62f))
                    }
                    val sw = 1.dp.toPx()
                    drawRoundRect(
                        Brush.verticalGradient(listOf(style.rimTop, style.rimBottom)),
                        topLeft = Offset(sw / 2, sw / 2), size = Size(size.width - sw, size.height - sw),
                        cornerRadius = CornerRadius(r - sw / 2, r - sw / 2), style = Stroke(sw),
                    )
                },
        ) {
            val n = tabs.size.coerceAtLeast(1)
            Box(
                Modifier.fillMaxSize().drawBehind {
                    val w = size.width / n
                    val v = abs(pos.velocity)
                    val stretch = 1f + 0.22f * (v / 8f).coerceAtMost(1f)
                    val bw = (w - 8.dp.toPx()) * stretch
                    val bh = size.height - 12.dp.toPx()
                    val c = pos.value * w + w / 2f
                    val cx = if (rtl) size.width - c else c
                    val left = cx - bw / 2f
                    val top = 6.dp.toPx()
                    val br = bh / 2f
                    drawRoundRect(style.bubble, Offset(left, top), Size(bw, bh), CornerRadius(br, br))
                    drawRoundRect(
                        Brush.verticalGradient(listOf(style.bubbleSheen, Color.Transparent), top, top + bh * 0.7f),
                        Offset(left, top), Size(bw, bh), CornerRadius(br, br),
                    )
                    val sw = 1.dp.toPx()
                    drawRoundRect(
                        Brush.verticalGradient(listOf(style.bubbleRimTop, style.bubbleRimBottom), top, top + bh),
                        Offset(left + sw / 2, top + sw / 2), Size(bw - sw, bh - sw), CornerRadius(br - sw / 2, br - sw / 2), style = Stroke(sw),
                    )
                },
            )
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                tabs.forEachIndexed { i, tab ->
                    val on = i == selected
                    val tint by animateColorAsState(if (on) sx.accent else sx.textDim, if (sx.anim == AnimLevel.OFF) snap() else tween(220), label = "navTint")
                    val press = remember { MutableInteractionSource() }
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .tourTarget(com.uacspoofer.mobile.ui.tour.TourIds.nav(i))
                            .pressScale(press, 0.9f)
                            .semantics { this.selected = on; role = Role.Tab }
                            // The sliding bubble is the feedback; a ripple would spill past the pill's round ends.
                            .clickable(interactionSource = press, indication = null) { onSelect(i) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(if (on) tab.selectedIcon else tab.icon, null, tint = tint, modifier = Modifier.size(22.dp).selectPop(on))
                        Spacer(Modifier.height(2.dp))
                        SText(
                            tab.label, size = 11.sp,
                            weight = if (on) FontWeight.Bold else FontWeight.Medium,
                            color = if (on) sx.text else sx.textDim,
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Colours of the glass bar for one theme / intensity / blur availability. */
internal data class ClassicNavStyle(
    val tint: Color,
    val sheen: Color,
    val rimTop: Color,
    val rimBottom: Color,
    val bubble: Color,
    val bubbleSheen: Color,
    val bubbleRimTop: Color,
    val bubbleRimBottom: Color,
    val shadowColor: Color,
    val shadowElevation: Dp,
) {
    companion object {
        fun of(dark: Boolean, intensity: Float, blur: Boolean, nav: Color): ClassicNavStyle {
            val k = intensity.coerceIn(0f, 1f)
            // With live blur the tint can be clear; without it the bar must stay readable over any content.
            val tintAlpha = if (blur) (0.72f - 0.34f * k) else (0.94f - 0.10f * k)
            return if (dark) ClassicNavStyle(
                tint = nav.copy(alpha = tintAlpha),
                sheen = Color.White.copy(alpha = 0.06f + 0.05f * k),
                rimTop = Color.White.copy(alpha = 0.24f),
                rimBottom = Color.White.copy(alpha = 0.05f),
                bubble = Color.White.copy(alpha = 0.10f),
                bubbleSheen = Color.White.copy(alpha = 0.10f),
                bubbleRimTop = Color.White.copy(alpha = 0.30f),
                bubbleRimBottom = Color.White.copy(alpha = 0.06f),
                shadowColor = Color.Black.copy(alpha = 0.55f),
                shadowElevation = 14.dp,
            ) else ClassicNavStyle(
                tint = Color.White.copy(alpha = tintAlpha),
                sheen = Color.White.copy(alpha = 0.35f + 0.2f * k),
                rimTop = Color.White.copy(alpha = 0.95f),
                rimBottom = Color(0x1A3C4655),
                bubble = Color(0xFFE7E9EE).copy(alpha = 0.9f),
                bubbleSheen = Color.White.copy(alpha = 0.55f),
                bubbleRimTop = Color.White,
                bubbleRimBottom = Color(0x223C4655),
                shadowColor = Color(0x553A4A60),
                shadowElevation = 16.dp,
            )
        }
    }
}
