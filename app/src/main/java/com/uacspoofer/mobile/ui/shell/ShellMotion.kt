package com.uacspoofer.mobile.ui.shell

import android.os.SystemClock
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.unit.sp
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * Blackdey's motion system. Three levels (AnimLevel): FULL, REDUCED ("low": one short fade or
 * settle, nothing that loops) and OFF (instant). OFF is forced by the system "remove animations"
 * switch and by the ultra power mode; the saver mode caps FULL at REDUCED (SimorghShellTheme).
 *
 * Every effect animates only transform and alpha (graphicsLayer) or draws in a Canvas, so a frame
 * never re-measures or re-lays out. Anything that loops runs only while [LocalMotionActive] is true
 * (the app is in front and the screen is on); it stops the moment the app goes to the background.
 *
 * Three styles, one per kind of surface:
 * - calm: the power button (soft glow, breathing while connecting, a confident settle on connect)
 * - geographic: the map flies to the new country (zooms out a little, pans, settles in)
 * - springy: chips, toggles, tabs, sheets and list items answer touch with a small spring
 */
object Motion {
    /** Entrances: quick start, long soft landing. */
    val Emphasized: Easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val EmphasizedDecel: Easing = CubicBezierEasing(0.20f, 0f, 0f, 1f)
    /** Breathing loops: symmetric, no visible turn-around. */
    val Breath: Easing = CubicBezierEasing(0.45f, 0.05f, 0.55f, 0.95f)
    /** The "connected" wave. */
    val Settle: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    /** Map camera. */
    val Camera: Easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

    /** Messenger-like pop: one small overshoot, settles in ~300 ms. */
    fun <T> bouncy(): SpringSpec<T> = spring(dampingRatio = 0.55f, stiffness = 520f)
    /** Snappy follow (indicators, sheets): almost no overshoot. */
    fun <T> snappy(): SpringSpec<T> = spring(dampingRatio = 0.78f, stiffness = 620f)
    /** Calm, confident settle (power button). */
    fun <T> confident(): SpringSpec<T> = spring(dampingRatio = 0.72f, stiffness = 260f)
}

/** True while looping motion may run: app in front (lifecycle STARTED) and the screen on. */
val LocalMotionActive = compositionLocalOf { true }

/**
 * A 0..1 loop for [periodMs] that runs only when [enabled], the level is FULL and the app is in
 * front; otherwise a constant [rest]. The value is a State: read it in a draw or layer lambda.
 */
@Composable
fun rememberMotionLoop(
    enabled: Boolean,
    periodMs: Int,
    easing: Easing = LinearEasing,
    reverse: Boolean = false,
    rest: Float = 0f,
    label: String = "loop",
): State<Float> {
    val sx = LocalSx.current
    val run = enabled && sx.anim == AnimLevel.FULL && LocalMotionActive.current
    return if (run) {
        rememberInfiniteTransition(label = label).animateFloat(
            0f, 1f,
            infiniteRepeatable(tween(periodMs, easing = easing), if (reverse) RepeatMode.Reverse else RepeatMode.Restart),
            label = label,
        )
    } else {
        remember(rest) { mutableStateOf(rest) }
    }
}

/** When a screen first appeared; items composed later (scrolled into view) do not animate in. */
@Stable
class EnterClock internal constructor(private val start: Long) {
    fun fresh(): Boolean = SystemClock.uptimeMillis() - start < FRESH_MS

    private companion object {
        const val FRESH_MS = 450L
    }
}

@Composable
fun rememberEnterClock(): EnterClock = remember { EnterClock(SystemClock.uptimeMillis()) }

/**
 * List / card entrance. FULL: each item fades in and springs up 16 dp from 96 % size, one after
 * the other ([index] x 45 ms, capped at 8). REDUCED: a 180 ms fade only. OFF: nothing.
 * Decided once per item, so a recomposition never restarts or cuts it; layer-only.
 */
