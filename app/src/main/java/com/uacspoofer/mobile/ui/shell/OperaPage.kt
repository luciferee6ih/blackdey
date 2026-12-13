package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.NetworkPing
import androidx.compose.material.icons.outlined.Public
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.opera.OperaConnectionCoordinator
import com.uacspoofer.mobile.engine.opera.OperaPhase
import com.uacspoofer.mobile.engine.opera.OperaProxyProcess
import com.uacspoofer.mobile.engine.opera.OperaProxySettings
import com.uacspoofer.mobile.engine.opera.OperaStatusStore
import com.uacspoofer.mobile.simorgh.SelectionActions
import com.uacspoofer.mobile.simorgh.Target
import com.uacspoofer.mobile.vpn.LivePing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val OPERA_REGIONS = listOf(
    OperaProxySettings.COUNTRY_EU to "اروپا (EU)",
    OperaProxySettings.COUNTRY_AS to "آسیا (AS)",
    OperaProxySettings.COUNTRY_AM to "آمریکا (AM)",
)

@Composable
internal fun OperaPage(onBack: () -> Unit, onConnect: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val scope = rememberCoroutineScope()
    val status by OperaStatusStore.status.collectAsStateWithLifecycle()
    val connection by ConnectionStateStore.state.collectAsStateWithLifecycle()
    val bundled = remember(context) { OperaProxyProcess.isBundled(context) }

    var saved by remember(context) { mutableStateOf(OperaProxySettings.load(context)) }
    var bootstrapDns by remember { mutableStateOf(saved.bootstrapDns.orEmpty()) }
    var fakeSni by remember { mutableStateOf(saved.fakeSni.orEmpty()) }
    var testing by remember { mutableStateOf(false) }
    var testLatency by remember { mutableStateOf<Long?>(null) }
    var testFailed by remember { mutableStateOf(false) }
    var testJob by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val connected = connection == ConnectionState.CONNECTED || connection == ConnectionState.CONNECTING

    DisposableEffect(Unit) {
        onDispose { testJob?.cancel() }
    }

    fun persist(next: OperaProxySettings): Boolean {
        val problem = OperaProxySettings.problem(next.country, next.fakeSni, next.bootstrapDns)
        if (problem != null) {
            message = "تنظیم نامعتبر است: $problem"
            return false
        }
        OperaProxySettings.save(context, next)
        saved = next
        return true
    }

    fun runTest() {
        if (testing) {
            testJob?.cancel()
            testJob = null
            testing = false
            message = "تست متوقف شد"
            return
        }
        if (!bundled) {
            message = "باینری Opera Proxy در این نسخه موجود نیست"
            return
        }
        val candidate = saved.copy(
            bootstrapDns = bootstrapDns.trim().ifEmpty { null },
            fakeSni = fakeSni.trim().ifEmpty { null },
        )
        if (!persist(candidate)) return

        testing = true
        testLatency = null
        testFailed = false
        message = "در حال تست اتصال Opera Proxy…"
        testJob = scope.launch {
            try {
                val regions = OperaConnectionCoordinator.plannedRegions(candidate)
                var winnerRegion: String? = null
                var winnerMs: Long? = null
                for (region in regions) {
                    val proc = withContext(Dispatchers.IO) {
                        OperaProxyProcess.start(
                            context = context,
                            settings = candidate.copy(country = region),
                            readyTimeoutMs = OperaConnectionCoordinator.START_TIMEOUT_MS,
                        )
                    }
                    try {
                        val ms = withContext(Dispatchers.IO) {
                            LivePing.measure("127.0.0.1", proc.port, 8_000)
                        }
                        if (ms != null) {
                            winnerRegion = region
                            winnerMs = ms
                            break
                        }
                    } finally {
                        withContext(Dispatchers.IO) { runCatching { proc.stop() } }
                    }
                }
                testLatency = winnerMs
                testFailed = winnerMs == null
                message = if (winnerMs != null && winnerRegion != null) {
                    "تست موفق ($winnerRegion) · $winnerMs ms"
                } else {
                    "Opera Proxy پاسخ نداد"
                }
            } catch (_: CancellationException) {
                // Stopped by user or page dispose
            } catch (error: Throwable) {
                testFailed = true
                message = "خطا در تست: ${error.message.orEmpty().take(120)}"
            } finally {
                testing = false
                testJob = null
            }
        }
    }

    SubPage(title = "Opera Proxy", onBack = onBack, subtitle = "پراکسی رایگان Opera به‌صورت موتور مستقل") {
        if (!bundled) {
            item(key = "missing") {
                AddonMissingNote(com.uacspoofer.mobile.engine.EngineMode.OPERA)
            }
        }

        item(key = "region") {
            SGroup("منطقه و انتخاب سرور") {
                SToggleRow(
                    icon = Icons.Outlined.AutoAwesome,
                    title = "سرور خودکار",
                    subtitle = "اگر منطقه انتخابی پاسخ نداد، بقیه منطقه‌ها (EU / AS / AM) خودکار امتحان می‌شوند",
                    checked = saved.autoRegion,
                ) { on ->
                    persist(saved.copy(autoRegion = on))
                }
                RowDivider()
                Column(Modifier.padding(14.dp)) {
                    SText("منطقه ترجیحی", size = 13.sp, color = sx.textDim)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OPERA_REGIONS.forEach { (code, label) ->
                            SChip(
                                text = label,
                                selected = saved.country == code,
                                icon = Icons.Outlined.Public,
                                modifier = Modifier.weight(1f),
                                onClick = { persist(saved.copy(country = code)) },
                            )
                        }
                    }
                }
            }
        }

        item(key = "dns") {
            SGroup(
                "Bootstrap DNS و تنظیمات پیشرفته",
                footer = "خالی گذاشتن هر فیلد به معنی استفاده از مقدار پیش‌فرض Opera Proxy است.",
            ) {
                Column(Modifier.padding(14.dp)) {
                    SText("Bootstrap DNS (اختیاری)", size = 13.sp, color = sx.textDim)
                    Spacer(Modifier.height(6.dp))
                    SField(
                        value = bootstrapDns,
                        onChange = { bootstrapDns = it.take(128) },
                        placeholder = "مثلاً https://1.1.1.1/dns-query یا 8.8.8.8",
                        ltr = true,
                    )
                    Spacer(Modifier.height(12.dp))
                    SText("Fake SNI (اختیاری)", size = 13.sp, color = sx.textDim)
                    Spacer(Modifier.height(6.dp))
                    SField(
                        value = fakeSni,
                        onChange = { fakeSni = it.take(128) },
                        placeholder = "مثلاً example.com",
                        ltr = true,
                    )
                    Spacer(Modifier.height(12.dp))
                    SButton(
                        text = "ذخیره تنظیمات",
                        onClick = {
                            if (persist(
                                    saved.copy(
                                        bootstrapDns = bootstrapDns.trim().ifEmpty { null },
                                        fakeSni = fakeSni.trim().ifEmpty { null },
                                    ),
                                )
                            ) {
                                message = "تنظیمات Opera Proxy ذخیره شد"
                            }
                        },
                        primary = false,
                        icon = Icons.Outlined.Dns,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "actions") {
            SGroup("تست و اتصال") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SButton(
                        text = if (testing) "توقف تست" else "تست اتصال",
                        onClick = { runTest() },
                        primary = false,
                        enabled = bundled && !connected,
                        icon = Icons.Outlined.NetworkPing,
                        modifier = Modifier.weight(1f),
                    )
                    PingPill(
                        ms = testLatency ?: status.latencyMs,
                        measuring = testing,
                        failed = testFailed && testLatency == null,
                    )
                }
                RowDivider()
                Column(Modifier.padding(14.dp)) {
                    SButton(
                        text = "اتصال با Opera Proxy",
                        onClick = {
                            val next = saved.copy(
                                bootstrapDns = bootstrapDns.trim().ifEmpty { null },
                                fakeSni = fakeSni.trim().ifEmpty { null },
                            )
                            if (persist(next)) {
                                SelectionActions.apply(context, Target(EngineMode.OPERA, saved.country), onConnect)
                            }
                        },
                        primary = true,
                        enabled = bundled,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "manual-fw") { ManualFirewallSection(com.uacspoofer.mobile.engine.firewall.FirewallEngine.OPERA) }

        if (status.phase != OperaPhase.IDLE && status.detail.isNotBlank()) {
            item(key = "status") {
                SNote(
                    status.detail,
                    tone = if (status.phase == OperaPhase.FAILED) sx.bad else sx.accent,
                )
            }
        }
        message?.let { m ->
            item(key = "msg") { SNote(m) }
        }
    }
}

