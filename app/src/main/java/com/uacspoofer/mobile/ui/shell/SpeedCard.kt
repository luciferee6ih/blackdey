package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.vpn.ConnectionMetricsStore
import com.uacspoofer.mobile.vpn.LivePing
import com.uacspoofer.mobile.vpn.TrafficStatsStore
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun SpeedCard() {
    val sx = LocalSx.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connState by ConnectionStateStore.state.collectAsStateWithLifecycle()
    val connected = connState == ConnectionState.CONNECTED
    val stats by TrafficStatsStore.stats.collectAsStateWithLifecycle()
    val metrics by ConnectionMetricsStore.metrics.collectAsStateWithLifecycle()

    var manualPing by remember(connected) { mutableStateOf<Long?>(null) }
    var pingFailed by remember(connected) { mutableStateOf(false) }
    var testing by remember(connected) { mutableStateOf(false) }

    val shownPing = if (connected) (manualPing ?: metrics.latencyMs) else null
    val measuring = connected && (testing || (shownPing == null && metrics.isMeasuringLatency))

    Column(
        Modifier
            .fillMaxWidth()
            .sxCard(sx)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SText(
                "پینگ سرور",
                size = 13.5.sp,
                weight = FontWeight.Medium,
                color = if (connected) sx.textDim else sx.textFaint,
                modifier = Modifier.weight(1f),
            )
            PingPill(
                ms = shownPing,
                measuring = measuring,
                failed = connected && pingFailed && shownPing == null,
            )
            Spacer(Modifier.width(8.dp))
            SChip(
                text = if (testing) "…" else "تست",
                color = if (connected) sx.accent else sx.textFaint,
                onClick = if (connected) {
                    {
                        if (!testing) {
                            testing = true
                            pingFailed = false
                            scope.launch {
                                val ms = runCatching { LivePing.measureOnDemand(context, true) }.getOrNull()
                                manualPing = ms
                                pingFailed = ms == null
                                testing = false
                            }
                        }
                    }
                } else null,
            )
        }

        DividerLine(Modifier.padding(vertical = 12.dp))

        Row(
            Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpeedHalf(
                label = "↓ دانلود",
                rate = if (connected) formatRate(stats.downloadBytesPerSecond) else "—",
                total = if (connected) formatTotal(stats.downloadBytes) else "—",
                connected = connected,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier
                    .padding(horizontal = 12.dp)
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(sx.stroke),
            )
            SpeedHalf(
                label = "↑ آپلود",
                rate = if (connected) formatRate(stats.uploadBytesPerSecond) else "—",
                total = if (connected) formatTotal(stats.uploadBytes) else "—",
                connected = connected,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SpeedHalf(
    label: String,
    rate: String,
    total: String,
    connected: Boolean,
    modifier: Modifier = Modifier,
) {
    val sx = LocalSx.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        SText(
            label,
            size = 12.5.sp,
            color = if (connected) sx.textDim else sx.textFaint,
        )
        SText(
            rate,
            size = 18.sp,
            weight = FontWeight.Bold,
            color = if (connected) sx.text else sx.textFaint,
            ltr = connected,
        )
        SText(
            total,
            size = 12.sp,
            color = if (connected) sx.textDim else sx.textFaint,
            ltr = connected,
        )
    }
}

private fun formatRate(bytesPerSec: Long): String {
    val b = bytesPerSec.coerceAtLeast(0L)
    return when {
        b < 1024L -> "$b B/s"
        b < 1024L * 1024L -> String.format(Locale.US, "%.1f KB/s", b / 1024.0)
        else -> String.format(Locale.US, "%.2f MB/s", b / (1024.0 * 1024.0))
    }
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
