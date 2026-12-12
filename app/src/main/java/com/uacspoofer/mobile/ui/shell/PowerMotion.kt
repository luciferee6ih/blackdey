package com.uacspoofer.mobile.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.uacspoofer.mobile.core.ConnectionState
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.launch

/**
 * The calm, premium motion of the power button, shared by both designs.
 * - idle: a very subtle breath (the disc swells 1.5 % and a faint glow comes and goes, 4.2 s a
 *   cycle). FULL only and only while the app is in front with the screen on; still at REDUCED/OFF.
 * - connecting: the disc breathes (100 % -> 97 %) and a soft glow swells and fades behind it,
 *   1.6 s per breath (FULL only, and only while the app is in front).
 * - connected: one confident settle (the disc dips to 94 % and springs back without wobble) and a
 *   single wave that leaves the button; then a steady, still glow.
 * - failed: a gentle horizontal shake (three decaying swings, 6 dp, mirrored in RTL).
 * - disconnecting / disconnected: the glow fades out.
 * REDUCED keeps the colour change and a short settle; OFF snaps.
 */
@Stable
class PowerMotion internal constructor(
    internal val settle: Animatable<Float, AnimationVector1D>,
    internal val wave: Animatable<Float, AnimationVector1D>,
    internal val shake: Animatable<Float, AnimationVector1D>,
    internal val breath: State<Float>,
    internal val glow: State<Float>,
    private val rtl: Boolean,
    internal val idle: State<Float>,
) {
    /** Disc scale (settle x breath); read in a graphicsLayer. */
    fun scale(): Float = settle.value * (1f - 0.03f * breath.value) * (1f + IDLE_SCALE * idle.value)

    /** Horizontal offset in px of the failure shake. */
    fun shakeX(density: Float): Float {
        val p = shake.value
        if (p <= 0f || p >= 1f) return 0f
        val swing = sin(p * 3f * 2f * PI.toFloat()) * (1f - p) * 6f * density
        return if (rtl) -swing else swing
    }

    /** Glow strength 0..1 now (state level x breath). */
    fun glowAlpha(): Float = glow.value * (0.7f + 0.3f * breath.value) + IDLE_GLOW * idle.value

    fun glowScale(): Float = 1f + 0.10f * breath.value

    /** 0..1 progress of the connected wave; <0 when none. */
    fun waveProgress(): Float {
        val w = wave.value
        return if (w <= 0f || w >= 1f) -1f else w
    }

    internal companion object {
        const val IDLE_SCALE = 0.015f
        const val IDLE_GLOW = 0.16f
    }
}

@Composable
fun rememberPowerMotion(state: ConnectionState): PowerMotion {
    val sx = LocalSx.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val settle = remember { Animatable(1f) }
    val wave = remember { Animatable(0f) }
    val shake = remember { Animatable(0f) }
    val busy = state == ConnectionState.CONNECTING || state == ConnectionState.DISCONNECTING
    val breath = rememberMotionLoop(enabled = busy, periodMs = 800, easing = Motion.Breath, reverse = true, label = "power-breath")
    // Idle breath: FULL + app in front only (rememberMotionLoop), disconnected only.
    val idle = rememberIdleBreath(idle = state == ConnectionState.DISCONNECTED)
    val glowTarget = when (state) {
        ConnectionState.CONNECTED -> 0.55f
        ConnectionState.CONNECTING -> 0.45f
        ConnectionState.ERROR -> 0.30f
        ConnectionState.DISCONNECTING, ConnectionState.DISCONNECTED -> 0f
    }
    val glow = animateFloatAsState(
        glowTarget,
        if (sx.anim == AnimLevel.OFF) androidx.compose.animation.core.snap() else tween(350),
        label = "power-glow",
    )
    val last = remember { arrayOf(state) }
    LaunchedEffect(state) {
        val was = last[0]
        last[0] = state
        if (was == state || sx.anim == AnimLevel.OFF) return@LaunchedEffect
        val full = sx.anim == AnimLevel.FULL
        when (state) {
            ConnectionState.CONNECTED -> {
                launch {
                    settle.snapTo(if (full) 0.94f else 0.97f)
                    settle.animateTo(1f, if (full) Motion.confident() else tween(200))
                }
                if (full) {
                    wave.snapTo(0f)
                    wave.animateTo(1f, tween(560, easing = Motion.Settle))
                }
            }
            ConnectionState.ERROR -> if (was == ConnectionState.CONNECTING || was == ConnectionState.CONNECTED) {
                shake.snapTo(0f)
                shake.animateTo(1f, tween(if (full) 360 else 240, easing = LinearEasing))
                shake.snapTo(0f)
            }
            ConnectionState.DISCONNECTED -> if (was == ConnectionState.CONNECTED || was == ConnectionState.DISCONNECTING) {
                settle.snapTo(0.97f)
                settle.animateTo(1f, tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            }
            else -> Unit
        }
    }
    return remember(settle, wave, shake, breath, glow, rtl, idle) { PowerMotion(settle, wave, shake, breath, glow, rtl, idle) }
}

/**
 * Glow and connected wave behind a round button whose disc has radius [discRadiusFraction] of the
 * smaller side of this element. Draws outside its own bounds; put it on an unclipped parent.
 */
fun Modifier.powerAura(motion: PowerMotion, color: Color, discRadiusFraction: Float = 0.5f): Modifier = drawBehind {
    val r = size.minDimension * discRadiusFraction
    val c = Offset(size.width / 2f, size.height / 2f)
    val g = motion.glowAlpha()
    if (g > 0.01f) {
        val gr = r * 1.55f * motion.glowScale()
        drawCircle(
            Brush.radialGradient(
                0f to color.copy(alpha = 0.42f * g),
                0.62f to color.copy(alpha = 0.18f * g),
                1f to Color.Transparent,
                center = c, radius = gr,
            ),
            radius = gr, center = c,
        )
    }
    val w = motion.waveProgress()
    if (w >= 0f) {
        drawCircle(
            color.copy(alpha = 0.5f * (1f - w)),
            radius = r * (1f + 0.38f * w),
            center = c,
            style = Stroke(width = 3.dp.toPx() * (1f - w) + 1f),
        )
    }
}
