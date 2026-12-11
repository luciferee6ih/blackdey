package com.uacspoofer.mobile.ui.tour

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uacspoofer.mobile.ui.shell.AnimLevel
import com.uacspoofer.mobile.ui.shell.LocalSx
import com.uacspoofer.mobile.ui.shell.SIMORGH_TELEGRAM_HANDLE
import com.uacspoofer.mobile.ui.shell.SText
import com.uacspoofer.mobile.ui.shell.SxColors
import com.uacspoofer.mobile.ui.shell.openTelegramChannel
import com.uacspoofer.mobile.ui.shell.sxClick
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private data class CardModel(val step: Int, val target: Rect?)

/**
 * The spotlight tour: dims the app, cuts a rounded glowing window around one part, and shows a
 * card (title, n/N, progress, Skip / Next) with a hand-drawn arrow to it. Steps whose part is on
 * another tab or page navigate there first; steps whose part cannot be found are skipped.
 *
 * Every animation here is finite (spotlight move, arrow draw, two glow breaths) and the only
 * loop is a 250 ms position check while a step is showing; it all ends with the tour.
 */
@Composable
internal fun TourOverlay(state: TourState, nav: TourNav, modifier: Modifier = Modifier) {
    val sx = LocalSx.current
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val reduced = sx.anim == AnimLevel.OFF
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var origin by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val scrim = remember { Animatable(0f) }
    val spot = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
    val arrow = remember { Animatable(0f) }
    val pulse = remember { Animatable(0f) }
    val progress = remember { Animatable(0f) }
    var card by remember { mutableStateOf<CardModel?>(null) }
    var cardH by remember { mutableFloatStateOf(with(density) { 210.dp.toPx() }) }
    var closing by remember { mutableStateOf(false) }

    val px = remember(density) { { d: Float -> d * density.density } }
    val gap = px(64f)
    val safeTop = with(density) { topInset.toPx() } + px(10f)
    val safeBottom = size.height - with(density) { navInset.toPx() } - px(10f)
    val contentBottom = safeBottom - px(72f)
    val latestNav by rememberUpdatedState(nav)

    fun close() {
        if (closing) return
        closing = true
        scope.launch {
            card = null
            arrow.snapTo(0f)
            latestNav.setPages(emptyList())
            latestNav.setTab(0)
            scrim.animateTo(0f, tween(if (reduced) 0 else 280))
            state.finish()
        }
    }

    fun toLocal(r: Rect): Rect = r.translate(-origin.x, -origin.y)

    fun lit(r: Rect): Rect {
        val p = px(7f)
        return Rect(r.left - p, r.top - p, r.right + p, r.bottom + p)
    }

    BackHandler(enabled = !closing) { if (state.step > 0) state.previous() else close() }

    LaunchedEffect(state.step, size) {
        if (size == IntSize.Zero || closing) return@LaunchedEffect
        val index = state.step
        val step = state.steps[index]
        card = null
        arrow.snapTo(0f)
        pulse.snapTo(0f)
        if (scrim.value < 1f) launch { scrim.animateTo(1f, tween(if (reduced) 0 else 420)) }

        val wantPages = listOfNotNull(step.route)
        if (latestNav.pages() != wantPages) latestNav.setPages(wantPages)
        if (latestNav.tab() != step.tab) latestNav.setTab(step.tab)

        val found = locate(step, density.density, cardH, safeTop + origin.y, (if (step.route == null) contentBottom else safeBottom) + origin.y, gap, reduced)
            ?.let(::toLocal)
        if (found == null && step.skipIfMissing && step.targets.isNotEmpty()) {
            state.skipMissing()
            return@LaunchedEffect
        }
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        launch { progress.animateTo((index + 1f) / state.steps.size, tween(if (reduced) 0 else 420, easing = FastOutSlowInEasing)) }
        val dest = found?.let(::lit) ?: Rect(Offset(size.width / 2f, size.height * 0.42f), androidx.compose.ui.geometry.Size.Zero)
        if (spot.value == Rect.Zero) {
            // First stop: the window opens from the whole screen down onto the part.
            spot.snapTo(Rect(0f, 0f, size.width.toFloat(), size.height.toFloat()))
        }
        card = CardModel(index, found)
        if (reduced) spot.snapTo(dest) else spot.animateTo(dest, spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow))
        if (found != null) {
            if (reduced) arrow.snapTo(1f) else arrow.animateTo(1f, tween(460, easing = FastOutSlowInEasing))
            if (!reduced && sx.anim == AnimLevel.FULL) {
                launch {
                    repeat(2) {
                        pulse.animateTo(1f, tween(650, easing = FastOutSlowInEasing))
                        pulse.animateTo(0f, tween(650, easing = FastOutSlowInEasing))
                    }
                }
            }
            // Follow the part if the screen under it shifts (an item loading, a page settling).
            var last = found
            while (isActive) {
                delay(250L)
                val now = TourTargets.firstBounds(step.targets)?.second?.let(::toLocal) ?: continue
                if (abs(now.top - last!!.top) > 1.5f || abs(now.left - last.left) > 1.5f || abs(now.height - last.height) > 1.5f) {
                    last = now
                    card = CardModel(index, now)
                    if (reduced) spot.snapTo(lit(now)) else spot.animateTo(lit(now), tween(220))
                }
            }
        }
    }

    val scrimColor = if (sx.light) Color(0xFF071014).copy(alpha = 0.60f) else Color.Black.copy(alpha = 0.70f)
    val glow = sx.accent
    val ringInner = if (sx.light) Color.White else lerp(sx.surfaceHigh, Color.White, 0.35f)

    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { c ->
                origin = c.boundsInRoot().topLeft
                size = c.size
            }
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    val r = spot.value
                    if (!closing && card != null && r.width > 4f && r.contains(pos)) state.next()
                }
            }
            .semantics { contentDescription = "tour" },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val a = scrim.value
            if (a <= 0.001f) return@Canvas
            val r = spot.value
            val radius = holeRadius(r, density.density)
            val hole = r.width > 1f && r.height > 1f
            val path = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(0f, 0f, this@Canvas.size.width, this@Canvas.size.height))
                if (hole) addRoundRect(RoundRect(r, CornerRadius(radius, radius)))
            }
            drawPath(path, scrimColor.copy(alpha = scrimColor.alpha * a))
            if (!hole) return@Canvas
            drawGlow(r, radius, glow, ringInner, a, pulse.value, density.density)
            val c = card
            if (c?.target != null && arrow.value > 0f) {
                val (side, top) = placeTourCard(lit(c.target), cardH, safeTop, safeBottom, gap)
                drawTourArrow(r, side, top, cardH, this@Canvas.size.width, arrow.value, glow, rtl, density.density)
            }
        }

        AnimatedContent(
            targetState = card,
            contentKey = { it?.step ?: -1 },
            transitionSpec = {
                val d = if (reduced) 0 else 1
                (fadeIn(tween(260 * d, delayMillis = 60 * d)) + scaleIn(tween(320 * d, easing = FastOutSlowInEasing), initialScale = 0.94f) +
                    slideInVertically(tween(360 * d, easing = FastOutSlowInEasing)) { it / 6 }) togetherWith
                    (fadeOut(tween(140 * d)) + scaleOut(tween(140 * d), targetScale = 0.96f))
            },
            label = "tourCard",
            modifier = Modifier.fillMaxSize(),
        ) { model ->
            if (model == null) {
                Box(Modifier.fillMaxSize())
                return@AnimatedContent
            }
            val step = state.steps[model.step]
            val (_, top) = placeTourCard(model.target?.let(::lit), cardH, safeTop, safeBottom, gap)
            Box(Modifier.fillMaxSize()) {
                TourCard(
                    step = step,
                    index = model.step,
                    total = state.steps.size,
                    progress = { progress.value },
                    onNext = { if (model.step == state.steps.lastIndex) close() else state.next() },
                    onBack = { state.previous() },
                    onSkip = { close() },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset { IntOffset(0, top.toInt()) }
                        .padding(horizontal = 16.dp)
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                        .onSizeChanged { if (it.height > 0) cardH = it.height.toFloat() },
                )
            }
        }
    }
}

