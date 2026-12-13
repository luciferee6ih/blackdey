package com.uacspoofer.mobile.ui.shell

import com.uacspoofer.mobile.ui.tour.TourIds
import com.uacspoofer.mobile.ui.tour.tourScrollHost
import com.uacspoofer.mobile.ui.tour.tourTarget
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.EngineModeStore
import com.uacspoofer.mobile.engine.pow.PowEngineStore
import com.uacspoofer.mobile.simorgh.EngineChoice
import com.uacspoofer.mobile.simorgh.LocationState
import com.uacspoofer.mobile.simorgh.auto.AutoEngineStore

private fun EngineChoice.icon(): androidx.compose.ui.graphics.vector.ImageVector = when (this) {
    EngineChoice.AUTO -> SubEngines.AUTO_ICON
    EngineChoice.WARP -> SubEngines.NUR.icon
    EngineChoice.PSIPHON -> SubEngines.ABR.icon
    else -> mode?.icon ?: SubEngines.AUTO_ICON
}

/**
 * «موتورها»: Auto on top, then
 * one radio card per engine with its real name. The gear on each row opens that engine's own
 * settings page; the Auto card opens the Auto order and options.
 */
@Composable
internal fun EnginesScreen(onBack: () -> Unit, onOpen: (Route) -> Unit, contentPadding: PaddingValues) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val store = remember(context) { AutoEngineStore.get(context) }
    val auto by store.settings.collectAsStateWithLifecycle()
    val mode by remember(context) { EngineModeStore.get(context) }.mode.collectAsStateWithLifecycle()
    val pow by remember(context) { PowEngineStore.get(context) }.settings.collectAsStateWithLifecycle()
    val location by LocationState.current.collectAsStateWithLifecycle()
    val chainStore = remember(context) {
        EngineChoice.migrateSavedChain(context)
        com.uacspoofer.mobile.simorgh.ChainOptionsStore.get(context)
    }
    val chains by chainStore.options.collectAsStateWithLifecycle()
    val selected = EngineChoice.current(auto.enabled, mode, pow.exitMode, chains)
    val connected = location.connection == ConnectionState.CONNECTED
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(toast) { if (toast != null) { kotlinx.coroutines.delay(2_400L); toast = null } }

    var addonPrompt by remember { mutableStateOf<com.uacspoofer.mobile.engine.addon.EngineAddon?>(null) }
    fun pick(choice: EngineChoice) {
        if (!EngineChoice.apply(context, choice)) {
            toast = "برای تغییر موتور، اول اتصال را قطع کنید"
            return
        }
        val runs = com.uacspoofer.mobile.simorgh.ChainOptionsStore.get(context).snapshot().resolve(choice)?.mode ?: choice.mode
        val missing = missingAddons(context, runs)
        // Not on the phone but downloadable: download in the background and connect when done.
        addonPrompt = if (startEngineDownloadForPick(context, missing)) null else missing.firstOrNull()
    }
    addonPrompt?.let { addon ->
        SConfirmDialog(
            title = "موتور لازم است",
            text = com.uacspoofer.mobile.engine.addon.NativeBins.missingMessage(addon),
            confirm = ENGINES_PAGE_TITLE,
            onConfirm = { addonPrompt = null; onOpen(Route.ENGINE_ADDONS) },
            onDismiss = { addonPrompt = null },
        )
    }

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val clock = rememberEnterClock()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().tourScrollHost(TourIds.HOST_ENGINES, listState),
            state = listState,
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "head", contentType = "head") {
                Column(Modifier.fillMaxWidth().enterStagger(0, clock)) {
                    ScreenTitle("موتورها")
                    SText(
                        "موتور، راهی است که بلک دی از فیلتر عبور می‌کند. اگر مطمئن نیستید Auto را نگه دارید.",
                        size = 13.5.sp, color = sx.textDim, maxLines = 3,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp),
                    )
                }
            }
            item(key = "auto", contentType = "auto") {
                Box(Modifier.enterStagger(1, clock)) { AutoCard(
                    selected = selected == EngineChoice.AUTO,
                    chain = auto.order.filter { it in auto.included }.joinToString("  →  ") { it.fa },
                    running = connected && auto.enabled,
                    onPick = { pick(EngineChoice.AUTO) },
                    onSettings = { onOpen(Route.AUTO_SETTINGS) },
                ) }
            }
            item(key = "list-h", contentType = "header") { SectionTitle("انتخاب دستی") }
            item(key = "list", contentType = "list") {
                Column(Modifier.fillMaxWidth().enterStagger(2, clock).sxCard(sx)) {
                    val manual = EngineChoice.manual()
                    manual.forEachIndexed { i, choice ->
                        if (i > 0) RowDivider(56.dp)
                        Box(Modifier.enterStagger(3 + i, clock)) {
                        val running = connected && !auto.enabled && choice.mode != null &&
                            EngineChoice.current(false, location.engine, pow.exitMode, chains) == choice
                        ChoiceRow(
                            choice = choice,
                            selected = choice == selected,
                            running = running,
                            onSettings = {
                                if (choice == EngineChoice.WARP || choice == EngineChoice.PSIPHON) PowSettingsFocus.row = choice
                                onOpen(settingsRouteFor(choice.mode))
                            },
                        ) { pick(choice) }
                        }
                    }
                }
            }
            item(key = "tools-h", contentType = "header") { SectionTitle("هوشمندی و ابزارها") }
            item(key = "tools", contentType = "tools") {
                Column(Modifier.fillMaxWidth().enterStagger(8, clock).sxCard(sx)) {
                    SRow(Icons.Outlined.AutoAwesome, "Flux", "کشور و نسخه‌ی IP را بگویید؛ Flux بهترین کانفیگ را برای هر شبکه انتخاب می‌کند", titleLtr = true) { onOpen(Route.FLUX) }
                    RowDivider()
                    SRow(Icons.Outlined.CleaningServices, "اسکنر آی‌پی تمیز", "آی‌پی‌های سالم کلودفلر روی همین شبکه، برای کانفیگ‌های CDN") { onOpen(Route.CLEAN_IP) }
                    RowDivider()
                    SRow(Icons.Outlined.SportsEsports, "بخش بازی", "حالت بازی با سریع‌ترین DNS؛ پینگ بازی پایین می‌ماند") { onOpen(Route.GAME_DNS) }
                }
            }
        }
        SxToast(toast != null, toast.orEmpty(), Modifier.align(Alignment.BottomCenter).padding(bottom = contentPadding.calculateBottomPadding() + 8.dp))
    }
}