@Composable
fun Modifier.enterStagger(index: Int, clock: EnterClock): Modifier {
    val sx = LocalSx.current
    val animate = remember { sx.anim != AnimLevel.OFF && clock.fresh() }
    if (!animate) return this
    val full = sx.anim == AnimLevel.FULL
    val fade = remember { Animatable(0f) }
    val rise = remember { Animatable(if (full) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (full) delay(index.coerceIn(0, 8) * 45L)
        launch { fade.animateTo(1f, tween(if (full) 220 else 180, easing = Motion.EmphasizedDecel)) }
        if (full) rise.animateTo(0f, spring(dampingRatio = 0.68f, stiffness = 380f))
    }
    return this.graphicsLayer {
        alpha = fade.value
        val r = rise.value
        if (r != 0f) {
            translationY = r * 16.dp.toPx()
            val s = 1f - 0.04f * r
            scaleX = s
            scaleY = s
        }
    }
}

/**
 * Springy answer to a selection change (chips, toggles, tab icons): when [selected] turns true the
 * element dips to 90 % and pops back with one small overshoot. FULL only; nothing while idle.
 */
@Composable
fun Modifier.selectPop(selected: Boolean): Modifier {
    val sx = LocalSx.current
    if (sx.anim != AnimLevel.FULL) return this
    val scale = remember { Animatable(1f) }
    val last = remember { booleanArrayOf(selected) }
    LaunchedEffect(selected) {
        val was = last[0]
        last[0] = selected
        if (selected && !was) {
            scale.snapTo(0.9f)
            scale.animateTo(1f, Motion.bouncy())
        }
    }
    return this.graphicsLayer {
        val s = scale.value
        scaleX = s
        scaleY = s
    }
}

/**
 * Sheet content: slides up 28 dp on a snappy spring and fades in when the sheet opens (FULL);
 * a short fade with REDUCED; nothing with OFF.
 */
@Composable
fun Modifier.sheetEnter(): Modifier {
    val sx = LocalSx.current
    if (sx.anim == AnimLevel.OFF) return this
    val full = sx.anim == AnimLevel.FULL
    val fade = remember { Animatable(0f) }
    val rise = remember { Animatable(if (full) 1f else 0f) }
    LaunchedEffect(Unit) {
        launch { fade.animateTo(1f, tween(if (full) 200 else 160)) }
        if (full) rise.animateTo(0f, Motion.snappy())
    }
    return this.graphicsLayer {
        alpha = fade.value
        translationY = rise.value * 28.dp.toPx()
    }
}

/** Eased 0..1 progress of a segment [startMs, startMs + durMs] of a timeline at [tMs]. */
fun motionSeg(tMs: Float, startMs: Float, durMs: Float, easing: Easing = LinearEasing): Float =
    easing.transform(((tMs - startMs) / durMs).coerceIn(0f, 1f))

/**
 * Status label swap: the old text fades out moving up a little (100 ms), the new one fades in
 * rising from below (120 ms). REDUCED: cross-fade; OFF: instant.
 */
fun statusSwap(anim: AnimLevel): ContentTransform = when (anim) {
    AnimLevel.OFF -> EnterTransition.None togetherWith ExitTransition.None
    AnimLevel.REDUCED -> fadeIn(tween(140)) togetherWith fadeOut(tween(100))
    AnimLevel.FULL ->
        (fadeIn(tween(120, delayMillis = 100, easing = FastOutSlowInEasing)) +
            slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it / 10 }) togetherWith
            (fadeOut(tween(100)) + slideOutVertically(tween(100)) { -it / 10 })
}

// ---------------------------------------------------------------------------------------------
// p13: motion for every screen. Same rules as above: levels, layer/Canvas only, loops only while
// [LocalMotionActive].
// ---------------------------------------------------------------------------------------------

/**
 * Page push / pop over the tabs. FULL: the new page slides in a quarter of the width from the
 * side it is "ahead" on (the end side: left in Persian, right in English) and fades in; back
 * reverses it. REDUCED: a short cross-fade. OFF: instant.
 */
fun pageTransition(anim: AnimLevel, forward: Boolean, rtl: Boolean): ContentTransform {
    if (anim == AnimLevel.OFF) return EnterTransition.None togetherWith ExitTransition.None
    if (anim == AnimLevel.REDUCED) return fadeIn(tween(150)) togetherWith fadeOut(tween(110))
    // +1 = the page enters from the right edge (LTR forward), mirrored for RTL.
    val sign = if (rtl) -1 else 1
    return if (forward) {
        (androidx.compose.animation.slideInHorizontally(tween(260, easing = Motion.EmphasizedDecel)) { sign * it / 4 } +
            fadeIn(tween(200, easing = Motion.EmphasizedDecel))) togetherWith fadeOut(tween(120))
    } else {
        fadeIn(tween(140)) togetherWith
            (androidx.compose.animation.slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { sign * it / 4 } + fadeOut(tween(200)))
    }
}