/** Looks for the step's part: waits for it, scrolls its list to find it, then into a good spot. */
private suspend fun locate(
    step: TourStep,
    density: Float,
    cardH: Float,
    safeTop: Float,
    safeBottom: Float,
    gap: Float,
    reduced: Boolean,
): Rect? {
    if (step.targets.isEmpty()) return null
    var hit = awaitTarget(step.targets, frames = 40)
    val host = step.host?.let { TourTargets.host(it) }
    if (hit == null && host != null) hit = scrollSearch(host, step.targets, (safeBottom - safeTop) * 0.7f, reduced)
    if (hit == null) return null
    if (host != null) {
        val delta = tourScrollDelta(hit.second, cardH, safeTop, safeBottom, gap, 16f * density)
        if (abs(delta) > 2f) {
            if (reduced) host.scrollBy(delta) else host.animateScrollBy(delta, tween(440, easing = FastOutSlowInEasing))
        }
    }
    return awaitStable(step.targets) ?: TourTargets.firstBounds(step.targets)?.second
}

private suspend fun awaitTarget(ids: List<String>, frames: Int): Pair<String, Rect>? {
    repeat(frames) {
        TourTargets.firstBounds(ids)?.let { return it }
        withFrameNanos { }
    }
    return TourTargets.firstBounds(ids)
}

