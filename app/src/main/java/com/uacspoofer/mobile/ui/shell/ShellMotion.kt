package com.uacspoofer.mobile.ui.shell

import android.os.SystemClock
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