/**
 * Reveal for expandable parts and inline notices: the content fades in and drops 8 dp into place
 * (a placement offset, no size animation; the space opens at once). REDUCED: fade; OFF: instant.
 */
fun revealIn(anim: AnimLevel): EnterTransition = when (anim) {
    AnimLevel.OFF -> EnterTransition.None
    AnimLevel.REDUCED -> fadeIn(tween(140))
    AnimLevel.FULL -> fadeIn(tween(200, easing = Motion.EmphasizedDecel)) +
        slideInVertically(spring(dampingRatio = 0.8f, stiffness = 520f)) { -it.coerceAtMost(REVEAL_PX_CAP) / 6 }
}

fun revealOut(anim: AnimLevel): ExitTransition = when (anim) {
    AnimLevel.OFF -> ExitTransition.None
    else -> fadeOut(tween(if (anim == AnimLevel.FULL) 120 else 100))
}

private const val REVEAL_PX_CAP = 96

/** Toast / snackbar: rises 24 dp from the bottom with a soft spring and fades; sinks on exit. */
fun toastIn(anim: AnimLevel): EnterTransition = when (anim) {
    AnimLevel.OFF -> EnterTransition.None
    AnimLevel.REDUCED -> fadeIn(tween(140))
    AnimLevel.FULL -> fadeIn(tween(160)) + slideInVertically(spring(dampingRatio = 0.7f, stiffness = 480f)) { it / 2 } +
        androidx.compose.animation.scaleIn(spring(dampingRatio = 0.7f, stiffness = 480f), initialScale = 0.92f)
}

fun toastOut(anim: AnimLevel): ExitTransition = when (anim) {
    AnimLevel.OFF -> ExitTransition.None
    AnimLevel.REDUCED -> fadeOut(tween(120))
    AnimLevel.FULL -> fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 3 }
}

/** [AnimatedVisibility] for expandable content with [revealIn] / [revealOut]. */
@Composable
fun SxReveal(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val sx = LocalSx.current
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = revealIn(sx.anim),
        exit = revealOut(sx.anim),
    ) { content() }
}

/** A short message pill near the bottom of a screen, with [toastIn] / [toastOut]. */
@Composable
fun SxToast(visible: Boolean, text: String, modifier: Modifier = Modifier) {
    val sx = LocalSx.current
    androidx.compose.animation.AnimatedVisibility(visible, modifier = modifier, enter = toastIn(sx.anim), exit = toastOut(sx.anim)) {
        androidx.compose.foundation.layout.Box(
            Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                .background(sx.text)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) { SText(text, size = 13.sp, color = sx.bgTop, maxLines = 3) }
    }
}


/** Chevron / arrow that turns when a section opens (rotation on the layer). */
@Composable
fun Modifier.turnWith(open: Boolean, degrees: Float = 180f): Modifier {
    val sx = LocalSx.current
    val r by androidx.compose.animation.core.animateFloatAsState(
        if (open) degrees else 0f,
        if (sx.anim == AnimLevel.OFF) androidx.compose.animation.core.snap() else if (sx.anim == AnimLevel.FULL) Motion.snappy() else tween(140),
        label = "turn",
    )
    return this.graphicsLayer { rotationZ = r }
}

/**
 * Number count-up: the shown value eases from the last value (0 the first time) to [target].
 * FULL 700 ms, REDUCED 250 ms, OFF none. Read the State where the text is built.
 */
@Composable
fun rememberCountUp(target: Double, fromZero: Boolean = true, animateChanges: Boolean = true): State<Float> {
    val sx = LocalSx.current
    val start = if (fromZero && sx.anim != AnimLevel.OFF) 0f else target.toFloat()
    val value = remember { Animatable(start) }
    // With animateChanges = false only the first show counts up; later changes (a live counter
    // that ticks every second) snap, so nothing animates continuously.
    val counted = remember { booleanArrayOf(false) }
    LaunchedEffect(target, sx.anim) {
        if (counted[0] && !animateChanges) { value.snapTo(target.toFloat()); return@LaunchedEffect }
        counted[0] = true
        when (sx.anim) {
            AnimLevel.OFF -> value.snapTo(target.toFloat())
            AnimLevel.REDUCED -> value.animateTo(target.toFloat(), tween(250, easing = FastOutSlowInEasing))
            AnimLevel.FULL -> value.animateTo(target.toFloat(), tween(700, easing = Motion.EmphasizedDecel))
        }
    }
    return value.asState()
}