private suspend fun scrollSearch(host: ScrollableState, ids: List<String>, chunk: Float, reduced: Boolean): Pair<String, Rect>? {
    for (dir in listOf(1f, -1f)) {
        for (i in 0 until 16) {
            if (dir > 0 && !host.canScrollForward) break
            if (dir < 0 && !host.canScrollBackward) break
            if (reduced) host.scrollBy(chunk * dir) else host.animateScrollBy(chunk * dir, tween(170))
            withFrameNanos { }
            TourTargets.firstBounds(ids)?.let { return it }
        }
    }
    return null
}

/** Waits until the part stops moving (page slide-ins, list settling): three identical frames. */
private suspend fun awaitStable(ids: List<String>): Rect? {
    var last: Rect? = null
    var same = 0
    repeat(36) {
        withFrameNanos { }
        val r = TourTargets.firstBounds(ids)?.second
        if (r != null && last != null && abs(r.left - last!!.left) < 0.5f && abs(r.top - last!!.top) < 0.5f &&
            abs(r.width - last!!.width) < 0.5f && abs(r.height - last!!.height) < 0.5f
        ) {
            same += 1
            if (same >= 3) return r
        } else {
            same = 0
        }
        last = r
    }
    return last
}

/** Round parts (the power button) get a circle, everything else a soft rounded rectangle. */
private fun holeRadius(r: Rect, density: Float): Float {
    val w = r.width
    val h = r.height
    val squareish = abs(w - h) < 14f * density && w < 220f * density
    return if (squareish) min(w, h) / 2f else min(24f * density, min(w, h) / 2f)
}

private fun DrawScope.drawGlow(r: Rect, radius: Float, accent: Color, inner: Color, alpha: Float, pulse: Float, density: Float) {
    fun ring(inflate: Float, width: Float, color: Color) {
        val rr = Rect(r.left - inflate, r.top - inflate, r.right + inflate, r.bottom + inflate)
        val rad = radius + inflate
        drawRoundRect(
            color = color,
            topLeft = rr.topLeft,
            size = rr.size,
            cornerRadius = CornerRadius(rad, rad),
            style = Stroke(width = width),
        )
    }
    // Soft outer glow: a few wide, faint strokes (cheaper than a blur layer).
    val breath = 0.65f + 0.35f * pulse
    for (i in 4 downTo 1) {
        ring(i * 3.2f * density, 3.4f * density, accent.copy(alpha = (0.07f * (5 - i)) * breath * alpha))
    }
    ring(1.5f * density, 3f * density, accent.copy(alpha = 0.95f * alpha))
    ring(-0.5f * density, 1.6f * density, inner.copy(alpha = 0.85f * alpha))
    if (pulse > 0.01f) {
        ring((4f + pulse * 12f) * density, 2f * density, accent.copy(alpha = (1f - pulse) * 0.55f * alpha))
    }
}

