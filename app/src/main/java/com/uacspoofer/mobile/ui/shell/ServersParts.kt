package com.uacspoofer.mobile.ui.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uacspoofer.mobile.profiles.Subscription
import com.uacspoofer.mobile.simorgh.countryName
import com.uacspoofer.mobile.simorgh.servers.ConfigSort
import com.uacspoofer.mobile.simorgh.servers.FastRow
import com.uacspoofer.mobile.simorgh.servers.ServerList
import com.uacspoofer.mobile.ui.i18n.tr

/*
 * Building blocks of the servers screen, drawn for both designs. The default design keeps the
 * Blackdey look (cards with a little air between them, the accent on what is chosen). «رابط کاربری ۲»
 * draws like the old app: grey section labels, one white (or navy) grouped card per group with
 * hairlines between rows, and a segmented control for the sections.
 */

/** Where a row sits in its group; design 2 joins the rows of a group into one card. */
internal enum class RowPos { SINGLE, FIRST, MIDDLE, LAST }

internal val SxColors.classic: Boolean get() = design == UiDesign.CLASSIC

/** Card shape for [pos]: design 2 rounds only the outer corners of a group. */
internal fun SxColors.groupShape(pos: RowPos): Shape {
    val r = radius.coerceIn(14.dp, 22.dp)
    return when (pos) {
        RowPos.SINGLE -> RoundedCornerShape(r)
        RowPos.FIRST -> RoundedCornerShape(topStart = r, topEnd = r)
        RowPos.MIDDLE -> RoundedCornerShape(0.dp)
        RowPos.LAST -> RoundedCornerShape(bottomStart = r, bottomEnd = r)
    }
}

/** Card surface for a grouped segment (design 2) or a whole card (default). */
@Composable
internal fun Modifier.serversCard(pos: RowPos = RowPos.SINGLE, highlight: Boolean = false): Modifier {
    val sx = LocalSx.current
    if (!sx.classic) return this.sxCard(sx, highlight = highlight)
    val shape = sx.groupShape(pos)
    return this.clip(shape).background(if (highlight) lerp(sx.surface, sx.accent, 0.08f) else sx.surface)
}

