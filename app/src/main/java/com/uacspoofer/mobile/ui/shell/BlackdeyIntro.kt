package com.uacspoofer.mobile.ui.shell

import android.app.ActivityManager
import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.simorgh.PowerMode
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay

private data class Star(val xNorm: Float, val yNorm: Float, val depth: Int, val radiusPx: Float, val alpha: Float)

@Composable
fun BlackdeyIntro(onDone: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val prefs by remember(context) { ShellPrefsStore.get(context) }.prefsFlow.collectAsStateWithLifecycle()
    val customLogo by LogoStore.image.collectAsStateWithLifecycle()
    LaunchedEffect(prefs.logo) {
        if (prefs.logo == LogoChoice.CUSTOM) LogoStore.ensureLoaded(context)
    }

    val lowRam = remember(context) { isLowRamDevice(context) }
    val power = remember(context) { PowerMode.current(context) }
    val reduced = sx.anim == AnimLevel.OFF || power != PowerMode.BALANCED || lowRam

    val progress = remember { Animatable(0f) }
    val finished = remember { booleanArrayOf(false) }
    fun finishOnce() {
        if (!finished[0]) {
            finished[0] = true
            onDone()
        }
    }

    LaunchedEffect(reduced) {
        if (reduced) {
            progress.snapTo(0.75f)
            delay(400L)
            finishOnce()
        } else {
            progress.animateTo(1f, tween(durationMillis = 2800, easing = LinearEasing))
            finishOnce()
        }
    }

    val measurer = rememberTextMeasurer()
    val titleLayout = remember(sx.textScale) {
        measurer.measure(
            "بلک دی",
            style = TextStyle(fontFamily = Vazir, fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color(0xFFEEF3F4)),
        )
    }
    val subLayout = remember(sx.textScale) {
        measurer.measure(
            "اینترنت آزاد، اتصال امن",
            style = TextStyle(fontFamily = Vazir, fontSize = 14.sp, fontWeight = FontWeight.Normal, color = Color(0xFF9AABB2)),
        )
    }
    val stars = remember {
        val rng = Random(42)
        List(120) {
            Star(
                xNorm = rng.nextFloat(),
                yNorm = rng.nextFloat(),
                depth = rng.nextInt(1, 4),
                radiusPx = 1.0f + rng.nextFloat() * 1.8f,
                alpha = 0.35f + rng.nextFloat() * 0.65f,
            )
        }
    }
    val flameSeed = remember {
        val rng = Random(9)
        List(20) { floatArrayOf(rng.nextFloat(), (rng.nextFloat() - 0.5f) * 2f, 0.5f + rng.nextFloat() * 0.8f) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { finishOnce() }
            .drawWithCache {
                val w = size.width
                val h = size.height
                val cx = w * 0.5f
                val cy = h * 0.43f
                val logoDiameter = w * 0.36f
                val logoR = logoDiameter * 0.5f
                val spaceTop = lerp(sx.bgTop, Color(0xFF04070B), 0.88f)
                val spaceBot = lerp(sx.bgBottom, Color(0xFF0A1118), 0.92f)
                val bgBrush = Brush.verticalGradient(listOf(spaceTop, spaceBot))
                val targetY = (w * 0.578f).coerceAtLeast(150.dp.toPx())
                val targetR = (w * 0.29f).coerceIn(104.dp.toPx(), 132.dp.toPx()) * 0.5f
                val rocketRadius = logoR * 1.22f

                onDrawBehind {
                    val p = progress.value
                    val t = p * 2.8f
                    val exitK = if (reduced) 0f else easeInOut(seg(t, 2.2f, 2.8f))
                    val starFade = if (reduced) 0f else (1f - exitK)

                    drawRect(bgBrush, alpha = 1f - exitK)
                    if (exitK > 0f) drawRect(sx.bgTop.copy(alpha = exitK))

                    if (!reduced && starFade > 0.01f) {
                        val warp = seg(t, 0.05f, 0.6f) * (1f - seg(t, 1.3f, 2.0f))
                        stars.forEach { st ->
                            val speed = st.depth * 0.28f
                            val drift = (st.yNorm + t * speed * 0.14f) % 1f
                            val sxPos = st.xNorm * w
                            val syPos = drift * h
                            val col = Color.White.copy(alpha = st.alpha * starFade)
                            if (warp > 0.05f) {
                                val streak = (6f + st.depth * 9f) * warp
                                drawLine(col, Offset(sxPos, syPos - streak), Offset(sxPos, syPos), strokeWidth = st.radiusPx)
                            } else {
                                drawCircle(col, st.radiusPx, Offset(sxPos, syPos))
                            }
                        }
                    }

                    if (!reduced && t in 0.3f..1.55f) {
                        val rk = seg(t, 0.3f, 1.4f)
                        val trailFade = 1f - seg(t, 1.35f, 1.55f)
                        val samples = 28
                        val trail = Path()
                        var lastPos = Offset.Zero
                        var prevPos = Offset.Zero
                        for (i in 0..samples) {
                            val u = rk * (i.toFloat() / samples)
                            val pos = rocketPos(u, w, h, cx, cy, rocketRadius)
                            if (i == 0) trail.moveTo(pos.x, pos.y) else trail.lineTo(pos.x, pos.y)
                            if (i == samples - 1) prevPos = pos
                            if (i == samples) lastPos = pos
                        }
                        drawPath(
                            trail,
                            color = sx.accent.copy(alpha = 0.55f * trailFade),
                            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                        )
                        val angleDeg = Math.toDegrees(atan2((lastPos.y - prevPos.y).toDouble(), (lastPos.x - prevPos.x).toDouble())).toFloat() + 90f
                        val backAngle = Math.toRadians((angleDeg + 90f).toDouble())
                        flameSeed.forEach { f ->
                            val life = (f[0] + t * 4f) % 1f
                            val dist = life * 24.dp.toPx()
                            val spread = f[1] * 6.dp.toPx() * life
                            val fx = lastPos.x + cos(backAngle).toFloat() * dist - sin(backAngle).toFloat() * spread
                            val fy = lastPos.y + sin(backAngle).toFloat() * dist + cos(backAngle).toFloat() * spread
                            val fc = lerp(sx.accent, Color(0xFFFFB74D), life)
                            drawCircle(fc.copy(alpha = (1f - life) * 0.85f * trailFade), (3.5f * f[2] * (1f - life)).dp.toPx(), Offset(fx, fy))
                        }
                        drawRocketVector(lastPos, angleDeg, 14.dp.toPx(), Color.White.copy(alpha = trailFade), sx.accent.copy(alpha = trailFade))
                    }

                    val logoIn = if (reduced) 1f else seg(t, 1.2f, 1.7f)
                    if (logoIn > 0f) {
                        val pop = if (reduced) 1f else overshootScale(logoIn)
                        val curCenter = Offset(cx, cy + (targetY - cy) * exitK)
                        val curRadius = (logoR * pop) * (1f - exitK) + targetR * exitK
                        val logoAlpha = (1f - seg(exitK, 0.7f, 1f)).coerceIn(0f, 1f)

                        val ringAlpha = (0.38f * logoIn * (1f - exitK)).coerceIn(0f, 1f)
                        if (ringAlpha > 0.01f) {
                            drawCircle(
                                Brush.radialGradient(
                                    listOf(sx.accent.copy(alpha = ringAlpha), sx.accent.copy(alpha = 0f)),
                                    center = curCenter,
                                    radius = curRadius * 1.65f,
                                ),
                                radius = curRadius * 1.65f,
                                center = curCenter,
                            )
                            drawCircle(
                                sx.accent.copy(alpha = 0.75f * (1f - exitK)),
                                radius = curRadius * 1.15f,
                                center = curCenter,
                                style = Stroke(width = 2.5.dp.toPx()),
                            )
                        }

                        drawChosenLogo(
                            choice = prefs.logo,
                            custom = customLogo,
                            center = curCenter,
                            radius = curRadius,
                            accent = sx.accent.copy(alpha = logoAlpha),
                            onAccent = sx.onAccent.copy(alpha = logoAlpha),
                            alpha = logoAlpha,
                        )

                        if (!reduced && t in 1.45f..1.85f) {
                            val sw = seg(t, 1.45f, 1.85f)
                            val sxOff = -curRadius + sw * curRadius * 2f
                            clipPath(Path().apply { addOval(Rect(curCenter.x - curRadius, curCenter.y - curRadius, curCenter.x + curRadius, curCenter.y + curRadius)) }) {
                                drawLine(
                                    Color.White.copy(alpha = 0.45f * sin(sw * PI).toFloat()),
                                    Offset(curCenter.x + sxOff - curRadius * 0.4f, curCenter.y - curRadius),
                                    Offset(curCenter.x + sxOff + curRadius * 0.4f, curCenter.y + curRadius),
                                    strokeWidth = curRadius * 0.35f,
                                )
                            }
                        }
                    }

                    val wm = if (reduced) 1f else easeOut(seg(t, 1.6f, 2.0f)) * (1f - exitK)
                    if (wm > 0.01f) {
                        val titleY = cy + logoR + 28.dp.toPx() + (1f - wm) * 14.dp.toPx()
                        drawText(
                            titleLayout,
                            topLeft = Offset(cx - titleLayout.size.width / 2f, titleY),
                            alpha = wm,
                        )
                        val sub = if (reduced) 1f else easeOut(seg(t, 1.75f, 2.15f)) * (1f - exitK)
                        if (sub > 0.01f) {
                            drawText(
                                subLayout,
                                topLeft = Offset(cx - subLayout.size.width / 2f, titleY + titleLayout.size.height + 6.dp.toPx()),
                                alpha = sub,
                            )
                        }
                    }
                }
            },
    )
}

private fun rocketPos(u: Float, w: Float, h: Float, cx: Float, cy: Float, r: Float): Offset {
    return if (u < 0.45f) {
        val k = easeInOut(u / 0.45f)
        val p0 = Offset(w * 0.1f, h * 0.88f)
        val p1 = Offset(w * 0.25f, cy + r * 0.8f)
        val p2 = Offset(cx + r, cy)
        val inv = 1f - k
        Offset(
            inv * inv * p0.x + 2 * inv * k * p1.x + k * k * p2.x,
            inv * inv * p0.y + 2 * inv * k * p1.y + k * k * p2.y,
        )
    } else {
        val k = (u - 0.45f) / 0.55f
        val angle = k * 2f * PI.toFloat()
        Offset(cx + cos(angle) * r, cy + sin(angle) * r)
    }
}

private fun DrawScope.drawRocketVector(pos: Offset, deg: Float, sizePx: Float, body: Color, fin: Color) {
    rotate(deg, pivot = pos) {
        val nose = Path().apply {
            moveTo(pos.x, pos.y - sizePx)
            cubicTo(pos.x + sizePx * 0.48f, pos.y - sizePx * 0.3f, pos.x + sizePx * 0.42f, pos.y + sizePx * 0.55f, pos.x + sizePx * 0.28f, pos.y + sizePx * 0.72f)
            lineTo(pos.x - sizePx * 0.28f, pos.y + sizePx * 0.72f)
            cubicTo(pos.x - sizePx * 0.42f, pos.y + sizePx * 0.55f, pos.x - sizePx * 0.48f, pos.y - sizePx * 0.3f, pos.x, pos.y - sizePx)
            close()
        }
        val leftFin = Path().apply {
            moveTo(pos.x - sizePx * 0.34f, pos.y + sizePx * 0.25f)
            lineTo(pos.x - sizePx * 0.72f, pos.y + sizePx * 0.82f)
            lineTo(pos.x - sizePx * 0.28f, pos.y + sizePx * 0.68f)
            close()
        }
        val rightFin = Path().apply {
            moveTo(pos.x + sizePx * 0.34f, pos.y + sizePx * 0.25f)
            lineTo(pos.x + sizePx * 0.72f, pos.y + sizePx * 0.82f)
            lineTo(pos.x + sizePx * 0.28f, pos.y + sizePx * 0.68f)
            close()
        }
        drawPath(leftFin, fin)
        drawPath(rightFin, fin)
        drawPath(nose, body)
        drawCircle(fin, sizePx * 0.16f, Offset(pos.x, pos.y - sizePx * 0.18f))
    }
}

internal fun DrawScope.drawChosenLogo(
    choice: LogoChoice,
    custom: ImageBitmap?,
    center: Offset,
    radius: Float,
    accent: Color,
    onAccent: Color,
    alpha: Float = 1f,
) {
    if (choice == LogoChoice.CUSTOM && custom != null) {
        val oval = Path().apply { addOval(Rect(center.x - radius, center.y - radius, center.x + radius, center.y + radius)) }
        clipPath(oval) {
            val side = minOf(custom.width, custom.height)
            drawImage(
                custom,
                srcOffset = IntOffset((custom.width - side) / 2, (custom.height - side) / 2),
                srcSize = IntSize(side, side),
                dstOffset = IntOffset((center.x - radius).toInt(), (center.y - radius).toInt()),
                dstSize = IntSize((radius * 2).toInt().coerceAtLeast(1), (radius * 2).toInt().coerceAtLeast(1)),
                alpha = alpha,
            )
        }
        return
    }
    val effective = if (choice == LogoChoice.CUSTOM) LogoChoice.SHIELD else choice
    when (effective) {
        LogoChoice.SHIELD -> {
            val u = radius * 0.78f
            val shield = Path().apply {
                moveTo(center.x, center.y - u * 1.05f)
                lineTo(center.x + u * 0.9f, center.y - u * 0.72f)
                cubicTo(center.x + u * 0.9f, center.y + u * 0.22f, center.x + u * 0.46f, center.y + u * 0.78f, center.x, center.y + u * 1.08f)
                cubicTo(center.x - u * 0.46f, center.y + u * 0.78f, center.x - u * 0.9f, center.y + u * 0.22f, center.x - u * 0.9f, center.y - u * 0.72f)
                close()
            }
            drawPath(shield, accent)
            val check = Path().apply {
                moveTo(center.x - u * 0.36f, center.y + u * 0.04f)
                lineTo(center.x - u * 0.08f, center.y + u * 0.34f)
                lineTo(center.x + u * 0.40f, center.y - u * 0.26f)
            }
            drawPath(check, onAccent, style = Stroke(width = u * 0.20f, cap = StrokeCap.Round))
        }
        LogoChoice.ROCKET -> {
            drawCircle(accent.copy(alpha = 0.16f * alpha), radius, center)
            drawRocketVector(center, 35f, radius * 0.62f, accent, onAccent)
        }
        LogoChoice.BIRD -> {
            val u = radius * 0.85f
            val bird = Path().apply {
                moveTo(center.x - u * 0.92f, center.y - u * 0.15f)
                cubicTo(center.x - u * 0.45f, center.y - u * 0.85f, center.x - u * 0.05f, center.y - u * 0.35f, center.x + u * 0.08f, center.y - u * 0.12f)
                cubicTo(center.x + u * 0.28f, center.y - u * 0.68f, center.x + u * 0.68f, center.y - u * 0.82f, center.x + u * 0.92f, center.y - u * 0.22f)
                cubicTo(center.x + u * 0.56f, center.y + u * 0.12f, center.x + u * 0.32f, center.y + u * 0.55f, center.x, center.y + u * 0.82f)
                cubicTo(center.x - u * 0.32f, center.y + u * 0.55f, center.x - u * 0.56f, center.y + u * 0.12f, center.x - u * 0.92f, center.y - u * 0.15f)
                close()
            }
            drawPath(bird, accent)
        }
        LogoChoice.CUSTOM -> Unit
    }
}

private fun seg(t: Float, a: Float, b: Float): Float = ((t - a) / (b - a)).coerceIn(0f, 1f)
private fun easeOut(x: Float): Float = 1f - (1f - x).pow(3)
private fun easeInOut(x: Float): Float = x * x * (3f - 2f * x)
private fun overshootScale(x: Float): Float = if (x < 0.7f) {
    0.4f + (1.08f - 0.4f) * easeOut(x / 0.7f)
} else {
    1.08f - 0.08f * easeInOut((x - 0.7f) / 0.3f)
}

private fun isLowRamDevice(context: Context): Boolean = runCatching {
    val am = context.getSystemService(ActivityManager::class.java)
    am?.isLowRamDevice == true || (am?.memoryClass ?: 256) <= 192
}.getOrDefault(false)
