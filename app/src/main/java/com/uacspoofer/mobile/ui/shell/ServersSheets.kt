package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.RssFeed
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uacspoofer.mobile.simorgh.countryName
import com.uacspoofer.mobile.simorgh.servers.FastRow
import com.uacspoofer.mobile.simorgh.servers.ManualConfig
import com.uacspoofer.mobile.simorgh.servers.ServerList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What can be done to one config, from its ⋮ or a swipe. */
internal class ConfigActions(
    val onConnect: () -> Unit,
    val onTest: () -> Unit,
    val onEdit: () -> Unit,
    val onShare: () -> Unit,
    val onQr: () -> Unit,
    val onCopy: () -> Unit,
    /** Null when the config is already one of the user's own. */
    val onMove: (() -> Unit)?,
    val onDelete: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConfigActionsSheet(row: FastRow, actions: ConfigActions, onDismiss: () -> Unit) {
    val sx = LocalSx.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    fun run(action: () -> Unit) { onDismiss(); action() }
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = state, containerColor = sx.bgTop, contentColor = sx.text,
        dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(width = 40.dp, height = 4.dp).clip(CircleShape).background(sx.textFaint.copy(alpha = 0.5f))) },
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides com.uacspoofer.mobile.ui.i18n.I18n.dir) {
            Column(Modifier.fillMaxWidth().sheetEnter().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                    ConfigFlag(row.countryCode, 28.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        SText(row.title, size = 17.sp, weight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ProtocolChip(row.protocol)
                            val where = listOf(countryName(row.countryCode), row.host).filter { it.isNotEmpty() }.joinToString(" · ")
                            SText(where, size = 12.sp, color = sx.textDim, ltr = countryName(row.countryCode).isEmpty())
                        }
                    }
                    DelayChip(row)
                }
                Spacer(Modifier.height(14.dp))
                SGroup {
                    SRow(Icons.Outlined.PowerSettingsNew, "اتصال با این کانفیگ", null) { run(actions.onConnect) }
                    RowDivider()
                    SRow(Icons.Outlined.Speed, "تست تأخیر واقعی", "با هسته‌ی موقت، فقط همین یکی") { run(actions.onTest) }
                    RowDivider()
                    SRow(Icons.Outlined.Edit, "ویرایش", "نام یا لینک") { run(actions.onEdit) }
                }
                Spacer(Modifier.height(12.dp))
                SGroup {
                    SRow(Icons.Outlined.Share, "اشتراک‌گذاری لینک", null) { run(actions.onShare) }
                    RowDivider()
                    SRow(Icons.Outlined.QrCode2, "نمایش QR", "با دوربین گوشی دیگر اسکن کنید") { run(actions.onQr) }
                    RowDivider()
                    SRow(Icons.Outlined.ContentCopy, "کپی لینک", null) { run(actions.onCopy) }
                    actions.onMove?.let { move ->
                        RowDivider()
                        SRow(Icons.Outlined.DriveFileMove, "انتقال به کانفیگ‌های من", "از اشتراک جدا و پیش کانفیگ‌های خودتان نگه داشته می‌شود") { run(move) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                SGroup {
                    SRow(Icons.Outlined.Delete, "حذف", null, tint = sx.bad) { run(actions.onDelete) }
                }
            }
        }
    }
}

/** A link as a QR code, with copy and share. */
@Composable
internal fun QrShareDialog(title: String, link: String, onCopy: () -> Unit, onShare: () -> Unit, onDismiss: () -> Unit) {
    val sx = LocalSx.current
    val qr by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, link) {
        value = withContext(Dispatchers.Default) { com.uacspoofer.mobile.profiles.PhoneImportQr.bitmap(link)?.asImageBitmap() }
    }
    SDialog(visible = true, title = title, icon = Icons.Outlined.QrCode2, onDismissRequest = onDismiss) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.size(250.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(12.dp), contentAlignment = Alignment.Center) {
                qr?.let { Image(it, tr("QR"), Modifier.fillMaxWidth()) }
                    ?: if (link.length > 2_900) SText("این لینک برای QR خیلی بلند است", color = Color(0xFF5F6670), maxLines = 3) else Unit
            }
        }
        Spacer(Modifier.height(10.dp))
        SText(link, size = 11.5.sp, color = sx.textDim, maxLines = 2, ltr = true, latin = true)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SButton("کپی", onCopy, Modifier.weight(1f), icon = Icons.Outlined.ContentCopy)
            SButton("اشتراک", onShare, Modifier.weight(1f), primary = false, icon = Icons.Outlined.Share)
        }
    }
}

private fun tr(s: String) = com.uacspoofer.mobile.ui.i18n.tr(s)

/** Subscription link (with an optional name). */
@Composable
internal fun SubscriptionUrlDialog(onAdd: (String) -> Unit, onDismiss: () -> Unit) {
    val sx = LocalSx.current
    var url by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    SDialog(visible = true, title = "افزودن اشتراک", subtitle = "لینک اشتراکی که فروشنده یا پنل داده", icon = Icons.Outlined.RssFeed, onDismissRequest = onDismiss) {
        SField(url, { url = it; error = null }, "https://…/sub/…", ltr = true, singleLine = false, minHeight = 56.dp)
        Spacer(Modifier.height(8.dp))
        SText(error ?: "حجم، تاریخ انقضا و زمان به‌روزرسانی اگر سرور بگوید نشان داده می‌شود.", size = 12.sp, color = if (error != null) sx.bad else sx.textDim, maxLines = 3)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SButton("افزودن", {
                val u = url.trim()
                if (!com.uacspoofer.mobile.profiles.SubscriptionManager.isSubscriptionUrl(u)) error = "این لینک اشتراک نیست (باید با https:// شروع شود)"
                else { onDismiss(); onAdd(u) }
            }, Modifier.weight(1f), enabled = url.isNotBlank())
            SButton("انصراف", onDismiss, Modifier.weight(1f), primary = false)
        }
    }
}