/** Page title row: back, title, and the screen's buttons. */
@Composable
internal fun ServersTitle(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    val sx = LocalSx.current
    Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundIconButtonFlat(Icons.AutoMirrored.Outlined.ArrowBack, onBack, description = tr("بازگشت"))
        SText(
            title, size = if (sx.classic) 28.sp else 24.sp, weight = FontWeight.Bold,
            modifier = Modifier.weight(1f).padding(start = 2.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(if (sx.classic) 2.dp else 8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** A title-bar button: a round card (default) or a flat accent icon (design 2). */
@Composable
internal fun ServersTitleButton(icon: ImageVector, description: String, modifier: Modifier = Modifier, accent: Boolean = false, onClick: () -> Unit) {
    val sx = LocalSx.current
    val press = remember { MutableInteractionSource() }
    if (sx.classic) {
        Box(
            modifier.size(44.dp).pressScale(press, 0.88f).clip(CircleShape)
                .background(if (accent) sx.accent.copy(alpha = 0.14f) else Color.Transparent)
                .sxClick(press, onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, tr(description), tint = sx.accent, modifier = Modifier.size(23.dp)) }
    } else {
        Box(
            modifier.size(46.dp).pressScale(press, 0.9f)
                .sxCard(sx, RoundedCornerShape(sx.radius.coerceAtLeast(12.dp)))
                .sxClick(press, onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, tr(description), tint = if (accent) sx.accent else sx.text, modifier = Modifier.size(22.dp)) }
    }
}

/** The screen's sections: pills in a card (default) or the old app's segmented control (design 2). */
@Composable
internal fun ServersSections(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val sx = LocalSx.current
    if (sx.classic) {
        SSegmented(labels.indices.toList(), selected, { labels[it] }) { onSelect(it) }
        return
    }
    Row(Modifier.fillMaxWidth().sxCard(sx).padding(5.dp)) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            val bg by animateFloatAsState(if (on) 1f else 0f, if (sx.anim == AnimLevel.OFF) tween(0) else tween(180), label = "tab")
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                    .background(sx.accent.copy(alpha = 0.16f * bg))
                    .sxClick { onSelect(i) }.padding(vertical = 10.dp, horizontal = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                SText(label, size = 13.sp, weight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) sx.accent else sx.textDim)
            }
        }
    }
}

/** Section label: bold title (default) or the grey caption above a grouped card (design 2). */
@Composable
internal fun ServersLabel(text: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    val sx = LocalSx.current
    Row(
        modifier.fillMaxWidth().padding(start = if (sx.classic) 14.dp else 4.dp, end = 4.dp, top = if (sx.classic) 18.dp else 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sx.classic) SText(text, size = 13.5.sp, color = sx.textDim, modifier = Modifier.weight(1f))
        else SText(text, size = 16.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** Compact search field. */
@Composable
internal fun ServersSearch(value: String, hint: String, onChange: (String) -> Unit) {
    val sx = LocalSx.current
    Row(
        Modifier.fillMaxWidth().serversCard().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, null, tint = sx.textDim, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) SText(hint, color = sx.textFaint, size = 14.5.sp)
            BasicTextField(
                value = value, onValueChange = onChange, singleLine = true,
                textStyle = TextStyle(color = sx.text, fontSize = 14.5.sp * sx.textScale, fontFamily = if (com.uacspoofer.mobile.ui.i18n.I18n.english) null else Vazir),
                cursorBrush = SolidColor(sx.accent), modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) {
            Icon(
                Icons.Outlined.Close, tr("پاک کردن"), tint = sx.textDim,
                modifier = Modifier.size(28.dp).clip(CircleShape).sxClick { onChange("") }.padding(4.dp),
            )
        }
    }
}

/** A horizontally scrolling row of chips. */
@Composable
internal fun ChipRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

internal fun sortLabel(sort: ConfigSort): String = when (sort) {
    ConfigSort.PING -> "کمترین پینگ"
    ConfigSort.NAME -> "نام"
    ConfigSort.ADDED -> "تازه‌ترین"
}

/** Sort chip with its menu. */
@Composable
internal fun SortChip(sort: ConfigSort, onSort: (ConfigSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SChip("مرتب: " + sortLabel(sort), icon = Icons.AutoMirrored.Outlined.Sort, selected = true) { open = true }
        DropdownMenu(open, { open = false }) {
            ConfigSort.entries.forEach { s ->
                DropdownMenuItem({ SText(sortLabel(s), weight = if (s == sort) FontWeight.Bold else FontWeight.Normal) }, { open = false; onSort(s) })
            }
        }
    }
}

/** Colour of a protocol's chip. */
@Composable
internal fun protocolColor(protocol: String): Color {
    val sx = LocalSx.current
    return when (protocol.lowercase()) {
        "vless" -> if (sx.light) Color(0xFF2F6FDB) else Color(0xFF7FB2FF)
        "vmess" -> if (sx.light) Color(0xFF7A4FD8) else Color(0xFFB79CFF)
        "trojan" -> if (sx.light) Color(0xFFC0620C) else Color(0xFFF2A65A)
        "ss", "shadowsocks" -> if (sx.light) Color(0xFF0E8C7E) else Color(0xFF52D6C3)
        else -> sx.textDim
    }
}

@Composable
internal fun ProtocolChip(protocol: String) {
    val label = ServerList.protocolLabel(protocol)
    if (label.isEmpty()) return
    val c = protocolColor(protocol)
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(c.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 1.dp)) {
        SText(label, size = 10.5.sp, weight = FontWeight.Bold, color = c, ltr = true, latin = true)
    }
}

/** Delay of one config: real delay, else TCP time (labelled), else what the last test said. */
@Composable
internal fun DelayChip(row: FastRow, modifier: Modifier = Modifier) {
    val sx = LocalSx.current
    val (text, color) = when {
        row.unsupported -> "پشتیبانی نمی‌شود" to sx.bad
        row.measuring -> "…" to sx.textDim
        row.pingMs != null -> "${row.pingMs} ms" to sx.pingColor(row.pingMs)
        row.tcpMs != null -> "TCP ${row.tcpMs}" to sx.pingColor(row.tcpMs)
        row.failed || row.tcpFailed -> "ناموفق" to sx.bad
        else -> "—" to sx.textFaint
    }
    Row(
        modifier.clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.13f)).padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row.pingMs != null || row.tcpMs != null) {
            Box(Modifier.size(6.dp).background(color, CircleShape))
            Spacer(Modifier.width(5.dp))
        }
        SText(text, size = 12.sp, weight = FontWeight.SemiBold, color = color, ltr = row.pingMs != null || row.tcpMs != null)
    }
}

