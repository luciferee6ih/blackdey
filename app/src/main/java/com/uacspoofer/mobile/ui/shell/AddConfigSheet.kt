package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.RssFeed
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Every way to add configs, as handed to [AddConfigSheet]. */
internal class AddActions(
    val onClipboard: () -> Unit,
    val onCamera: () -> Unit,
    val onQrImage: () -> Unit,
    val onFile: () -> Unit,
    val onSubscription: () -> Unit,
    val onManual: () -> Unit,
    val onText: (String) -> Unit,
    val onShare: () -> Unit,
)

/** Bottom sheet behind the + on the servers page: every way to add a config or subscription. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddConfigSheet(
    onDismiss: () -> Unit,
    actions: AddActions,
    argoUrl: String = "",
    onArgoRefresh: ((String) -> Unit)? = null,
) {
    val sx = LocalSx.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var link by remember { mutableStateOf("") }
    var argo by remember { mutableStateOf(argoUrl) }
    var argoOpen by remember { mutableStateOf(false) }
    fun run(action: () -> Unit) { onDismiss(); action() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = sx.bgTop,
        contentColor = sx.text,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(width = 40.dp, height = 4.dp).clip(CircleShape).background(sx.textFaint.copy(alpha = 0.5f)))
        },
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides com.uacspoofer.mobile.ui.i18n.I18n.dir) {
            Column(Modifier.fillMaxWidth().sheetEnter().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
                SText("افزودن کانفیگ یا اشتراک", size = 18.sp, weight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 4.dp))
                SText("VLESS، VMess، Trojan، Shadowsocks، SOCKS، WireGuard یا لینک اشتراک", size = 12.5.sp, color = sx.textDim, maxLines = 2, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
                Spacer(Modifier.height(12.dp))
                val tiles = listOf(
                    Triple(Icons.Outlined.ContentPaste, "از کلیپ‌بورد", actions.onClipboard),
                    Triple(Icons.Outlined.CameraAlt, "اسکن QR با دوربین", actions.onCamera),
                    Triple(Icons.Outlined.Image, "QR از عکس", actions.onQrImage),
                    Triple(Icons.Outlined.Description, "از فایل", actions.onFile),
                    Triple(Icons.Outlined.RssFeed, "لینک اشتراک", actions.onSubscription),
                    Triple(Icons.Outlined.EditNote, "ساخت دستی", actions.onManual),
                )
                tiles.chunked(3).forEach { line ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        line.forEach { (icon, label, action) -> AddTile(icon, label, Modifier.weight(1f).fillMaxHeight()) { run(action) } }
                    }
                }
                Spacer(Modifier.height(4.dp))
                SGroup("چسباندن لینک") {
                    Column(Modifier.padding(12.dp)) {
                        SField(link, { link = it }, "vless://…  یا  https://…/sub", ltr = true, singleLine = false, minHeight = 56.dp)
                        Spacer(Modifier.height(10.dp))
                        SButton("افزودن", { val t = link; run { actions.onText(t) } }, enabled = link.isNotBlank(), icon = Icons.Outlined.Link, modifier = Modifier.fillMaxWidth())
                    }
                }
                if (onArgoRefresh != null) {
                    Spacer(Modifier.height(12.dp))
                    SGroup {
                        SRow(Icons.AutoMirrored.Outlined.NoteAdd, "Argo (روی Xray)", "اشتراک Collector؛ خالی یعنی خاموش", onClick = { argoOpen = !argoOpen })
                        if (argoOpen) {
                            Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                                SField(argo, { argo = it }, "https://…", ltr = true, singleLine = true)
                                Spacer(Modifier.height(10.dp))
                                SButton("ذخیره و به‌روزرسانی", { val u = argo; run { onArgoRefresh(u) } }, icon = Icons.Outlined.Link, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                SGroup {
                    SRow(Icons.Outlined.Share, "اشتراک‌گذاری", "کپی یا QR کانفیگ‌ها و اشتراک‌ها") { run(actions.onShare) }
                }
            }
        }
    }
}

@Composable
private fun AddTile(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    val sx = LocalSx.current
    val press = remember { MutableInteractionSource() }
    Column(
        modifier.pressScale(press, 0.94f).serversCard().sxClick(press, onClick)
            .defaultMinSize(minHeight = 92.dp).padding(horizontal = 6.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(sx.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = sx.accent, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.height(8.dp))
        SText(label, size = 12.5.sp, weight = FontWeight.SemiBold, maxLines = 2, align = TextAlign.Center)
    }
}
