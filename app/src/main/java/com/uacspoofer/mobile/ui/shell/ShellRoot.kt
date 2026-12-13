package com.uacspoofer.mobile.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.core.view.WindowCompat
import com.uacspoofer.mobile.core.PowerControl
import com.uacspoofer.mobile.core.TapDebouncer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.uacspoofer.mobile.ui.tour.tourTarget
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.simorgh.auto.AutoConnector
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asComposeRenderEffect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private data class NavItem(val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

private val NAV = listOf(
    NavItem("VPN", Icons.Outlined.PowerSettingsNew, Icons.Filled.PowerSettingsNew),
    NavItem("موتورها", Icons.Outlined.StarOutline, Icons.Filled.Star),
    NavItem("تست سرعت", Icons.Outlined.Speed, Icons.Filled.Speed),
    NavItem("راهنما", Icons.AutoMirrored.Outlined.HelpOutline, Icons.AutoMirrored.Filled.HelpOutline),
    NavItem("پروفایل", Icons.Outlined.Person, Icons.Filled.Person),
)

private const val TAB_HOME = 0
private const val TAB_ENGINES = 1

/**
 * App shell: five tabs (VPN, engines, speed test, guide, profile) with a
 * flat bottom bar. Only the visible tab is composed; the others keep their state in a
 * SaveableStateHolder. Every other screen (location picker, settings, engine settings, tools,
 * support) opens as a full-screen page on a back stack over the tabs.
 */
@Composable
internal fun SimorghShell(
    state: ConnectionState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onSwitchProfile: () -> Unit,
    onMinimize: () -> Unit,
    onCloseApp: () -> Unit,
    initialTab: Int = TAB_HOME,
) {
    var tab by rememberSaveable { mutableIntStateOf(initialTab) }
    var stackRaw by rememberSaveable { mutableStateOf("") }
    val stack = remember(stackRaw) { decodeStack(stackRaw) }
    UpdateCheckOnStart()

    val autoActive by remember {
        AutoConnector.progress.map { it.active }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = AutoConnector.progress.value.active)
    val shown = shownState(state, autoActive)
    // One clear action per state, and one action per tap: double taps and taps that land
    // while the previous one is still being handled are dropped.
    val gate = remember { TapDebouncer() }
    val latestShown by rememberUpdatedState(shown)
    val latestConnect by rememberUpdatedState(onConnect)
    val latestDisconnect by rememberUpdatedState(onDisconnect)
    val onPrimary: () -> Unit = remember {
        { PowerControl.dispatchTap(latestShown, gate, { latestConnect() }, { latestDisconnect() }); Unit }
    }
    var forward by remember { mutableStateOf(true) }
    val open: (Route) -> Unit = remember {
        { r -> val cur = decodeStack(stackRaw); if (cur.lastOrNull() != r) { forward = true; stackRaw = encodeStack(cur + r) } }
    }
    val back: () -> Unit = remember { { forward = false; stackRaw = encodeStack(decodeStack(stackRaw).dropLast(1)) } }
    LaunchedEffect(Unit) { AddonNav.requests.collect { open(Route.ENGINE_ADDONS) } }
    val top = stack.lastOrNull()
    val rootContext = LocalContext.current
    var introDone by rememberSaveable { mutableStateOf(false) }
    val tour = com.uacspoofer.mobile.ui.tour.rememberTourState()
    val tourNav = remember {
        com.uacspoofer.mobile.ui.tour.TourNav(
            tab = { tab }, setTab = { tab = it },
            pages = { decodeStack(stackRaw) },
            setPages = { p -> forward = p.isNotEmpty(); stackRaw = encodeStack(p) },
        )
    }

    // Free feeds and pools refresh from the VPN service after a connect (throttled), not here.

    SimorghShellTheme {
        val sx = LocalSx.current
        val shellPrefs by remember(rootContext) { ShellPrefsStore.get(rootContext) }.prefsFlow.collectAsStateWithLifecycle()
        SystemBarsFor(sx.light)
        var backArmed by remember { mutableStateOf(false) }
        BackHandler(enabled = top != null) { back() }
        BackHandler(enabled = top == null && tab != TAB_HOME) { tab = TAB_HOME }
        BackHandler(enabled = top == null && tab == TAB_HOME) {
            if (state == ConnectionState.CONNECTED) {
                onMinimize()
            } else if (backArmed) {
                onCloseApp()
            } else {
                backArmed = true
            }
        }
        LaunchedEffect(backArmed) {
            if (backArmed) {
                delay(2_000L)
                backArmed = false
            }
        }
        val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val classic = sx.design == UiDesign.CLASSIC
        // Design 2 floats its glass pill over the content; the default bar is flat and full width.
        val navHeight = if (classic) ClassicNavClearance else 72.dp
        val content = remember(topInset, bottom, navHeight) { PaddingValues(start = 16.dp, end = 16.dp, top = topInset + 8.dp, bottom = bottom + navHeight + 16.dp) }
        // Home draws its hero under the status bar itself.
        val homePadding = remember(bottom, navHeight) { PaddingValues(bottom = bottom + navHeight + 16.dp) }
        val power = remember(rootContext) { com.uacspoofer.mobile.simorgh.PowerMode.current(rootContext) }
        val liveBlur = classic && sx.anim == AnimLevel.FULL && power == com.uacspoofer.mobile.simorgh.PowerMode.BALANCED &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
        val backdrop = if (liveBlur) rememberNavBackdrop() else null
        Box(Modifier.fillMaxSize().sxBackdrop(sx)) {
            val holder = rememberSaveableStateHolder()
            // A page taken off the stack forgets what it kept (filters, open sheets, "signing in…",
            // selection mode, scroll): opening it again starts fresh instead of reappearing stuck
            // in its old state. Pages still on the stack keep theirs for when Back returns to them.
            // Done after every composition, not in a LaunchedEffect: a quick Back-then-reopen
            // could cancel the effect before it ran and keep the old state.
            val shownStack = remember { arrayOf(stack) }
            SideEffect {
                if (shownStack[0] != stack) {
                    droppedPages(shownStack[0], stack).forEach { holder.removeState(pageKey(it)) }
                    shownStack[0] = stack
                }
            }
            // Tapping the tab that is already shown reloads it: a fresh copy of the tab (its data
            // read again, back at the top) instead of nothing happening.
            var tabReloads by remember { mutableStateOf(emptyMap<Int, Int>()) }
            val selectTab: (Int) -> Unit = { i ->
                if (i == tab) {
                    holder.removeState(tabKey(i, tabReloads[i] ?: 0))
                    tabReloads = tabReloads + (i to (tabReloads[i] ?: 0) + 1)
                } else {
                    tab = i
                }
            }
            // Tab change: the new tab slides in 16 dp from the side of the tab it came from (mirrored
            // in RTL) and fades in; the old one fades out. REDUCED: a short fade; OFF: instant.
            val tabDur = when (sx.anim) { AnimLevel.FULL -> 260; AnimLevel.REDUCED -> 160; AnimLevel.OFF -> 0 }
            val slidePx = with(androidx.compose.ui.platform.LocalDensity.current) { 16.dp.roundToPx() }
            val rtlSign = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) -1 else 1
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    if (tabDur == 0) {
                        androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                    } else if (sx.anim != AnimLevel.FULL) {
                        fadeIn(tween(tabDur)) togetherWith fadeOut(tween(tabDur / 2))
                    } else {
                        val dir = if (targetState > initialState) 1 else -1
                        (fadeIn(tween(tabDur, delayMillis = 40, easing = Motion.EmphasizedDecel)) +
                            slideInHorizontally(tween(tabDur, easing = Motion.EmphasizedDecel)) { dir * rtlSign * slidePx }) togetherWith
                            fadeOut(tween(tabDur / 2))
                    }
                },
                modifier = Modifier.fillMaxSize().navBackdropSource(backdrop),
                label = "tab",
            ) { shownTab ->
                holder.SaveableStateProvider(tabKey(shownTab, tabReloads[shownTab] ?: 0)) {
                    when (shownTab) {
                        TAB_HOME -> if (classic) {
                            ClassicHomeTab(
                                state = shown,
                                onPrimary = onPrimary,
                                onConnect = onConnect,
                                onOpenLocations = { open(Route.LOCATIONS) },
                                onOpenEngines = { tab = TAB_ENGINES },
                                onOpenSettings = { open(Route.SETTINGS) },
                                onOpenPersonalize = { open(Route.PERSONALIZE) },
                                contentPadding = homePadding,
                                topInset = topInset,
                            )
                        } else {
                            HomeTab(
                                state = shown,
                                onPrimary = onPrimary,
                                onConnect = onConnect,
                                onOpenLocations = { open(Route.LOCATIONS) },
                                onOpenEngines = { tab = TAB_ENGINES },
                                contentPadding = homePadding,
                                topInset = topInset,
                                onOpenSettings = { open(Route.SETTINGS) },
                                onOpenPersonalize = { open(Route.PERSONALIZE) },
                            )
                        }
                        TAB_ENGINES -> if (classic) {
                            ClassicEnginesScreen(onOpen = open, contentPadding = content)
                        } else {
                            EnginesScreen(onBack = { tab = TAB_HOME }, onOpen = open, contentPadding = content)
                        }
                        2 -> SpeedTab(contentPadding = content)
                        3 -> GuideTab(onOpen = open, onOpenEngines = { tab = TAB_ENGINES }, contentPadding = content, onShowTour = { tour.replay() })
                        else -> ProfileTab(onOpen = open, onOpenEngines = { tab = TAB_ENGINES }, contentPadding = content)
                    }
                }
            }
            // Status bar scrim so scrolled content never runs under the clock and icons.
            if (tab != TAB_HOME) {
                Box(Modifier.fillMaxWidth().height(topInset).background(sx.bgTop).zIndex(2f))
            }
            if (classic) {
                androidx.compose.runtime.CompositionLocalProvider(LocalNavBackdrop provides backdrop) {
                    ClassicNavBar(
                        tabs = NAV.map { NavSpec(it.label, it.icon, it.selectedIcon) },
                        selected = tab,
                        onSelect = selectTab,
                        bottomInset = bottom,
                        liveBlur = liveBlur,
                        modifier = Modifier.align(Alignment.BottomCenter).zIndex(3f),
                    )
                }
            } else {
                BottomNav(tab, selectTab, shellPrefs.glassStyle, Modifier.align(Alignment.BottomCenter).zIndex(3f), bottom, navHeight)
            }
            // In-app engine downloads: progress card above the bar, the mobile-data question, and
            // the connect that follows a download started by picking or connecting an engine.
            EngineDownloadHost(
                onConnect = { latestConnect() },
                showCard = top != Route.ENGINE_ADDONS,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + navHeight + 12.dp).zIndex(5.5f),
            )
            ThemeFade(sx)
            // Page push / pop: slides in from the end side (left in Persian), back reverses it.
            val pageRtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
            AnimatedContent(
                targetState = top,
                transitionSpec = { pageTransition(sx.anim, forward, pageRtl) },
                modifier = Modifier.zIndex(5f),
                label = "page",
            ) { route ->
                if (route != null) {
                    holder.SaveableStateProvider(pageKey(route)) {
                        RouteHost(
                            route = route,
                            state = shown,
                            onBack = back,
                            onOpen = open,
                            onConnect = onConnect,
                            onSwitchProfile = onSwitchProfile,
                            topInset = topInset,
                            bottomInset = bottom,
                        )
                    }
                }
            }
            AnimatedVisibility(
                visible = backArmed,
                enter = toastIn(sx.anim),
                exit = toastOut(sx.anim),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + navHeight + 16.dp).zIndex(6f),
            ) {
                Box(Modifier.clip(RoundedCornerShape(14.dp)).background(sx.surfaceHigh).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    SText("برای خروج، دوباره «بازگشت» را بزنید", size = 13.sp)
                }
            }
            com.uacspoofer.mobile.ui.tour.OnboardingHost(tour, ready = introDone, nav = tourNav, modifier = Modifier.zIndex(20f))
            if (!introDone) {
                Box(Modifier.fillMaxSize().zIndex(30f)) {
                    BlackdeyIntro(onDone = { introDone = true })
                }
            }
        }
    }
}