@Composable
internal fun MarkCircle(on: Boolean) {
    val sx = LocalSx.current
    Icon(
        if (on) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
        tr(if (on) "انتخاب‌شده" else "انتخاب‌نشده"),
        tint = if (on) sx.accent else sx.textFaint,
        modifier = Modifier.size(24.dp),
    )
}

/**
 * One config. Tap connects (or ticks it while selecting); long press starts selecting; ⋮ opens
 * its actions. A swipe toward the start deletes, toward the end opens share.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConfigRowItem(
    row: FastRow,
    pos: RowPos,
    chosen: Boolean,
    connected: Boolean,
    selecting: Boolean,
    checked: Boolean,
    showSource: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
    onSwipeDelete: () -> Unit,
    onSwipeShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sx = LocalSx.current
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { v ->
            when (v) {
                SwipeToDismissBoxValue.EndToStart -> onSwipeDelete()
                SwipeToDismissBoxValue.StartToEnd -> onSwipeShare()
                SwipeToDismissBoxValue.Settled -> Unit
            }
            false // the row stays; the action asks first or opens a sheet
        },
        positionalThreshold = { it * 0.38f },
    )
    val shape = if (sx.classic) sx.groupShape(pos) else RoundedCornerShape(sx.radius)
    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        enableDismissFromStartToEnd = !selecting,
        enableDismissFromEndToStart = !selecting,
        backgroundContent = {
            val toDelete = state.dismissDirection == SwipeToDismissBoxValue.EndToStart
            val tone = if (toDelete) sx.bad else sx.accent
            Box(
                Modifier.fillMaxSize().clip(shape).background(tone.copy(alpha = if (sx.light) 0.16f else 0.24f)).padding(horizontal = 22.dp),
                contentAlignment = if (toDelete) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Icon(if (toDelete) Icons.Outlined.Delete else Icons.Outlined.Share, null, tint = tone)
            }
        },
    ) {
        val press = remember { MutableInteractionSource() }
        Column(
            Modifier.fillMaxWidth()
                .pressScale(press, 0.98f)
                .serversCard(pos, highlight = chosen && !sx.classic)
                .combinedClickable(interactionSource = press, indication = androidx.compose.material3.ripple(), onClick = onClick, onLongClick = onLongClick),
        ) {
            if (sx.classic && (pos == RowPos.MIDDLE || pos == RowPos.LAST)) {
                Box(Modifier.fillMaxWidth().padding(start = 62.dp).height(1.dp).background(sx.stroke))
            }
            Row(
                Modifier.fillMaxWidth().defaultMinSize(minHeight = 62.dp)
                    .padding(start = 12.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selecting) {
                    MarkCircle(checked)
                    Spacer(Modifier.width(10.dp))
                }
                ConfigFlag(row.countryCode)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SText(row.title.ifBlank { row.host }, size = 14.5.sp, weight = if (chosen) FontWeight.Bold else FontWeight.SemiBold, ltr = false)
                    Spacer(Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProtocolChip(row.protocol)
                        val where = listOf(
                            countryName(row.countryCode),
                            if (showSource && row.subscriptionId.isNotEmpty()) row.tag.removeSuffix(" · Xray") else "",
                        ).filter { it.isNotEmpty() }.joinToString(" · ")
                        if (where.isNotEmpty()) SText(where, size = 11.5.sp, color = sx.textDim, modifier = Modifier.weight(1f, fill = false))
                        if (connected) STag("متصل", sx.good)
                        else if (chosen) STag("انتخاب‌شده", sx.accent)
                    }
                }
                Spacer(Modifier.width(8.dp))
                DelayChip(row)
                if (!selecting) {
                    Icon(
                        Icons.Outlined.MoreVert, tr("گزینه‌ها"), tint = sx.textDim,
                        modifier = Modifier.size(38.dp).clip(CircleShape).sxClick(onMore).padding(8.dp),
                    )
                } else {
                    Spacer(Modifier.width(10.dp))
                }
            }
        }
    }
}

/** Flag of a config's country, or a globe when it is not known. */
@Composable
internal fun ConfigFlag(code: String, size: Dp = 24.dp) {
    val sx = LocalSx.current
    if (code.length == 2) {
        FlagBox(code, size)
    } else {
        Box(Modifier.size(width = size * 1.3f, height = size).clip(RoundedCornerShape(size * 0.22f)).background(sx.surfaceHigh), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Public, null, tint = sx.textDim, modifier = Modifier.size(size * 0.72f))
        }
    }
}

