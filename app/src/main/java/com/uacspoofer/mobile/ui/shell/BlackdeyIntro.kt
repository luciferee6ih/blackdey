package com.uacspoofer.mobile.ui.shell

import android.app.ActivityManager
import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The splash's timeline ("globe + shield ring", 5 s): the intro of 2.2 s, then the globe keeps
 * turning slowly, the ring breathes and the glow behind the mark pulses until 4.6 s, then
 * everything fades out by 5.0 s. Lengths are fractions of the screen width (designed at 1080 px).
 * Pure: SplashTimelineTest checks it.
 */
internal object SplashTimeline {
    const val INTRO_MS = 2200f
    const val HOLD_END_MS = 4600f
    const val TOTAL_MS = 5000f
    /** Low / off: the final frame fades in and out, nothing moves. */
    const val REDUCED_MS = 700f

    /** The intro is the 0.95 s design stretched to [INTRO_MS]. */
    private const val DESIGN_INTRO_MS = 949f

    private val Emphasized: Easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    private val EmphDecel: Easing = CubicBezierEasing(0.20f, 0f, 0f, 1f)

    @Immutable
    data class Frame(
        val globeAlpha: Float,
        val globeScale: Float,
        /** Globe turn, radians. */
        val globePhase: Float,
        /** Ring sweep, degrees from 12 o'clock, clockwise. */
        val ringSweep: Float,
        val ringAlpha: Float,
        val markScale: Float,
        /** Vertical offset of the mark, fraction of the width (negative = up). */
        val markLift: Float,
        val markAlpha: Float,
        val glowAlpha: Float,
        val wordAlpha: Float,
        /** Vertical offset of the wordmark, fraction of the width. */
        val wordLift: Float,
        /** Whole-screen fade-out 0..1. */
        val exit: Float,
    )

    private fun seg(t: Float, start: Float, dur: Float, easing: Easing): Float = motionSeg(t, start, dur, easing)
    private fun lerp(a: Float, b: Float, u: Float) = a + (b - a) * u

    fun frame(tMs: Float): Frame {
        val t = tMs.coerceIn(0f, TOTAL_MS)
        val tb = min(t, INTRO_MS) * DESIGN_INTRO_MS / INTRO_MS
        val hold = t >= INTRO_MS
        val holdS = (t - INTRO_MS) / 1000f
        val gw = seg(tb, 0f, 500f, LinearOutSlowInEasing) * (1f - 0.4f * seg(tb, 600f, 400f, FastOutSlowInEasing))
        val breathe = if (hold) 0.12f * sin(holdS * 2f * PI.toFloat() / 1.6f) else 0f
        val pulse = if (hold) 0.10f * (0.5f - 0.5f * cos(holdS * 2f * PI.toFloat() / 1.6f)) else 0f
        val u = seg(tb, 180f, 620f, Emphasized)
        val ua = seg(tb, 180f, 380f, LinearOutSlowInEasing)
        val w = seg(tb, 520f, 400f, LinearOutSlowInEasing)
        return Frame(
            globeAlpha = gw * 0.55f,
            globeScale = lerp(0.94f, 1f, seg(tb, 0f, 800f, EmphDecel)),
            globePhase = 0.6f + t / 1000f * 0.45f,
            ringSweep = seg(tb, 60f, 640f, FastOutSlowInEasing) * 360f,
            ringAlpha = (1f - 0.45f * seg(tb, 720f, 250f, FastOutSlowInEasing) + breathe).coerceIn(0f, 1f),
            markScale = lerp(1.14f, 1f, u),
            markLift = lerp(-30f, 0f, u) / 1080f,
            markAlpha = ua,
            glowAlpha = min(1f, 0.35f * ua * (1f - 0.3f * seg(tb, 700f, 300f, FastOutSlowInEasing)) + pulse),
            wordAlpha = w,
            wordLift = lerp(20f, 0f, w) / 1080f,
            exit = seg(t, HOLD_END_MS, TOTAL_MS - HOLD_END_MS, FastOutLinearInEasing),
        )
    }

    /** Low / off: the settled frame, faded in (150 ms) and out (last 250 ms). */
    fun reduced(tMs: Float): Frame {
        val settled = frame(INTRO_MS)
        val t = tMs.coerceIn(0f, REDUCED_MS)
        val fadeIn = (t / 150f).coerceIn(0f, 1f)
        val fadeOut = ((t - (REDUCED_MS - 250f)) / 250f).coerceIn(0f, 1f)
        return settled.copy(exit = 1f - fadeIn * (1f - fadeOut))
    }
}

private val SplashBg = Color(0xFF0B0F14)
private val SplashLift = Color(0xFF141A22)
private val Crimson = Color(0xFFD92B3A)
private val CrimsonDeep = Color(0xFF9E1B26)
private val CrimsonHead = Color(0xFFF05A64)
private val GlobeLine = Color(0xFFAABED7)

