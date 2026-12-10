package com.uacspoofer.mobile.engine.foxy.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.uacspoofer.mobile.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.uacspoofer.mobile.engine.foxy.arman.ArmanQuotaState
import java.util.Locale
import kotlinx.coroutines.flow.StateFlow

@Composable
fun FoxyQuotaCard(
    quotaFlow: StateFlow<ArmanQuotaState>,
    onRefresh: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val quota by quotaFlow.collectAsState()
    FoxyQuotaCard(
        quota = quota,
        onRefresh = onRefresh,
        modifier = modifier,
    )
}

@Composable
fun FoxyQuotaCard(
    quota: ArmanQuotaState,
    onRefresh: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    CompositionLocalProvider(LocalLayoutDirection provides com.uacspoofer.mobile.ui.i18n.I18n.dir) {
        Card(
            modifier = modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            ),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "مانده اشتراک",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (quota.activeEmailMasked.isNotBlank() || quota.readyAccountCount > 0) {
                            val subtitle = buildString {
                                if (quota.activeEmailMasked.isNotBlank()) {
                                    append(quota.activeEmailMasked)
                                }
                                if (quota.readyAccountCount > 0) {
                                    if (isNotEmpty()) append(" • ")
                                    append("حساب آماده: ${quota.readyAccountCount}")
                                }
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (onRefresh != null) {
                        TextButton(
                            onClick = onRefresh,
                            enabled = !quota.isLoading,
                        ) {
                            Text(
                                text = if (quota.isLoading) "در حال بررسی..." else "به‌روزرسانی",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                val remainingText = when {
                    quota.unlimited -> "نامحدود"
                    quota.limitBytes > 0L || quota.remainingBytes > 0L -> formatQuotaBytes(quota.remainingBytes)
                    else -> "—"
                }
                Text(
                    text = remainingText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Spacer(modifier = Modifier.height(8.dp))

                val progressColor = if (!quota.unlimited && quota.percent >= 90f) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                }
                LinearProgressIndicator(
                    progress = { if (quota.unlimited) 0f else quota.fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = progressColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val usedLabel = if (!quota.unlimited && quota.limitBytes > 0L) {
                        "مصرف‌شده: ${formatQuotaBytes(quota.usedBytes)} / ${formatQuotaBytes(quota.limitBytes)} (${quota.percent.toInt()}٪)"
                    } else {
                        "مصرف‌شده: ${formatQuotaBytes(quota.usedBytes)}"
                    }
                    Text(
                        text = usedLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "تمدید: ${quota.resetDate.ifBlank { "—" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (quota.error.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = quota.error,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

internal fun formatQuotaBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    val kib = 1024.0
    val mib = kib * 1024.0
    val gib = mib * 1024.0
    return when {
        safe >= gib -> String.format(Locale.US, "%.2f گیگابایت", safe / gib)
        safe >= mib -> String.format(Locale.US, "%.1f مگابایت", safe / mib)
        safe >= kib -> String.format(Locale.US, "%.0f کیلوبایت", safe / kib)
        else -> "$safe بایت"
    }
}