/** A collapsing group's header: own configs, a subscription or a free feed. */
@Composable
internal fun GroupHeaderCard(
    icon: ImageVector,
    title: String,
    status: String,
    statusBad: Boolean,
    open: Boolean,
    pos: RowPos,
    busy: Boolean,
    sub: Subscription?,
    onToggle: () -> Unit,
    onRefresh: (() -> Unit)?,
    menu: List<Pair<String, () -> Unit>>,
    destructive: Pair<String, () -> Unit>? = null,
    selectingMark: Boolean? = null,
    onMark: () -> Unit = {},
    iconTint: Color = LocalSx.current.accent,
) {
    val sx = LocalSx.current
    var menuOpen by remember { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 180f else 0f, if (sx.anim == AnimLevel.OFF) tween(0) else tween(220), label = "chev")
    val press = remember { MutableInteractionSource() }
    Column(Modifier.fillMaxWidth().serversCard(pos).sxClick(press, onToggle).padding(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selectingMark != null) {
                Box(Modifier.size(40.dp).clip(CircleShape).sxClick(onMark), contentAlignment = Alignment.Center) { MarkCircle(selectingMark) }
            } else {
                IconBox(icon, size = 40.dp, tint = iconTint)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                SText(title, size = 15.5.sp, weight = FontWeight.Bold)
                SText(status, size = 12.sp, color = if (statusBad) sx.warn else sx.textDim, maxLines = 2)
            }
            if (onRefresh != null) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(sx.surfaceHigh.copy(alpha = 0.8f)).sxClick { if (!busy) onRefresh() },
                    contentAlignment = Alignment.Center,
                ) { Icon(if (busy) Icons.Outlined.Sync else Icons.Outlined.Refresh, tr("به‌روزرسانی"), tint = sx.text, modifier = Modifier.size(20.dp)) }
            }
            if (menu.isNotEmpty() || destructive != null) Box {
                Icon(Icons.Outlined.MoreVert, tr("گزینه‌ها"), tint = sx.textDim, modifier = Modifier.size(38.dp).clip(CircleShape).sxClick { menuOpen = true }.padding(8.dp))
                DropdownMenu(menuOpen, { menuOpen = false }) {
                    menu.forEach { (label, action) -> DropdownMenuItem({ SText(label) }, { menuOpen = false; action() }) }
                    destructive?.let { (label, action) -> DropdownMenuItem({ SText(label, color = sx.bad) }, { menuOpen = false; action() }) }
                }
            }
            Icon(
                Icons.Outlined.ExpandMore, tr(if (open) "بستن" else "باز کردن"), tint = sx.textDim,
                modifier = Modifier.size(26.dp).graphicsLayer { rotationZ = turn },
            )
        }
        if (busy) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(end = 8.dp).height(3.dp).clip(RoundedCornerShape(2.dp)), color = sx.accent, trackColor = sx.surfaceHigh)
        }
        if (sub != null) SubscriptionUsage(sub)
    }
}

