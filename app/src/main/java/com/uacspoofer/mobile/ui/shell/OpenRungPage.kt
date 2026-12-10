package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.openrung.OpenRungPhase
import com.uacspoofer.mobile.engine.openrung.OpenRungProcess
import com.uacspoofer.mobile.engine.openrung.OpenRungRelay
import com.uacspoofer.mobile.engine.openrung.OpenRungSettings
import com.uacspoofer.mobile.engine.openrung.OpenRungStatusStore
import com.uacspoofer.mobile.simorgh.SelectionActions
import com.uacspoofer.mobile.simorgh.Target
import com.uacspoofer.mobile.simorgh.countryName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun OpenRungPage(onBack: () -> Unit, onConnect: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val scope = rememberCoroutineScope()
    val status by OpenRungStatusStore.status.collectAsStateWithLifecycle()
    val bundled = remember(context) { OpenRungProcess.isBundled(context) }

    var saved by remember(context) { mutableStateOf(OpenRungSettings.load(context)) }
    var upstream by remember { mutableStateOf(saved.upstreamProxy.orEmpty()) }
    var relays by remember { mutableStateOf<List<OpenRungRelay>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var fetchJob by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { fetchJob?.cancel() }
    }

    fun persist(next: OpenRungSettings): Boolean {
        val problem = OpenRungSettings.problem(next.selectedRelay, next.upstreamProxy)
        if (problem != null) {
            message = "تنظیم نامعتبر است: $problem"
            return false
        }
        OpenRungSettings.save(context, next)
        saved = next
        return true
    }

    fun refreshRelays() {
        if (loading) {
            fetchJob?.cancel()
            fetchJob = null
            loading = false
            return
        }
        if (!bundled) {
            message = "باینری OpenRung در این نسخه موجود نیست"
            return
        }
        val next = saved.copy(upstreamProxy = upstream.trim().ifEmpty { null })
        if (!persist(next)) return
        loading = true
        message = "در حال دریافت و پینگ رله‌های OpenRung…"
        fetchJob = scope.launch {
            try {
                val list = OpenRungProcess.fetchRelays(context, next.upstreamProxy)
                relays = list
                val ok = list.count { it.reachable }
                message = "$ok رله قابل دسترس از ${list.size} مورد پیدا شد"
            } catch (_: CancellationException) {
                message = "دریافت رله‌ها متوقف شد"
            } catch (t: Throwable) {
                message = "خطا در دریافت رله‌ها: ${t.message.orEmpty().take(120)}"
            } finally {
                loading = false
                fetchJob = null
            }
        }
    }

    SubPage(title = "OpenRung", onBack = onBack, subtitle = "شبکه رله‌های OpenRung (پروسه مستقل GPL-3.0)") {
        if (!bundled) {
            item(key = "missing") {
                SNote(
                    "فایل libopenrung_proxy.so در این بیلد نیست. ابتدا workflow «Build OpenRung Binary» را اجرا کنید.",
                    tone = sx.warn,
                )
            }
        }

        item(key = "upstream") {
            SGroup("پراکسی بالادستی (اختیاری)") {
                Column(Modifier.padding(14.dp)) {
                    SField(
                        value = upstream,
                        onChange = { upstream = it.take(160) },
                        placeholder = "مثلاً socks5://127.0.0.1:10808 یا http://127.0.0.1:8080",
                        ltr = true,
                    )
                    Spacer(Modifier.height(10.dp))
                    SButton(
                        text = "ذخیره",
                        onClick = {
                            if (persist(saved.copy(upstreamProxy = upstream.trim().ifEmpty { null }))) {
                                message = "تنظیمات ذخیره شد"
                            }
                        },
                        primary = false,
                        icon = Icons.Outlined.Save,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "head") {
            SectionTitle("رله‌ها") {
                SChip(
                    text = if (loading) "توقف" else "به‌روزرسانی و پینگ",
                    icon = if (loading) Icons.Outlined.Sync else Icons.Outlined.Refresh,
                    selected = loading,
                    onClick = { refreshRelays() },
                )
            }
        }

        item(key = "auto") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .sxCard(sx, highlight = saved.selectedRelay.isBlank())
                    .sxClick {
                        if (persist(saved.copy(selectedRelay = ""))) {
                            SelectionActions.apply(context, Target(EngineMode.OPENRUNG, ""), onConnect)
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.AutoAwesome, null, tint = sx.accent)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SText("خودکار", size = 15.sp)
                    SText("سریع‌ترین رله‌ای که تست واقعی اینترنت را رد کند انتخاب می‌شود", size = 12.sp, color = sx.textDim)
                }
            }
        }

        items(relays, key = { it.id }) { relay ->
            val selected = saved.selectedRelay == relay.id
            Row(
                Modifier
                    .fillMaxWidth()
                    .sxCard(sx, highlight = selected)
                    .sxClick {
                        if (persist(saved.copy(selectedRelay = relay.id))) {
                            SelectionActions.apply(context, Target(EngineMode.OPENRUNG, relay.country, relay.id), onConnect)
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlagBox(relay.country, 26.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SText(relay.label, size = 15.sp, maxLines = 1, ltr = true)
                    val place = countryName(relay.country).ifEmpty { relay.country }
                    SText(
                        listOf(place, relay.endpoint).filter { it.isNotBlank() }.joinToString(" · "),
                        size = 12.sp,
                        color = sx.textDim,
                        maxLines = 1,
                    )
                }
                PingPill(ms = relay.latencyMs, failed = !relay.reachable)
            }
        }

        if (status.phase != OpenRungPhase.IDLE && status.detail.isNotBlank()) {
            item(key = "status") {
                SNote(status.detail, tone = if (status.phase == OpenRungPhase.FAILED) sx.bad else sx.accent)
            }
        }
        message?.let { m -> item(key = "msg") { SNote(m) } }
    }
}