/**
 * Success / error micro-feedback. Each time [event] changes (a counter or id; null = none), the
 * element answers once: success = a small pop (96 % -> 104 % -> 100 %), error = a short mirrored
 * shake (6 dp, three decaying swings). FULL only; REDUCED gives the success pop as a tiny settle
 * and no shake; OFF nothing.
 */
@Composable
fun Modifier.feedback(event: Any?, success: Boolean): Modifier {
    val sx = LocalSx.current
    if (sx.anim == AnimLevel.OFF) return this
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val scale = remember { Animatable(1f) }
    val shake = remember { Animatable(0f) }
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(event) {
        if (first[0]) { first[0] = false; return@LaunchedEffect }
        if (event == null) return@LaunchedEffect
        if (success) {
            scale.snapTo(if (sx.anim == AnimLevel.FULL) 0.96f else 0.98f)
            scale.animateTo(1f, if (sx.anim == AnimLevel.FULL) Motion.bouncy() else tween(160))
        } else if (sx.anim == AnimLevel.FULL) {
            shake.snapTo(0f)
            shake.animateTo(1f, tween(360, easing = LinearEasing))
            shake.snapTo(0f)
        }
    }
    return this.graphicsLayer {
        val s = scale.value
        scaleX = s; scaleY = s
        val p = shake.value
        if (p > 0f && p < 1f) {
            val swing = kotlin.math.sin(p * 6f * kotlin.math.PI.toFloat()) * (1f - p) * 6.dp.toPx()
            translationX = if (rtl) -swing else swing
        }
    }
}

/**
 * Skeleton placeholder while content loads. FULL: a soft light band sweeps across (Canvas, only
 * while the app is in front; the sweep follows the reading direction). REDUCED / OFF: a still
 * block. Use while the real content is not there yet.
 */
@Composable
fun Modifier.shimmer(visible: Boolean = true): Modifier {
    if (!visible) return this
    val sx = LocalSx.current
    val base = sx.surfaceHigh
    val band = if (sx.light) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.55f) else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.07f)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val loop = rememberMotionLoop(enabled = true, periodMs = 1300, easing = LinearEasing, rest = -1f, label = "shimmer")
    return this.drawWithCache {
        onDrawBehind {
            drawRect(base)
            val p = loop.value
            if (p >= 0f) {
                val w = size.width
                val bw = w * 0.45f
                val x0 = -bw + (w + bw) * (if (rtl) 1f - p else p)
                drawRect(
                    androidx.compose.ui.graphics.Brush.horizontalGradient(
                        listOf(androidx.compose.ui.graphics.Color.Transparent, band, androidx.compose.ui.graphics.Color.Transparent),
                        startX = x0, endX = x0 + bw,
                    ),
                )
            }
        }
    }
}

/** A rounded skeleton line / block (see [shimmer]). */
@Composable
fun SkeletonBlock(modifier: Modifier, radius: androidx.compose.ui.unit.Dp = 8.dp) {
    androidx.compose.foundation.layout.Box(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(radius)).shimmer())
}

/** Skeleton of a list row (icon, two lines, a pill) shown while a list loads. */
@Composable
fun SkeletonRow(modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Row(
        modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        SkeletonBlock(Modifier.size(38.dp), 12.dp)
        androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            SkeletonBlock(Modifier.fillMaxWidth(0.55f).height(12.dp), 6.dp)
            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
            SkeletonBlock(Modifier.fillMaxWidth(0.8f).height(10.dp), 5.dp)
        }
        androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
        SkeletonBlock(Modifier.size(width = 52.dp, height = 24.dp), 10.dp)
    }
}

/**
 * Radio for single choice (engine list in design 1, option rows): the ring takes the accent and
 * the dot springs in from nothing with one small overshoot (FULL), fades in (REDUCED), snaps (OFF).
 */