/** Pages that were on [before] and are no longer on [after]: their saved state is dropped. */
internal fun droppedPages(before: List<Route>, after: List<Route>): List<Route> =
    before.filter { it !in after }.distinct()

/** Saved-state key of a page on the back stack. */
internal fun pageKey(route: Route): String = "page:" + route.name

/** Saved-state key of a tab; [reload] grows each time the shown tab is tapped again. */
internal fun tabKey(tab: Int, reload: Int): String = "tab:$tab:$reload"

/** While Auto walks its list the service is briefly stopped between engines: keep showing CONNECTING. */
internal fun shownState(state: ConnectionState, autoActive: Boolean): ConnectionState = PowerControl.shownState(state, autoActive)

/** Dark status/nav bar icons on the light theme, light icons on dark. */
@Composable
private fun SystemBarsFor(light: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = light
        controller.isAppearanceLightNavigationBars = light
    }
}

@Composable
private fun BottomNav(
    selected: Int,
    onSelect: (Int) -> Unit,
    glassStyle: GlassStyle,
    modifier: Modifier,
    bottomInset: Dp,
    height: Dp,
) {
    val sx = LocalSx.current
    val effectiveGlass = glassStyle
    val isGlass = effectiveGlass != GlassStyle.OFF
    val totalHeight = height + bottomInset + 1.dp

    // Glass intensity: more see-through as it rises (still readable at the maximum).
    val bgColor = if (isGlass) sx.nav.copy(alpha = 0.88f - 0.3f * sx.glass.coerceIn(0f, 1f)) else sx.nav
    val strokeColor = if (isGlass) Color.White.copy(alpha = if (sx.light) 0.55f else 0.16f) else sx.stroke

    Box(
        modifier
            .fillMaxWidth()
            .then(
                if (isGlass) {
                    Modifier.shadow(10.dp, RoundedCornerShape(0.dp), ambientColor = Color(0x28000000), spotColor = Color(0x28000000))
                } else Modifier,
            ),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(totalHeight)
                .then(
                    if (isGlass && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        Modifier.graphicsLayer {
                            renderEffect = android.graphics.RenderEffect.createBlurEffect(
                                24f, 24f, android.graphics.Shader.TileMode.CLAMP,
                            ).let { it.asComposeRenderEffect() }
                        }
                    } else Modifier,
                )
                .background(bgColor),
        )

        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(strokeColor))
            Box(Modifier.fillMaxWidth().height(height).padding(horizontal = 6.dp)) {
                Row(
                    Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NAV.forEachIndexed { i, item ->
                        val on = i == selected
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .tourTarget(com.uacspoofer.mobile.ui.tour.TourIds.nav(i))
                                .clickable(interactionSource = null, indication = null) { onSelect(i) }
                                .semantics { this.selected = on },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Box(
                                Modifier
                                    .selectPop(on)
                                    .clip(RoundedCornerShape(50))
                                    .background(if (on) sx.accent.copy(alpha = 0.14f) else Color.Transparent)
                                    .padding(horizontal = 18.dp, vertical = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(if (on) item.selectedIcon else item.icon, null, tint = if (on) sx.text else sx.textDim, modifier = Modifier.size(24.dp))
                            }
                            Spacer(Modifier.height(3.dp))
                            SText(item.label, size = 11.5.sp, weight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) sx.text else sx.textDim)
                        }
                    }
                }
            }
            Spacer(Modifier.height(bottomInset))
        }
    }
}