@Composable
private fun AutoCard(selected: Boolean, chain: String, running: Boolean, onPick: () -> Unit, onSettings: () -> Unit) {
    val sx = LocalSx.current
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(Modifier.fillMaxWidth().tourTarget(TourIds.ENGINE_AUTO).pressScale(press, 0.98f).sxCard(sx, highlight = selected)) {
        Row(Modifier.fillMaxWidth().sxClick(press, onPick).padding(start = 14.dp, end = 6.dp, top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Radio(selected)
            Spacer(Modifier.width(12.dp))
            IconBox(SubEngines.AUTO_ICON, size = 40.dp, filled = selected, modifier = Modifier.selectPop(selected))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SText("Auto", size = 17.sp, weight = FontWeight.Bold, ltr = true)
                    Spacer(Modifier.width(8.dp))
                    STag("پیشنهادی")
                    if (running) { Spacer(Modifier.width(6.dp)); STag("متصل", sx.good) }
                }
                SText("موتورها را به ترتیب امتحان می‌کند و بهترین را برای هر شبکه به خاطر می‌سپارد", size = 12.5.sp, color = sx.textDim, maxLines = 2)
            }
        }
        DividerLine()
        Row(Modifier.fillMaxWidth().tourTarget(TourIds.ENGINE_SETTINGS).sxClick(onSettings).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Tune, null, tint = sx.accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                SText("ترتیب و گزینه‌های Auto", size = 14.sp, weight = FontWeight.SemiBold, color = sx.accent)
                SText(chain.ifEmpty { "هیچ موتوری در Auto نیست" }, size = 12.sp, color = sx.textDim, maxLines = 2, ltr = true)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = sx.textFaint)
        }
    }
}

@Composable
private fun ChoiceRow(
    choice: EngineChoice,
    selected: Boolean,
    running: Boolean,
    onSettings: () -> Unit,
    onClick: () -> Unit,
) {
    val sx = LocalSx.current
    // Selection: the row's tint fades in (drawn, no relayout), the radio dot springs in and the
    // icon pops once (FULL).
    val tint by androidx.compose.animation.core.animateFloatAsState(
        if (selected) 1f else 0f,
        if (sx.anim == AnimLevel.OFF) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween(if (sx.anim == AnimLevel.FULL) 220 else 120),
        label = "row-sel",
    )
    val wash = lerp(sx.surface, sx.accent, 0.06f)
    Row(
        Modifier.fillMaxWidth().drawBehind { if (tint > 0.01f) drawRect(wash.copy(alpha = tint)) }
            .sxClick(onClick).padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Radio(selected)
        Spacer(Modifier.width(12.dp))
        Icon(choice.icon(), null, tint = if (selected) sx.accent else sx.textDim, modifier = Modifier.size(22.dp).selectPop(selected))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SText(choice.title, size = 15.5.sp, weight = FontWeight.Bold, ltr = true)
                if (running) { Spacer(Modifier.width(8.dp)); STag("متصل", sx.good) }
            }
            SText(choice.subtitleFa, size = 12.sp, color = sx.textDim, maxLines = 2)
        }
        Box(
            Modifier.size(44.dp).clip(CircleShape).sxClick(onSettings),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.Settings, "تنظیمات ${choice.title}", tint = sx.textDim, modifier = Modifier.size(22.dp)) }
    }
}

@Composable
private fun Radio(selected: Boolean) = SxRadio(selected)