@Composable
fun SxRadio(selected: Boolean, modifier: Modifier = Modifier) {
    val sx = LocalSx.current
    val dot by androidx.compose.animation.core.animateFloatAsState(
        if (selected) 1f else 0f,
        when (sx.anim) {
            AnimLevel.OFF -> androidx.compose.animation.core.snap()
            AnimLevel.REDUCED -> tween(140)
            AnimLevel.FULL -> spring(dampingRatio = 0.5f, stiffness = 700f)
        },
        label = "radio",
    )
    val ring = sx.accent
    val off = sx.textFaint
    androidx.compose.foundation.layout.Box(
        modifier.size(22.dp).drawBehind {
            val k = dot.coerceIn(0f, 1f)
            val stroke = 2.dp.toPx()
            drawCircle(androidx.compose.ui.graphics.lerp(off, ring, k), radius = size.minDimension / 2f - stroke / 2f, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
            if (dot > 0.01f) drawCircle(ring, radius = 5.5.dp.toPx() * dot)
        },
    )
}

/**
 * Lazy list wrapper that gives every item [enterStagger] in the order it is declared, so a page
 * cascades in when it opens. Items composed later (scrolled into view) appear without motion.
 * Sticky headers are left alone.
 */
private class StaggerLazyScope(private val base: LazyListScope, private val clock: EnterClock) : LazyListScope {
    private var next = 0

    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
        val index = next++
        val c = clock
        base.item(key, contentType) {
            androidx.compose.foundation.layout.Box(Modifier.enterStagger(index, c)) { content() }
        }
    }

    override fun items(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: (index: Int) -> Any?,
        itemContent: @Composable LazyItemScope.(index: Int) -> Unit,
    ) {
        val first = next
        next += count
        val c = clock
        base.items(count, key, contentType) { i ->
            androidx.compose.foundation.layout.Box(Modifier.enterStagger(first + i, c)) { itemContent(i) }
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    override fun stickyHeader(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) =
        base.stickyHeader(key, contentType, content)
}

/** Runs [content] so each item it declares cascades in (see [StaggerLazyScope]). */
fun LazyListScope.staggered(clock: EnterClock, content: LazyListScope.() -> Unit) {
    StaggerLazyScope(this, clock).content()
}

/**
 * Idle "breath" for the power button: a very slow 0..1..0 loop (4.2 s a cycle). FULL only, and
 * only while the app is in front with the screen on; constant 0 otherwise.
 */
@Composable
fun rememberIdleBreath(idle: Boolean): State<Float> =
    rememberMotionLoop(enabled = idle, periodMs = 2100, easing = Motion.Breath, reverse = true, label = "power-idle")

/** A badge or mark that appears: grows from 40 % with one small overshoot (FULL), fades (REDUCED). */
@Composable
fun Modifier.popIn(): Modifier {
    val sx = LocalSx.current
    if (sx.anim == AnimLevel.OFF) return this
    val full = sx.anim == AnimLevel.FULL
    val k = remember { Animatable(0f) }
    LaunchedEffect(Unit) { k.animateTo(1f, if (full) Motion.bouncy() else tween(140)) }
    return this.graphicsLayer {
        val v = k.value
        alpha = v.coerceIn(0f, 1f)
        if (full) { val s = 0.4f + 0.6f * v; scaleX = s; scaleY = s }
    }
}

/**
 * Selected card outline (design 2 tiles): a light accent wash and a 1.5 dp accent ring fade in
 * over the card when it becomes selected. Drawn on the card's own layer; no relayout.
 */
@Composable
fun Modifier.selectionRing(selected: Boolean, color: androidx.compose.ui.graphics.Color, shape: androidx.compose.ui.graphics.Shape): Modifier {
    val sx = LocalSx.current
    val k by androidx.compose.animation.core.animateFloatAsState(
        if (selected) 1f else 0f,
        if (sx.anim == AnimLevel.OFF) androidx.compose.animation.core.snap() else tween(if (sx.anim == AnimLevel.FULL) 240 else 140),
        label = "ring",
    )
    return this.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val stroke = 1.5.dp.toPx()
        onDrawBehind {
            if (k > 0.01f) {
                drawOutline(outline, color.copy(alpha = 0.08f * k))
                drawOutline(outline, color.copy(alpha = 0.5f * k), style = androidx.compose.ui.graphics.drawscope.Stroke(stroke * 2f))
            }
        }
    }
}
