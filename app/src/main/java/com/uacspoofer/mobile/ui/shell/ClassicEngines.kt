package com.uacspoofer.mobile.ui.shell

import com.uacspoofer.mobile.ui.tour.TourIds
import com.uacspoofer.mobile.ui.tour.tourScrollHost
import com.uacspoofer.mobile.ui.tour.tourTarget
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.engine.EngineModeStore
import com.uacspoofer.mobile.engine.pow.PowEngineStore
import com.uacspoofer.mobile.simorgh.EngineChoice
import com.uacspoofer.mobile.simorgh.LocationState
import com.uacspoofer.mobile.simorgh.auto.AutoEngineStore

private fun EngineChoice.cubeIcon(): ImageVector = when (this) {
    EngineChoice.AUTO -> SubEngines.AUTO_ICON
    EngineChoice.WARP -> SubEngines.NUR.icon
    EngineChoice.PSIPHON -> SubEngines.ABR.icon
    else -> mode?.icon ?: SubEngines.AUTO_ICON
}

private sealed interface CubeItem {
    val key: String
    data class Header(val title: String) : CubeItem { override val key = "h-$title" }
    data class Engine(val choice: EngineChoice) : CubeItem { override val key = "e-${choice.name}" }
    data class Tool(val title: String, val subtitle: String, val icon: ImageVector, val route: Route, val ltr: Boolean = false) : CubeItem { override val key = "t-${route.name}" }
}

/**
 * «موتورها» in design 2: the old app's grid of square cards. Smart Auto on top as a wide card,
 * then each section as a two-column grid of cubes (icon and settings gear, name, status, a short
 * description). Tap a cube to pick that engine; the gear opens its settings.
 */
@Composable
internal fun ClassicEnginesScreen(onOpen: (Route) -> Unit, contentPadding: PaddingValues) {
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
        val missing = missingAddons(context, runsMode(context, choice))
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
    val items = remember {
        val list = ArrayList<CubeItem>()
        // Same rows and order as the default design (EngineChoice.MANUAL_ORDER); chains are an
        // option on the base engine's settings page, not cubes of their own.
        list += CubeItem.Header("انتخاب دستی")
        EngineChoice.manual().forEach { list += CubeItem.Engine(it) }
        list += CubeItem.Header("هوشمندی و ابزارها")
        list += CubeItem.Tool("Flux", "کشور و نسخه‌ی IP را بگویید؛ بهترین کانفیگ را برای هر شبکه انتخاب می‌کند", Icons.Outlined.AutoAwesome, Route.FLUX, ltr = true)
        list += CubeItem.Tool("اسکنر آی‌پی تمیز", "آی‌پی‌های سالم کلودفلر روی همین شبکه", Icons.Outlined.CleaningServices, Route.CLEAN_IP)
        list += CubeItem.Tool("بخش بازی", "حالت بازی با سریع‌ترین DNS", Icons.Outlined.SportsEsports, Route.GAME_DNS)
        list
    }
    val gap = if (sx.compact) 8.dp else 12.dp
    val enter = rememberEnterClock()
    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val dir = LocalLayoutDirection.current
            val inner = maxWidth - contentPadding.calculateStartPadding(dir) - contentPadding.calculateEndPadding(dir)
            // Square cubes: at least as tall as they are wide; a long text (large font) may grow them.
            val cube = (inner - gap) / 2
            val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = gridState,
                modifier = Modifier.fillMaxSize().tourScrollHost(TourIds.HOST_ENGINES, gridState),
                contentPadding = contentPadding,
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                item(key = "head", span = { GridItemSpan(2) }) {
                    Column(Modifier.fillMaxWidth().enterStagger(0, enter).sxCard(sx).padding(horizontal = 18.dp, vertical = 16.dp)) {
                        SText("موتورها", size = 20.sp, weight = FontWeight.Bold)
                        Spacer(Modifier.height(2.dp))
                        SText("موتور، راهی است که بلک دی از فیلتر عبور می‌کند. اگر مطمئن نیستید Auto را نگه دارید.", size = 13.sp, color = sx.textDim, maxLines = 3)
                    }
                }
                item(key = "auto", span = { GridItemSpan(2) }) {
                    AutoWide(
                        modifier = Modifier.tourTarget(TourIds.ENGINE_AUTO).enterStagger(1, enter),
                        selected = selected == EngineChoice.AUTO,
                        running = connected && auto.enabled,
                        onPick = { pick(EngineChoice.AUTO) },
                        onSettings = { onOpen(Route.AUTO_SETTINGS) },
                    )
                }
                var cubeIndex = 0
                items.forEach { it ->
                    when (it) {
                        is CubeItem.Header -> item(key = it.key, span = { GridItemSpan(2) }) {
                            SText(it.title, size = 13.sp, color = sx.textDim, weight = FontWeight.Medium, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 8.dp))
                        }
                        is CubeItem.Engine -> {
                            val idx = cubeIndex++
                            item(key = it.key) {
                                val choice = it.choice
                                val running = connected && !auto.enabled && choice.mode != null &&
                                    EngineChoice.current(false, location.engine, pow.exitMode, chains) == choice
                                val isSel = choice == selected
                                // The add-on the row really needs: with a chain option on, that of the chain it runs.
                                val needsAddon = remember(choice, chains) { missingAddons(context, runsMode(context, choice)).isNotEmpty() }
                                EngineCube(
                                    icon = choice.cubeIcon(),
                                    title = choice.title,
                                    status = when {
                                        running -> "متصل"
                                        isSel -> "انتخاب‌شده"
                                        needsAddon -> "نیاز به افزونه"
                                        else -> "آماده"
                                    },
                                    statusColor = when {
                                        running -> sx.good
                                        isSel -> sx.accent
                                        needsAddon -> sx.warn
                                        else -> sx.textDim
                                    },
                                    description = choice.subtitleFa,
                                    selected = isSel,
                                    titleLtr = true,
                                    minHeight = cube,
                                    modifier = Modifier.enterStagger(2 + idx, enter),
                                    onSettings = {
                                        if (choice == EngineChoice.WARP || choice == EngineChoice.PSIPHON) PowSettingsFocus.row = choice
                                        onOpen(settingsRouteFor(choice.mode))
                                    },
                                    onClick = { pick(choice) },
                                )
                            }
                        }
                        is CubeItem.Tool -> item(key = it.key) {
                            EngineCube(
                                icon = it.icon, title = it.title, status = "ابزار", statusColor = sx.textDim,
                                description = it.subtitle, selected = false, titleLtr = it.ltr, minHeight = cube,
                                modifier = Modifier.enterStagger(8, enter), onSettings = null, onClick = { onOpen(it.route) },
                            )
                        }
                    }
                }
            }
        }
        SxToast(toast != null, toast.orEmpty(), Modifier.align(Alignment.BottomCenter).padding(bottom = contentPadding.calculateBottomPadding() + 8.dp))
    }
}