/** Traffic bar, used/total and the days left, when the subscription's server told them. */
@Composable
private fun SubscriptionUsage(sub: Subscription) {
    val sx = LocalSx.current
    val usage = subscriptionUsageFa(sub)
    val expiry = subscriptionExpiryFa(sub)
    if (usage == null && expiry == null) return
    Column(Modifier.fillMaxWidth().padding(start = 52.dp, end = 10.dp, top = 10.dp)) {
        sub.usedFraction?.let { used ->
            val tone = when { used >= 0.9f -> sx.bad; used >= 0.75f -> sx.warn; else -> sx.accent }
            LinearProgressIndicator(
                progress = { used },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = tone, trackColor = sx.surfaceHigh, drawStopIndicator = {},
            )
            Spacer(Modifier.height(6.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SText(usage.orEmpty(), size = 11.5.sp, color = sx.textDim, modifier = Modifier.weight(1f), maxLines = 2)
            if (expiry != null) {
                val tone = if (expiry.second) sx.warn else sx.textDim
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Outlined.CalendarMonth, null, tint = tone, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                SText(expiry.first, size = 11.5.sp, color = tone)
            }
        }
    }
}

/** Bar shown while selecting: count and what can be done to the ticked configs. */
@Composable
internal fun SelectionBar(
    count: Int,
    onAll: () -> Unit,
    onTest: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onMove: (() -> Unit)?,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    val sx = LocalSx.current
    Column(
        Modifier.fillMaxWidth().background(sx.bgTop).padding(vertical = 6.dp)
            .then(if (sx.classic) Modifier.clip(RoundedCornerShape(18.dp)).background(sx.surface) else Modifier.sxCard(sx, highlight = true))
            .padding(horizontal = 6.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundIconButtonFlat(Icons.Outlined.Close, onClose, description = tr("لغو"), tint = sx.textDim, iconSize = 22.dp)
            SText("$count انتخاب‌شده", size = 15.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
            SChip("همه", icon = Icons.Outlined.SelectAll, selected = true, onClick = onAll)
            Spacer(Modifier.width(6.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            BarAction(Icons.Outlined.Speed, "تست", count > 0, onTest)
            BarAction(Icons.Outlined.ContentCopy, "کپی", count > 0, onCopy)
            BarAction(Icons.Outlined.Share, "اشتراک", count > 0, onShare)
            if (onMove != null) BarAction(Icons.Outlined.DriveFileMove, "انتقال", count > 0, onMove)
            BarAction(Icons.Outlined.Delete, "حذف", count > 0, onDelete, tint = sx.bad)
        }
    }
}

@Composable
private fun BarAction(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit, tint: Color = LocalSx.current.accent) {
    val sx = LocalSx.current
    val c = if (enabled) tint else sx.textFaint
    val press = remember { MutableInteractionSource() }
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).pressScale(press, 0.9f)
            .then(if (enabled) Modifier.sxClick(press, onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = c, modifier = Modifier.size(21.dp))
        SText(label, size = 11.5.sp, color = c)
    }
}

/** A tool chip (test, best, clean up): outlined in design 2, tinted in the default design. */
@Composable
internal fun ToolChip(text: String, icon: ImageVector, onClick: () -> Unit, enabled: Boolean = true, tint: Color? = null) {
    val sx = LocalSx.current
    val c = if (!enabled) sx.textFaint else tint ?: sx.accent
    val press = remember { MutableInteractionSource() }
    Row(
        Modifier.pressScale(press, 0.94f).clip(RoundedCornerShape(12.dp))
            .then(if (sx.classic) Modifier.background(sx.surface).border(1.dp, sx.stroke, RoundedCornerShape(12.dp)) else Modifier.background(c.copy(alpha = 0.12f)))
            .then(if (enabled) Modifier.sxClick(press, onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        SText(text, size = 13.sp, weight = FontWeight.SemiBold, color = c)
    }
}

/** What runs now (a config, or an engine and its country), with connect. */
@Composable
internal fun CurrentChoiceCard(
    title: String,
    subtitle: String,
    code: String,
    protocol: String,
    row: FastRow?,
    connected: Boolean,
    onConnect: (() -> Unit)?,
) {
    val sx = LocalSx.current
    Row(
        Modifier.fillMaxWidth().serversCard(highlight = !sx.classic).padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (code.length == 2) FlagBox(code, 28.dp) else IconBox(Icons.Outlined.Bolt, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // The protocol sits on the small top line so the name keeps the full width.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SText(subtitle, size = 12.sp, color = sx.textDim, modifier = Modifier.weight(1f, fill = false))
                ProtocolChip(protocol)
            }
            Spacer(Modifier.height(2.dp))
            SText(title, size = 16.sp, weight = FontWeight.Bold)
        }
        if (row != null && (row.pingMs != null || row.tcpMs != null)) {
            Spacer(Modifier.width(8.dp))
            DelayChip(row)
        }
        Spacer(Modifier.width(8.dp))
        if (connected) {
            STag("متصل", sx.good)
        } else if (onConnect != null) {
            val press = remember { MutableInteractionSource() }
            Box(
                Modifier.pressScale(press, 0.92f).clip(RoundedCornerShape(14.dp)).background(sx.accent)
                    .sxClick(press, onConnect).padding(horizontal = 16.dp, vertical = 9.dp),
            ) { SText("اتصال", size = 14.sp, weight = FontWeight.Bold, color = sx.onAccent) }
        }
    }
}

/** Calm empty state with an optional button. */
@Composable
internal fun ServersEmpty(text: String, button: String? = null, onButton: () -> Unit = {}) {
    val sx = LocalSx.current
    Column(Modifier.fillMaxWidth().serversCard().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SText(text, color = sx.textDim, size = 13.5.sp, maxLines = 4, align = androidx.compose.ui.text.style.TextAlign.Center)
        if (button != null) {
            Spacer(Modifier.height(12.dp))
            SButton(button, onButton)
        }
    }
}