/**
 * Smooth theme switch: when the page colour changes (skin, design or accent), the old page colour
 * is laid over everything and fades out in 300 ms while the new theme is already drawn below.
 * One alpha layer, no recomposition of the screens per frame; nothing at all with animations off.
 */
@Composable
private fun ThemeFade(sx: SxColors) {
    val bg = sx.bgTop
    val previous = remember { arrayOf(bg) }
    val alpha = remember { androidx.compose.animation.core.Animatable(0f) }
    var cover by remember { mutableStateOf(bg) }
    LaunchedEffect(bg) {
        val was = previous[0]
        previous[0] = bg
        if (was == bg || sx.anim == AnimLevel.OFF) return@LaunchedEffect
        cover = was
        alpha.snapTo(1f)
        alpha.animateTo(0f, tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing))
    }
    if (alpha.value > 0f) {
        Box(Modifier.fillMaxSize().zIndex(7f).graphicsLayer { this.alpha = alpha.value }.background(cover))
    }
}

/** Same update check as before (the checker itself is unchanged); the result is shared with Support. */
@Composable
private fun UpdateCheckOnStart() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { UpdateUi.check(context, scope, showDialog = true) }
    if (UpdateUi.dialogVisible) {
        AppUpdateDialog(state = UpdateUi.state, onUpdate = { UpdateUi.download(context, scope, it) }, onDismiss = { UpdateUi.dialogVisible = false })
    }
}
