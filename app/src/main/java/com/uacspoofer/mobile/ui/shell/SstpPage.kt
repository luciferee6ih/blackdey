package com.uacspoofer.mobile.ui.shell

import android.content.ClipboardManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.VpnLock
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.sstp.SstpPhase
import com.uacspoofer.mobile.engine.sstp.SstpProcess
import com.uacspoofer.mobile.engine.sstp.SstpSettings
import com.uacspoofer.mobile.engine.sstp.SstpStatusStore
import com.uacspoofer.mobile.simorgh.SelectionActions
import com.uacspoofer.mobile.simorgh.Target

private val SSTP_FINGERPRINTS = listOf(
    "chrome" to "Chrome",
    "firefox" to "Firefox",
    "safari" to "Safari",
    "edge" to "Edge",
    "android" to "Android",
    "random" to "تصادفی",
    "" to "پیش‌فرض",
)

@Composable
internal fun SstpPage(onBack: () -> Unit, onConnect: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val status by SstpStatusStore.status.collectAsStateWithLifecycle()
    val bundled = remember(context) { SstpProcess.isBundled(context) }

    var saved by remember(context) { mutableStateOf(SstpSettings.load(context)) }
    var pasteInput by remember { mutableStateOf("") }
    var userInput by remember { mutableStateOf("vpn") }
    var passInput by remember { mutableStateOf("vpn") }
    var upstream by remember { mutableStateOf(saved.upstreamProxy.orEmpty()) }
    var message by remember { mutableStateOf<String?>(null) }

    fun persist(next: SstpSettings): Boolean {
        val problem = SstpSettings.problem(next.fingerprint, next.upstreamProxy, next.sni)
        if (problem != null) {
            message = "تنظیم نامعتبر است: $problem"
            return false
        }
        SstpSettings.save(context, next)
        saved = next
        return true
    }

    fun addServers(raw: String) {
        val parsed = raw.lines()
            .mapNotNull { SstpSettings.parseServerLine(it) }
            .map { it.copy(user = userInput.trim().ifBlank { "vpn" }, pass = passInput.trim().ifBlank { "vpn" }) }
        if (parsed.isEmpty()) {
            message = "آدرس معتبری به قالب host:port پیدا نشد"
            return
        }
        val merged = (saved.servers + parsed).associateBy { it.id }.values.toList()
        val selected = saved.selectedId ?: parsed.first().id
        if (persist(saved.copy(servers = merged, selectedId = selected))) {
            message = "${parsed.size} سرور SSTP اضافه شد"
        }
    }

    SubPage(title = "SSTP Proxy", onBack = onBack, subtitle = "سرورهای MS-SSTP / SoftEther / VPN Gate") {
        if (!bundled) {
            item(key = "missing") {
                AddonMissingNote(com.uacspoofer.mobile.engine.EngineMode.SSTP)
            }
        }

        item(key = "add") {
            SGroup(
                "افزودن سرور SSTP",
                footer = "قالب: host:port یا فقط host (پورت پیش‌فرض 443). نام کاربری و رمز پیش‌فرض VPN Gate هر دو vpn است.",
            ) {
                SRow(Icons.Outlined.ContentPaste, "افزودن از کلیپ‌بورد", "یک یا چند خط host:port") {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    val clip = runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull().orEmpty()
                    addServers(clip)
                }
                Column(Modifier.padding(14.dp)) {
                    SField(
                        value = pasteInput,
                        onChange = { pasteInput = it },
                        placeholder = "مثلاً vpn258563631.opengw.net:1423",
                        singleLine = false,
                        ltr = true,
                        minHeight = 72.dp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SField(userInput, { userInput = it.take(64) }, "نام کاربری (vpn)", Modifier.weight(1f), ltr = true)
                        SField(passInput, { passInput = it.take(64) }, "رمز عبور (vpn)", Modifier.weight(1f), ltr = true)
                    }
                    Spacer(Modifier.height(10.dp))
                    SButton(
                        text = "افزودن به لیست",
                        onClick = { addServers(pasteInput); pasteInput = "" },
                        primary = false,
                        icon = Icons.Outlined.Add,
                        enabled = pasteInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "fp") {
            SGroup("اثر انگشت TLS (uTLS) و پراکسی بالادستی") {
                Column(Modifier.padding(14.dp)) {
                    SText("Fingerprint", size = 13.sp, color = sx.textDim)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SSTP_FINGERPRINTS.forEach { (id, label) ->
                            SChip(
                                text = label,
                                selected = saved.fingerprint == id,
                                icon = Icons.Outlined.Fingerprint,
                                onClick = { persist(saved.copy(fingerprint = id)) },
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    SText("پراکسی بالادستی اختیاری (-proxy)", size = 13.sp, color = sx.textDim)
                    Spacer(Modifier.height(6.dp))
                    SField(
                        value = upstream,
                        onChange = { upstream = it.take(160) },
                        placeholder = "مثلاً socks5://127.0.0.1:9050",
                        ltr = true,
                    )
                    Spacer(Modifier.height(10.dp))
                    SButton(
                        text = "ذخیره تنظیمات",
                        onClick = {
                            if (persist(saved.copy(upstreamProxy = upstream.trim().ifEmpty { null }))) {
                                message = "تنظیمات SSTP ذخیره شد"
                            }
                        },
                        primary = false,
                        icon = Icons.Outlined.Save,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item(key = "list-h") { SectionTitle("سرورها (${saved.servers.size})") }
        if (saved.servers.isEmpty()) {
            item(key = "empty") { SNote("هنوز سروری اضافه نشده است. آدرس سرور را از بالا وارد کنید.") }
        }
        items(saved.servers, key = { it.id }) { srv ->
            val selected = saved.selectedId == srv.id
            Row(
                Modifier
                    .fillMaxWidth()
                    .sxCard(sx, highlight = selected)
                    .sxClick {
                        if (persist(saved.copy(selectedId = srv.id))) {
                            SelectionActions.apply(context, Target(EngineMode.SSTP, "", srv.id), onConnect)
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.VpnLock, null, tint = if (selected) sx.accent else sx.textDim)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SText(srv.address, size = 14.5.sp, ltr = true, maxLines = 1)
                    SText("user: ${srv.user}" + if (srv.hub.isNotBlank()) " · hub: ${srv.hub}" else "", size = 12.sp, color = sx.textDim)
                }
                Icon(
                    Icons.Outlined.Delete,
                    "حذف",
                    tint = sx.textFaint,
                    modifier = Modifier.sxClick {
                        val rest = saved.servers.filterNot { it.id == srv.id }
                        val nextSel = if (saved.selectedId == srv.id) rest.firstOrNull()?.id else saved.selectedId
                        persist(saved.copy(servers = rest, selectedId = nextSel))
                    }.padding(6.dp),
                )
            }
        }

        item(key = "manual-fw") { ManualFirewallSection(com.uacspoofer.mobile.engine.firewall.FirewallEngine.SSTP) }

        if (status.phase != SstpPhase.IDLE && status.detail.isNotBlank()) {
            item(key = "status") {
                SNote(status.detail, tone = if (status.phase == SstpPhase.FAILED) sx.bad else sx.accent)
            }
        }
        message?.let { m -> item(key = "msg") { SNote(m) } }
    }
}