/** A curved, hand-drawn style arrow from the card to the lit part, drawn in as [t] goes 0..1. */
private fun DrawScope.drawTourArrow(
    target: Rect,
    side: CardSide,
    cardTop: Float,
    cardH: Float,
    width: Float,
    t: Float,
    color: Color,
    rtl: Boolean,
    density: Float,
) {
    if (side == CardSide.CENTER) return
    val cardBottom = cardTop + cardH
    val cx = target.center.x
    val inset = 56f * density
    val startX = cx.coerceIn(inset, width - inset) + (if (rtl) 18f else -18f) * density
    val start: Offset
    val end: Offset
    if (side == CardSide.ABOVE) {
        start = Offset(startX, cardBottom + 8f * density)
        end = Offset(cx, target.top - 8f * density)
    } else {
        start = Offset(startX, cardTop - 8f * density)
        end = Offset(cx, target.bottom + 8f * density)
    }
    val dist = (end - start).getDistance()
    if (dist < 18f * density) return
    // Bow sideways like a quick pen stroke; the bow flips with the reading direction.
    val mid = Offset((start.x + end.x) / 2f, (start.y + end.y) / 2f)
    val nx = -(end.y - start.y) / dist
    val ny = (end.x - start.x) / dist
    val bow = (if (rtl) -1f else 1f) * min(26f * density, dist * 0.45f)
    val ctrl = Offset(mid.x + nx * bow, mid.y + ny * bow)
    val full = Path().apply {
        moveTo(start.x, start.y)
        quadraticTo(ctrl.x, ctrl.y, end.x, end.y)
    }
    val measure = PathMeasure()
    measure.setPath(full, false)
    val len = measure.length
    val part = Path()
    measure.getSegment(0f, len * t, part, true)
    val stroke = Stroke(width = 2.6f * density, cap = StrokeCap.Round)
    drawPath(part, color, style = stroke)
    if (t > 0.82f) {
        val k = ((t - 0.82f) / 0.18f).coerceIn(0f, 1f)
        val angle = atan2(end.y - ctrl.y, end.x - ctrl.x)
        val head = 11f * density * k
        val spread = 0.5f
        val a1 = angle + Math.PI.toFloat() - spread
        val a2 = angle + Math.PI.toFloat() + spread
        drawLine(color, end, Offset(end.x + cos(a1) * head, end.y + sin(a1) * head), strokeWidth = 2.6f * density, cap = StrokeCap.Round)
        drawLine(color, end, Offset(end.x + cos(a2) * head, end.y + sin(a2) * head), strokeWidth = 2.6f * density, cap = StrokeCap.Round)
    }
}

@Composable
private fun TourCard(
    step: TourStep,
    index: Int,
    total: Int,
    progress: () -> Float,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sx = LocalSx.current
    val context = LocalContext.current
    val shape = RoundedCornerShape(26.dp)
    val last = index == total - 1
    Column(
        modifier
            .shadow(20.dp, shape, ambientColor = Color(0x55000000), spotColor = Color(0x66000000))
            .clip(shape)
            .background(cardColor(sx))
            .border(1.dp, if (sx.light) Color.White.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.08f), shape)
            .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SText(step.title, size = 19.sp, weight = FontWeight.Bold, color = sx.text, maxLines = 2, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(10.dp))
            SText("${index + 1}/$total", size = 14.sp, weight = FontWeight.SemiBold, color = sx.textDim, ltr = true)
        }
        Spacer(Modifier.height(8.dp))
        SText(step.body, size = 14.5.sp, color = sx.textDim, maxLines = 6)
        if (step.channel) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF2AABEE).copy(alpha = 0.14f))
                    .sxClick { openTelegramChannel(context) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The paper plane always points right, like the Telegram logo.
                androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Icon(Icons.AutoMirrored.Outlined.Send, null, tint = Color(0xFF2AABEE), modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                SText("عضویت در کانال", size = 14.sp, weight = FontWeight.Bold, color = sx.text)
                Spacer(Modifier.width(8.dp))
                SText(SIMORGH_TELEGRAM_HANDLE, size = 13.sp, color = sx.textDim, ltr = true, latin = true)
            }
        }
        Spacer(Modifier.height(16.dp))
        // Progress: thin track with the accent part growing step by step.
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(sx.stroke.copy(alpha = 0.9f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(progress().coerceIn(0.02f, 1f)).clip(RoundedCornerShape(50)).background(sx.accent))
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (index > 0) {
                TextAction("قبلی", sx.textDim, onBack)
            }
            Spacer(Modifier.weight(1f))
            if (!last) TextAction("رد کردن آموزش", sx.accent, onSkip)
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(sx.accent)
                    .sxClick(onNext)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                SText(if (last) "شروع" else "بعدی", size = 15.sp, weight = FontWeight.Bold, color = sx.onAccent)
            }
        }
    }
}

@Composable
private fun TextAction(text: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(14.dp)).sxClick(onClick).padding(horizontal = 12.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        SText(text, size = 14.5.sp, weight = FontWeight.SemiBold, color = color)
    }
}

private fun cardColor(sx: SxColors): Color =
    if (sx.light) lerp(sx.surface, Color.White, 0.6f) else lerp(sx.surfaceHigh, sx.surface, 0.35f)