/** «ترتیب و گزینه‌های Auto»: which engines Auto may try, in what order, and its two options. */
@Composable
internal fun AutoSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val store = remember(context) { AutoEngineStore.get(context) }
    val auto by store.settings.collectAsStateWithLifecycle()
    SubPage("تنظیمات Auto", onBack, subtitle = "ترتیب امتحان موتورها و رفتار هنگام قطعی") {
        item(key = "on") {
            SGroup {
                SToggleRow(SubEngines.AUTO_ICON, "Auto روشن باشد", "با هر اتصال، بهترین موتور به‌صورت خودکار انتخاب می‌شود", auto.enabled) { on ->
                    if (on) EngineChoice.apply(context, EngineChoice.AUTO) else store.update { it.copy(enabled = false) }
                }
            }
        }
        item(key = "order") {
            SGroup("ترتیب امتحان", footer = "موتورهای خاموش در Auto امتحان نمی‌شوند. با فلش‌ها ترتیب را عوض کنید.") {
                auto.order.forEachIndexed { index, m ->
                    if (index > 0) RowDivider(16.dp)
                    ChainRow(
                        mode = m,
                        index = index,
                        last = index == auto.order.lastIndex,
                        included = m in auto.included,
                        onInclude = { on -> store.update { s -> s.copy(included = if (on) s.included + m else s.included - m) } },
                        onMove = { delta ->
                            store.update { s ->
                                val list = s.order.toMutableList()
                                val i = list.indexOf(m)
                                val j = (i + delta).coerceIn(0, list.lastIndex)
                                if (i != j) { list.removeAt(i); list.add(j, m) }
                                s.copy(order = list)
                            }
                        },
                    )
                }
            }
        }
        item(key = "opts") {
            SGroup("گزینه‌ها") {
                SToggleRow(Icons.Outlined.Wifi, "حافظه‌ی موتور برای هر شبکه", "بهترین موتور هر وای‌فای یا اپراتور (موفقیت، سرعت و تازگی) اول امتحان می‌شود و موتوری که آنجا پشت‌سرهم شکست خورده آخر می‌رود", auto.networkMemory) { on -> store.update { it.copy(networkMemory = on) } }
                RowDivider()
                SToggleRow(Icons.Outlined.AutoAwesome, "Smart Auto: مسابقه‌ی موتورها", "موتورهای قابل مسابقه هم‌زمان (حداکثر ۳ تا) امتحان می‌شوند و اولین موتوری که تست خروج را رد کند اول وصل می‌شود", auto.smartRace) { on -> store.update { it.copy(smartRace = on) } }
                RowDivider()
                SToggleRow(Icons.Outlined.Layers, "یادگیری ترتیب", "ترتیب موتورها بر اساس موفقیت و تأخیر روی همین گوشی کم‌کم مرتب می‌شود", auto.learnOrder) { on -> store.update { it.copy(learnOrder = on) } }
                RowDivider()
                SToggleRow(Icons.Outlined.Autorenew, "اتصال مجدد خودکار", "اگر تست واقعی تونل چند بار پشت‌سرهم شکست بخورد، دوباره وصل می‌شود", auto.autoReconnect) { on -> store.update { it.copy(autoReconnect = on) } }
                RowDivider()
                SToggleRow(Icons.Outlined.Autorenew, "رفتن خودکار به موتور بعدی", "اگر موتور فعلی وسط کار از کار بیفتد و دوباره وصل نشود، بی‌صدا بهترین موتور بعدی برای همین شبکه امتحان می‌شود", auto.failover) { on -> store.update { it.copy(failover = on) } }
                RowDivider()
                ExitRotationToggle()
            }
        }
    }
}

@Composable
private fun ChainRow(mode: EngineMode, index: Int, last: Boolean, included: Boolean, onInclude: (Boolean) -> Unit, onMove: (Int) -> Unit) {
    val sx = LocalSx.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Outlined.KeyboardArrowUp, "بالا", tint = if (index == 0) sx.textFaint.copy(alpha = 0.3f) else sx.textDim,
                modifier = Modifier.size(30.dp).clip(CircleShape).sxClick { if (index > 0) onMove(-1) })
            Icon(Icons.Outlined.KeyboardArrowDown, "پایین", tint = if (last) sx.textFaint.copy(alpha = 0.3f) else sx.textDim,
                modifier = Modifier.size(30.dp).clip(CircleShape).sxClick { if (!last) onMove(1) })
        }
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(26.dp).clip(CircleShape).background(if (included) sx.accent.copy(alpha = 0.14f) else sx.surfaceHigh), contentAlignment = Alignment.Center) {
            SText("${index + 1}", size = 12.sp, weight = FontWeight.Bold, color = if (included) sx.accent else sx.textFaint)
        }
        Spacer(Modifier.width(10.dp))
        Icon(mode.icon, null, tint = if (included) sx.text else sx.textFaint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        SText(mode.fa, size = 14.5.sp, weight = FontWeight.SemiBold, color = if (included) sx.text else sx.textFaint, modifier = Modifier.weight(1f), ltr = true)
        SToggle(included, onInclude)
    }
}