@Composable
private fun AutoWide(modifier: Modifier, selected: Boolean, running: Boolean, onPick: () -> Unit, onSettings: () -> Unit) {
    val sx = LocalSx.current
    val press = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().pressScale(press, 0.98f).sxCard(sx, highlight = selected).sxClick(press, onPick)
            .padding(start = 16.dp, end = 6.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(SubEngines.AUTO_ICON, null, tint = sx.accent, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            SText("هوشمند (خودکار)", size = 16.5.sp, weight = FontWeight.Bold)
            SText("موتورها را به ترتیب امتحان می‌کند و بهترین را برای هر شبکه به خاطر می‌سپارد", size = 12.5.sp, color = sx.textDim, maxLines = 2)
        }
        if (running) {
            Spacer(Modifier.width(6.dp))
            STag("متصل", sx.good)
        } else if (selected) {
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Outlined.CheckCircle, null, tint = sx.accent, modifier = Modifier.size(20.dp).popIn())
        }
        Box(Modifier.size(44.dp).tourTarget(TourIds.ENGINE_SETTINGS).clip(CircleShape).sxClick(onSettings), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Tune, com.uacspoofer.mobile.ui.i18n.I18n.tr("ترتیب و گزینه‌های Auto"), tint = sx.textDim, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun EngineCube(
    icon: ImageVector,
    title: String,
    status: String,
    statusColor: Color,
    description: String,
    selected: Boolean,
    titleLtr: Boolean,
    minHeight: androidx.compose.ui.unit.Dp,
    modifier: Modifier,
    onSettings: (() -> Unit)?,
    onClick: () -> Unit,
) {
    val sx = LocalSx.current
    val press = remember { MutableInteractionSource() }
    // The icon row sits at the top and the text at the bottom; the text column keeps clear of the
    // icon row, so a long name or a large font grows the cube instead of overlapping.
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .selectPop(selected)
            .pressScale(press)
            .sxCard(sx)
            .selectionRing(selected, sx.accent, RoundedCornerShape(sx.radius))
            .sxClick(press, onClick)
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 14.dp),
    ) {
        Row(Modifier.fillMaxWidth().align(Alignment.TopStart), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(sx.accent.copy(alpha = if (selected) 0.2f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = sx.accent, modifier = Modifier.size(22.dp)) }
            if (selected) {
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Outlined.CheckCircle, null, tint = sx.accent, modifier = Modifier.size(18.dp).popIn())
            }
            Spacer(Modifier.weight(1f))
            if (onSettings != null) {
                Box(Modifier.size(40.dp).clip(CircleShape).sxClick(onSettings), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Settings, com.uacspoofer.mobile.ui.i18n.I18n.tr("تنظیمات $title"), tint = sx.textFaint, modifier = Modifier.size(20.dp))
                }
            }
        }
        Column(Modifier.align(Alignment.BottomStart).padding(top = 54.dp, end = 8.dp)) {
            SText(title, size = 16.sp, weight = FontWeight.Bold, ltr = titleLtr, latin = titleLtr, maxLines = 2)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor))
                Spacer(Modifier.width(6.dp))
                SText(status, size = 12.sp, color = statusColor, weight = FontWeight.Medium)
            }
            Spacer(Modifier.height(6.dp))
            SText(description, size = 12.sp, color = sx.textDim, maxLines = 3)
        }
    }
}

/** The engine mode a row really runs (a chain option on the base row runs the chain's mode). */
private fun runsMode(context: android.content.Context, choice: EngineChoice): com.uacspoofer.mobile.engine.EngineMode? =
    com.uacspoofer.mobile.simorgh.ChainOptionsStore.get(context).snapshot().resolve(choice)?.mode ?: choice.mode