/**
 * Start animation: globe + shield ring around the chosen logo (the tulip by default, or the
 * splash logo picked in Personalize, drawn in the centre), the wordmark under the ring.
 * Full: 5 s ([SplashTimeline]); tap anywhere to skip. Low / off, a low-RAM phone, or the app going
 * to the background: a short static fade (or an immediate end). Draw-phase only: one progress
 * value read in the draw lambda, no recomposition per frame.
 * [frozenAtMs] draws one moment and never ends (screenshots).
 */
@Composable
fun BlackdeyIntro(onDone: () -> Unit, frozenAtMs: Float? = null) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val prefs by remember(context) { ShellPrefsStore.get(context) }.prefsFlow.collectAsStateWithLifecycle()
    val customLogo by LogoStore.image.collectAsStateWithLifecycle()
    LaunchedEffect(prefs.logo) {
        if (prefs.logo == LogoChoice.CUSTOM) LogoStore.ensureLoaded(context)
    }
    val chosenIcon = prefs.logo.iconFor(prefs.appIcon)
    val custom = if (prefs.logo == LogoChoice.CUSTOM) customLogo else null
    // The tulip is drawn as the bare mark (no launcher-icon tile), like the approved splash.
    val tulip = custom == null && chosenIcon == AppIcon.DEFAULT
    val iconArt = rememberAppIconBitmap(chosenIcon, 288)
    val logoImage = custom ?: iconArt
    val mark: ImageBitmap? = remember(context) {
        runCatching { ImageBitmap.imageResource(context.resources, R.drawable.brand_splash_mark) }.getOrNull()
    }

    val lowRam = remember(context) { isLowRamDevice(context) }
    // A frozen moment (screenshots) always shows the full timeline.
    val reduced = frozenAtMs == null && (sx.anim != AnimLevel.FULL || lowRam)
    val active = LocalMotionActive.current

    val clock = remember { Animatable(frozenAtMs ?: 0f) }
    val finished = remember { booleanArrayOf(false) }
    fun finishOnce() {
        if (frozenAtMs != null) return
        if (!finished[0]) {
            finished[0] = true
            onDone()
        }
    }
    // Leaving the app during the splash ends it: nothing keeps drawing in the background.
    LaunchedEffect(active) { if (!active && frozenAtMs == null) finishOnce() }
    LaunchedEffect(reduced) {
        if (frozenAtMs != null) return@LaunchedEffect
        val total = if (reduced) SplashTimeline.REDUCED_MS else SplashTimeline.TOTAL_MS
        clock.animateTo(total, tween(total.toInt(), easing = LinearEasing))
        finishOnce()
    }

    val measurer = rememberTextMeasurer()
    val latin = remember { measurer.measure("Blackdey", TextStyle(fontFamily = FontFamily.Default, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp, color = Color(0xFFF5F7FA))) }
    val persian = remember { measurer.measure("بلک دی", TextStyle(fontFamily = Vazir, fontSize = 19.sp, fontWeight = FontWeight.Medium, color = Crimson)) }

    Box(
        Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { finishOnce() }
            .drawWithCache {
                val w = size.width
                val h = size.height
                val cx = w / 2f
                val cy = h * 0.4417f
                val ringR = w * 0.435f
                val ringC = Offset(cx, cy + w * 20f / 1080f)
                val bg = Brush.radialGradient(listOf(SplashLift, SplashBg), center = Offset(cx, cy), radius = max(w, h) * 0.75f)
                val line = max(1f, w * 2f / 1080f)
                val ringStroke = w * 7f / 1080f
                val glowR = w * 0.40f
                val glowBrush = Brush.radialGradient(
                    0f to Crimson.copy(alpha = 0.85f), 0.45f to Crimson.copy(alpha = 0.35f), 1f to Color.Transparent,
                    center = Offset(cx, cy), radius = glowR,
                )
                val markSide = w * 0.74f
                val logoR = w * 0.25f
                val wordTop = max(h * 0.70f, ringC.y + ringR + 36.dp.toPx())
                onDrawBehind {
                    val t = clock.value
                    val f = if (reduced) SplashTimeline.reduced(t) else SplashTimeline.frame(t)
                    val screen = 1f - f.exit
                    if (screen <= 0.001f) return@onDrawBehind
                    drawRect(bg, alpha = screen)
                    // Globe: meridians turn (only their width changes), three parallels, outline.
                    if (f.globeAlpha > 0.005f) {
                        val r = ringR * f.globeScale
                        val ga = f.globeAlpha * screen
                        for (k in 0 until 4) {
                            val rx = abs(cos(f.globePhase + k * PI.toFloat() / 4f)) * r
                            if (rx > 2f) {
                                drawOval(GlobeLine.copy(alpha = ga * 55f / 255f), Offset(ringC.x - rx, ringC.y - r), Size(rx * 2f, r * 2f), style = Stroke(line))
                            }
                        }
                        for (lat in floatArrayOf(-0.5f, 0f, 0.5f)) {
                            val yy = ringC.y + lat * r
                            val hw = sqrt(1f - lat * lat) * r
                            val hh = hw * 0.12f
                            drawOval(GlobeLine.copy(alpha = ga * 45f / 255f), Offset(ringC.x - hw, yy - hh), Size(hw * 2f, hh * 2f), style = Stroke(line))
                        }
                        drawCircle(GlobeLine.copy(alpha = ga * 80f / 255f), r, ringC, style = Stroke(line))
                    }
                    // Shield ring: sweeps in clockwise from 12 o'clock, dim tail, bright head.
                    if (f.ringSweep > 1f) {
                        // Tail-to-head gradient along the drawn part only.
                        val ringBrush = Brush.sweepGradient(
                            0f to CrimsonDeep.copy(alpha = 0.15f),
                            (f.ringSweep / 360f).coerceIn(0.01f, 1f) to CrimsonHead,
                            center = ringC,
                        )
                        rotate(-90f, ringC) {
                            drawArc(
                                ringBrush, 0f, f.ringSweep, false,
                                topLeft = Offset(ringC.x - ringR, ringC.y - ringR), size = Size(ringR * 2f, ringR * 2f),
                                alpha = f.ringAlpha * screen,
                                style = Stroke(ringStroke, cap = StrokeCap.Round),
                            )
                        }
                    }
                    // Glow behind the mark (a soft disc stands in for the blurred silhouette, so it
                    // is drawn a little stronger to read as the same halo).
                    if (f.glowAlpha > 0.005f) {
                        val gs = f.markScale * 1.05f
                        drawCircle(glowBrush, glowR * gs, Offset(cx, cy), alpha = (f.glowAlpha * 1.9f * screen).coerceIn(0f, 1f))
                    }
                    // The chosen logo.
                    if (f.markAlpha > 0.005f) {
                        val my = cy + f.markLift * w
                        val a = f.markAlpha * screen
                        if (tulip && mark != null) {
                            val side = markSide * f.markScale
                            drawImage(
                                mark,
                                dstOffset = IntOffset((cx - side / 2f).toInt(), (my - side / 2f).toInt()),
                                dstSize = IntSize(side.toInt().coerceAtLeast(1), side.toInt().coerceAtLeast(1)),
                                alpha = a,
                            )
                        } else {
                            drawChosenLogo(logoImage, Offset(cx, my), logoR * f.markScale, sx.accent, sx.onAccent, alpha = a)
                        }
                    }
                    // Wordmark under the ring.
                    if (f.wordAlpha > 0.005f) {
                        val dy = f.wordLift * w
                        val a = f.wordAlpha * screen
                        drawText(latin, topLeft = Offset(cx - latin.size.width / 2f, wordTop + dy), alpha = a)
                        drawText(persian, topLeft = Offset(cx - persian.size.width / 2f, wordTop + dy + latin.size.height + 2.dp.toPx()), alpha = a)
                    }
                }
            },
    )
}