/** Typing a config by hand for the common protocols; saved through the same import as a link. */
@Composable
internal fun ManualConfigDialog(onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val sx = LocalSx.current
    var c by remember { mutableStateOf(ManualConfig()) }
    var error by remember { mutableStateOf<String?>(null) }
    SDialog(visible = true, title = "ساخت دستی کانفیگ", icon = Icons.Outlined.EditNote, onDismissRequest = onDismiss) {
        Column(Modifier.heightIn(max = 470.dp).verticalScroll(rememberScrollState())) {
            SSegmented(ManualConfig.PROTOCOLS, c.protocol, { if (it == "ss") "SS" else ServerList.protocolLabel(it) }) {
                c = c.copy(protocol = it, security = if (it == "vmess") "none" else if (it in setOf("vless", "trojan")) "tls" else c.security); error = null
            }
            Spacer(Modifier.height(10.dp))
            FormField("نام", c.name, "مثلاً سرور آلمان") { c = c.copy(name = it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FormField("آدرس سرور", c.address, "example.com", Modifier.weight(2f), ltr = true) { c = c.copy(address = it) }
                FormField("پورت", c.port, "443", Modifier.weight(1f), ltr = true, number = true) { c = c.copy(port = it) }
            }
            when (c.protocol) {
                "vless", "vmess" -> FormField("شناسه (UUID)", c.secret, "xxxxxxxx-xxxx-…", ltr = true) { c = c.copy(secret = it) }
                "trojan" -> FormField("رمز", c.secret, "password", ltr = true) { c = c.copy(secret = it) }
                "ss" -> {
                    FormField("رمز", c.secret, "password", ltr = true) { c = c.copy(secret = it) }
                    FormLabel("روش رمزگذاری")
                    ChipRow { ManualConfig.SS_METHODS.forEach { m -> SChip(m, selected = c.method == m) { c = c.copy(method = m) } } }
                }
                "socks" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FormField("نام کاربری (اختیاری)", c.secret, "user", Modifier.weight(1f), ltr = true) { c = c.copy(secret = it) }
                    FormField("رمز (اختیاری)", c.password, "pass", Modifier.weight(1f), ltr = true) { c = c.copy(password = it) }
                }
            }
            if (c.hasTransport) {
                FormLabel("نوع انتقال")
                ChipRow { ManualConfig.TRANSPORTS.forEach { t -> SChip(t, selected = c.transport == t) { c = c.copy(transport = t) } } }
                if (c.transport != "tcp") {
                    FormField(if (c.transport == "grpc") "نام سرویس" else "مسیر (path)", c.path, if (c.transport == "grpc") "grpc" else "/", ltr = true) { c = c.copy(path = it) }
                    FormField("هاست (Host)", c.hostHeader, "اختیاری", ltr = true) { c = c.copy(hostHeader = it) }
                }
                FormLabel("امنیت")
                val options = if (c.protocol == "vless") ManualConfig.SECURITIES else ManualConfig.SECURITIES.filter { it != "reality" }
                SSegmented(options, c.security, { when (it) { "none" -> "بدون"; "tls" -> "TLS"; else -> "Reality" } }) { c = c.copy(security = it) }
                if (c.security != "none") FormField("SNI", c.sni, "اختیاری", ltr = true) { c = c.copy(sni = it) }
                if (c.reality) {
                    FormField("کلید عمومی (pbk)", c.publicKey, "", ltr = true) { c = c.copy(publicKey = it) }
                    FormField("Short ID", c.shortId, "اختیاری", ltr = true) { c = c.copy(shortId = it) }
                }
                if (c.protocol == "vless" && c.security != "none") {
                    Spacer(Modifier.height(4.dp))
                    SToggleRow(null, "XTLS Vision", "flow = xtls-rprx-vision", c.flow.isNotEmpty()) { on -> c = c.copy(flow = if (on) "xtls-rprx-vision" else "") }
                }
            }
        }
        error?.let {
            Spacer(Modifier.height(6.dp))
            SText(it, size = 12.5.sp, color = sx.bad, maxLines = 3)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SButton("ذخیره", {
                val p = c.problem()
                if (p != null) error = p else { onDismiss(); onSave(c.toUri()) }
            }, Modifier.weight(1f))
            SButton("انصراف", onDismiss, Modifier.weight(1f), primary = false)
        }
    }
}

@Composable
private fun FormLabel(text: String) {
    SText(text, size = 12.5.sp, color = LocalSx.current.textDim, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp, start = 4.dp))
}

@Composable
private fun FormField(
    label: String,
    value: String,
    hint: String,
    modifier: Modifier = Modifier,
    ltr: Boolean = false,
    number: Boolean = false,
    onChange: (String) -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        FormLabel(label)
        SField(value, onChange, hint, ltr = ltr, number = number, minHeight = 44.dp)
    }
}
