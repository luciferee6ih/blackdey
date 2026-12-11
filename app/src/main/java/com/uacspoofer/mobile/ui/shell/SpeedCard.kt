package com.uacspoofer.mobile.ui.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.vpn.TrafficStatsStore
import java.util.Locale

/** Last [SPARK_POINTS] per-second rates of one direction, oldest first. */
@Immutable
private data class Spark(val values: List<Long>)

private const val SPARK_POINTS = 24

/**
 * «دانلود» and «آپلود» as two rounded cards side by side: an icon chip and the label, the live
 * rate (its number counts smoothly to each new reading) with an activity dot, a thin sparkline of
 * the last half minute, and the session total. Only these two cards recompose with the traffic.
 */
@Composable
internal fun SpeedCard() {
    val sx = LocalSx.current
    val connState by ConnectionStateStore.state.collectAsStateWithLifecycle()
    val connected = connState == ConnectionState.CONNECTED
    val stats by TrafficStatsStore.stats.collectAsStateWithLifecycle()
    var down by remember { mutableStateOf(Spark(emptyList())) }
    var up by remember { mutableStateOf(Spark(emptyList())) }
    LaunchedEffect(stats, connected) {
        if (!connected) {
            down = Spark(emptyList()); up = Spark(emptyList())
        } else {
            down = Spark((down.values + stats.downloadBytesPerSecond.coerceAtLeast(0L)).takeLast(SPARK_POINTS))
            up = Spark((up.values + stats.uploadBytesPerSecond.coerceAtLeast(0L)).takeLast(SPARK_POINTS))
        }
    }
    val uploadTint = if (sx.light) Color(0xFFD9466F) else Color(0xFFFF8FA8)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (sx.compact) 10.dp else 12.dp)) {
        SpeedTile(
            label = "دانلود",
            icon = Icons.Rounded.ArrowDownward,
            tint = sx.accent,
            rate = if (connected) stats.downloadBytesPerSecond else 0L,
            total = if (connected) stats.downloadBytes else 0L,
            spark = down,
            connected = connected,
            modifier = Modifier.weight(1f),
        )
        SpeedTile(
            label = "آپلود",
            icon = Icons.Rounded.ArrowUpward,
            tint = if (sx.accent == Color(0xFFEDEDED)) sx.textDim else uploadTint, // black-and-white skin: no colour
            rate = if (connected) stats.uploadBytesPerSecond else 0L,
            total = if (connected) stats.uploadBytes else 0L,
            spark = up,
            connected = connected,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SpeedTile(
    label: String,
    icon: ImageVector,
    tint: Color,
    rate: Long,
    total: Long,
    spark: Spark,
    connected: Boolean,
    modifier: Modifier,
) {
    val sx = LocalSx.current
    val unit = rateUnit(rate)
    // Number ticker: the shown value eases to each new reading instead of jumping.
    val shown by animateFloatAsState(
        (rate.coerceAtLeast(0L) / unit.divisor).toFloat(),
        if (sx.anim == AnimLevel.OFF) snap() else tween(420),
        label = "rate",
    )
    val active = connected && rate > 0L
    Column(
        modifier
            .sxCard(sx, RoundedCornerShape(maxOf(sx.radius, 18.dp)))
            .padding(horizontal = 14.dp, vertical = if (sx.compact) 12.dp else 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(9.dp)).background(tint.copy(alpha = if (sx.light) 0.12f else 0.18f)),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp)) }
            Spacer(Modifier.width(8.dp))
            SText(label, size = 13.5.sp, weight = FontWeight.Medium, color = sx.textDim, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(if (sx.compact) 10.dp else 14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Number then unit, left to right in both languages ("12.4 KB/s"); the group sits at
            // the start of the card (right in Persian) and the activity dot at the end.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(verticalAlignment = Alignment.Bottom) {
                    SText(
                        formatShown(shown, unit),
                        size = 21.sp, weight = FontWeight.Bold,
                        color = if (connected) sx.text else sx.textFaint, ltr = true, latin = true,
                    )
                    Spacer(Modifier.width(4.dp))
                    SText(unit.label, size = 12.sp, color = sx.textDim, ltr = true, latin = true, modifier = Modifier.padding(bottom = 3.dp))
                }
            }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(8.dp).clip(CircleShape)
                    .background(if (active) tint else sx.textFaint.copy(alpha = 0.5f)),
            )
        }
        Spacer(Modifier.height(10.dp))
        Sparkline(spark, tint, Modifier.fillMaxWidth().height(18.dp))
        Spacer(Modifier.height(8.dp))
        SText(formatTotal(total), size = 12.sp, color = sx.textDim, ltr = true, latin = true)
    }
}

/** A thin line of the recent rates; a flat faint track when there is nothing yet. */
@Composable
private fun Sparkline(spark: Spark, color: Color, modifier: Modifier) {
    val sx = LocalSx.current
    val track = sx.stroke
    Box(
        modifier.drawWithCache {
            val values = spark.values
            val stroke = 2.dp.toPx()
            val trackH = 3.dp.toPx()
            val max = (values.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
            val line = Path()
            val fill = Path()
            if (values.size >= 2) {
                val stepX = size.width / (SPARK_POINTS - 1)
                val startX = size.width - stepX * (values.size - 1)
                val usable = size.height - stroke
                values.forEachIndexed { i, v ->
                    val x = startX + stepX * i
                    val y = stroke / 2 + usable * (1f - v / max)
                    if (i == 0) { line.moveTo(x, y); fill.moveTo(x, size.height); fill.lineTo(x, y) } else { line.lineTo(x, y); fill.lineTo(x, y) }
                }
                fill.lineTo(size.width, size.height)
                fill.close()
            }
            val fillBrush = Brush.verticalGradient(listOf(color.copy(alpha = 0.22f), color.copy(alpha = 0f)))
            onDrawBehind {
                // Graph direction stays left-to-right (time) in both languages.
                drawRoundRect(track, Offset(0f, size.height - trackH), Size(size.width, trackH), CornerRadius(trackH / 2, trackH / 2))
                if (values.size >= 2) {
                    drawPath(fill, fillBrush)
                    drawPath(line, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        },
    )
}

private enum class RateUnit(val label: String, val divisor: Double) { B("B/s", 1.0), KB("KB/s", 1024.0), MB("MB/s", 1024.0 * 1024.0) }

private fun rateUnit(bytesPerSec: Long): RateUnit = when {
    bytesPerSec < 1024L -> RateUnit.B
    bytesPerSec < 1024L * 1024L -> RateUnit.KB
    else -> RateUnit.MB
}

private fun formatShown(value: Float, unit: RateUnit): String = when (unit) {
    RateUnit.B -> value.toInt().toString()
    RateUnit.KB -> String.format(Locale.US, "%.1f", value)
    RateUnit.MB -> String.format(Locale.US, "%.2f", value)
}

private fun formatTotal(bytes: Long): String {
    val b = bytes.coerceAtLeast(0L)
    return when {
        b < 1024L -> "$b B"
        b < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", b / 1024.0)
        b < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
    }
}