internal fun DrawScope.drawChosenLogo(
    image: ImageBitmap?,
    center: Offset,
    radius: Float,
    accent: Color,
    onAccent: Color,
    alpha: Float = 1f,
) {
    if (image != null) {
        val oval = Path().apply { addOval(Rect(center.x - radius, center.y - radius, center.x + radius, center.y + radius)) }
        clipPath(oval) {
            val side = minOf(image.width, image.height)
            drawImage(
                image,
                srcOffset = IntOffset((image.width - side) / 2, (image.height - side) / 2),
                srcSize = IntSize(side, side),
                dstOffset = IntOffset((center.x - radius).toInt(), (center.y - radius).toInt()),
                dstSize = IntSize((radius * 2).toInt().coerceAtLeast(1), (radius * 2).toInt().coerceAtLeast(1)),
                alpha = alpha,
            )
        }
        return
    }
    // No artwork could be loaded: a plain shield in the accent colour.
    val u = radius * 0.78f
    val shield = Path().apply {
        moveTo(center.x, center.y - u * 1.05f)
        lineTo(center.x + u * 0.9f, center.y - u * 0.72f)
        cubicTo(center.x + u * 0.9f, center.y + u * 0.22f, center.x + u * 0.46f, center.y + u * 0.78f, center.x, center.y + u * 1.08f)
        cubicTo(center.x - u * 0.46f, center.y + u * 0.78f, center.x - u * 0.9f, center.y + u * 0.22f, center.x - u * 0.9f, center.y - u * 0.72f)
        close()
    }
    drawPath(shield, accent, alpha = alpha)
    val check = Path().apply {
        moveTo(center.x - u * 0.36f, center.y + u * 0.04f)
        lineTo(center.x - u * 0.08f, center.y + u * 0.34f)
        lineTo(center.x + u * 0.40f, center.y - u * 0.26f)
    }
    drawPath(check, onAccent, alpha = alpha, style = Stroke(width = u * 0.20f, cap = StrokeCap.Round))
}

private fun isLowRamDevice(context: Context): Boolean = runCatching {
    val am = context.getSystemService(ActivityManager::class.java)
    // Only real low-memory phones: the splash is a few vector strokes and one small bitmap.
    am?.isLowRamDevice == true || (am?.memoryClass ?: 256) < 128
}.getOrDefault(false)
