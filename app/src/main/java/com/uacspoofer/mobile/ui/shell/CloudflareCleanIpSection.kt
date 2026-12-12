package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Save
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uacspoofer.mobile.engine.cloudflare.CfEngineSettings
import com.uacspoofer.mobile.engine.scanner.CleanIpProbe
import com.uacspoofer.mobile.engine.scanner.CleanIpRanges
import com.uacspoofer.mobile.engine.scanner.CleanIpScoring
import com.uacspoofer.mobile.engine.scanner.CleanIpStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Splits a field typed one per line, or with commas or spaces, into clean entries. */
internal fun cfSplitList(text: String, max: Int = 32): List<String> =
    text.split('\n', ',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(max)

/**
 * Clean IP and SNI for the Cloudflare VLESS connection. The scan measures addresses on the user's own
 * line (TCP, TLS with the same SNI, and Cloudflare's real answer) and keeps the best five.
 */
@Composable
internal fun CfCleanIpSniSection(
    saved: CfEngineSettings,
    persist: (CfEngineSettings) -> Boolean,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { CleanIpStore(context) }

    var sni by remember(saved.sni) { mutableStateOf(saved.sni) }
    var ipsText by remember(saved.cleanIps) { mutableStateOf(saved.cleanIps.joinToString("\n")) }
    var job by remember { mutableStateOf<Job?>(null) }
    var done by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }

    fun probeSni(): String = sni.trim().ifBlank { saved.workerHost.trim() }.ifBlank { "speed.cloudflare.com" }

    SGroup(
        "IP تمیز و SNI",
        footer = "SNI خالی یعنی همان آدرس Worker. اسکن را وقتی وصل نیستید بزنید تا IPها روی خط خودتان سنجیده شوند.",
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SText("SNI (اختیاری، برای دامنهٔ شخصی)", size = 13.sp, color = sx.textDim)
            SField(sni, { sni = it.trim().take(160) }, "خالی = آدرس Worker", ltr = true)
            SText("IPهای تمیز (هر خط یکی)", size = 13.sp, color = sx.textDim)
            SField(
                value = ipsText,
                onChange = { ipsText = it.take(2_000) },
                placeholder = "104.17.148.22",
                singleLine = false,
                ltr = true,
                minHeight = 96.dp,
            )
            if (job != null) {
                val shownDone by rememberCountUp(done.toDouble(), fromZero = false)
                SText("در حال اسکن… ${shownDone.toInt()} از $total", size = 13.sp, color = sx.textDim)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SButton(
                    text = if (job != null) "توقف اسکن" else "اسکن IP تمیز",
                    onClick = {
                        val running = job
                        if (running != null) {
                            running.cancel(); job = null
                            return@SButton
                        }
                        job = scope.launch {
                            try {
                                val user = CleanIpRanges.parseUser(store.userRanges())
                                val ips = CleanIpRanges.sampleV4(user.ifEmpty { CleanIpRanges.V4 }, 120)
                                total = ips.size; done = 0
                                val samples = CleanIpProbe.measureAll(ips, CleanIpProbe.Options(sni = probeSni()), parallel = 16) { done++ }
                                val best = CleanIpScoring.rank(samples).take(5).map { it.sample.ip }
                                if (best.isEmpty()) {
                                    onMessage("هیچ IP سالمی با این SNI پیدا نشد. SNI دیگری امتحان کنید.")
                                } else {
                                    store.save(best, probeSni())
                                    ipsText = best.joinToString("\n")
                                    persist(saved.copy(cleanIps = best, sni = sni.trim()))
                                    onMessage("${best.size} IP تمیز پیدا و ذخیره شد")
                                }
                            } finally {
                                job = null
                            }
                        }
                    },
                    primary = job == null,
                    icon = Icons.Outlined.Radar,
                    modifier = Modifier.weight(1f),
                )
                SButton(
                    text = "آخرین اسکن",
                    onClick = {
                        val last = store.last()
                        if (last == null || last.ips.isEmpty()) {
                            onMessage("هنوز اسکنی ذخیره نشده است")
                        } else {
                            ipsText = last.ips.take(8).joinToString("\n")
                            onMessage("IPهای آخرین اسکن گذاشته شد؛ ذخیره را بزنید")
                        }
                    },
                    primary = false,
                    enabled = job == null,
                    icon = Icons.Outlined.History,
                    modifier = Modifier.weight(1f),
                )
            }
            SButton(
                text = "ذخیرهٔ IP و SNI",
                onClick = {
                    val ips = cfSplitList(ipsText).filter { CleanIpRanges.isIpv4(it) || it.contains(':') || it.contains('.') }
                    if (persist(saved.copy(cleanIps = ips.ifEmpty { CfEngineSettings.DEFAULT_CLEAN_IPS }, sni = sni.trim()))) {
                        onMessage("IP تمیز و SNI ذخیره شد")
                    }
                },
                primary = false,
                icon = Icons.Outlined.Save,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** WARP endpoints the user can change (an endpoint from a friend or another scanner). */
@Composable
internal fun CfWarpEndpointSection(
    saved: CfEngineSettings,
    persist: (CfEngineSettings) -> Boolean,
    onMessage: (String) -> Unit,
) {
    val sx = LocalSx.current
    var text by remember(saved.warpEndpoints) { mutableStateOf(saved.warpEndpoints.joinToString("\n")) }

    SGroup("نقطه‌های اتصال WARP (IP تمیز)", footer = "هر خط یک IP:پورت، مثل 162.159.192.1:2408") {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SText("نقطه‌های اتصال", size = 13.sp, color = sx.textDim)
            SField(text, { text = it.take(1_000) }, "162.159.192.1:2408", singleLine = false, ltr = true, minHeight = 80.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SButton(
                    text = "پیش‌فرض",
                    onClick = { text = CfEngineSettings.DEFAULT_WARP_ENDPOINTS.joinToString("\n") },
                    primary = false,
                    modifier = Modifier.weight(1f),
                )
                SButton(
                    text = "ذخیره",
                    onClick = {
                        val list = cfSplitList(text).filter { it.contains(':') }
                        if (persist(saved.copy(warpEndpoints = list.ifEmpty { CfEngineSettings.DEFAULT_WARP_ENDPOINTS }))) {
                            onMessage("نقطه‌های اتصال WARP ذخیره شد")
                        }
                    },
                    icon = Icons.Outlined.Save,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
