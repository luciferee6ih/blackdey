package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.ui.LocalWideShell
import com.uacspoofer.mobile.ui.rememberWideShell

/**
 * Every full-screen page of the app. The shell keeps a back stack of these; Back pops one.
 * There is no navigation drawer and no second dashboard: each page returns to where it was
 * opened from.
 */
enum class Route {
    // Shell pages
    LOCATIONS, SERVERS, PERSONALIZE, SETTINGS, AUTO_SETTINGS,
    // Engine pages
    XRAY_SETTINGS, POW_SETTINGS, TOR_SETTINGS, DIRECT_SETTINGS, FIREFOX, WIREGUARD, PROTON_SIGN_IN,
    TOR_COUNTRIES, POW_COUNTRIES, FOXY_COUNTRIES, URNETWORK, GEPH, GEPH_COUNTRIES, AMNEZIA, OUTLINE, OPENVPN, OPERA, FLUXCORE, OPENRUNG, SSTP, CLOUDFLARE, CHAIN_WARP_PSIPHON, CHAIN_DIRECT_TOR, CHAIN_DIRECT_PSIPHON, DNSTT, DONATED_QUIC, UNBOUNDED, LANTERN, V2, SNOWFLAKE, FLUX, CLEAN_IP, GAME_DNS,
    // Configs and tools
    APP_ICON, CONFIGS, SHARE, APP_BYPASS, SNI_MAKER, ROUTE_TEST, LIVE_LOGS, BATTERY, DIAGNOSTICS, ENGINE_ADDONS,
    // About
    SUPPORT, REPORT,
}

/** The settings page of one engine (the gear on the engines page). */
internal fun settingsRouteFor(choiceMode: EngineMode?): Route = when (choiceMode) {
    null -> Route.AUTO_SETTINGS
    EngineMode.XRAY_CF -> Route.XRAY_SETTINGS
    EngineMode.UAC_POW -> Route.POW_SETTINGS
    EngineMode.TOR_WEBTUNNEL -> Route.TOR_SETTINGS
    EngineMode.UAC_DIRECT -> Route.DIRECT_SETTINGS
    EngineMode.FOXY_FIREFOX -> Route.FIREFOX
    EngineMode.WIREGUARD -> Route.WIREGUARD
    EngineMode.GEPH -> Route.GEPH
    EngineMode.AMNEZIA -> Route.AMNEZIA
    EngineMode.OUTLINE -> Route.OUTLINE
    EngineMode.OPENVPN -> Route.OPENVPN
    EngineMode.OPERA -> Route.OPERA
    EngineMode.FLUXCORE -> Route.FLUXCORE
    EngineMode.OPENRUNG -> Route.OPENRUNG
    EngineMode.SSTP -> Route.SSTP
    EngineMode.CLOUDFLARE -> Route.CLOUDFLARE
    EngineMode.WARP_PSIPHON -> Route.CHAIN_WARP_PSIPHON
    EngineMode.DIRECT_TOR -> Route.CHAIN_DIRECT_TOR
    EngineMode.DIRECT_PSIPHON -> Route.CHAIN_DIRECT_PSIPHON
    EngineMode.DNSTT -> Route.DNSTT
    EngineMode.DONATED_QUIC -> Route.DONATED_QUIC
    EngineMode.UNBOUNDED -> Route.UNBOUNDED
    EngineMode.LANTERN -> Route.LANTERN
    EngineMode.V2 -> Route.V2
    EngineMode.URNETWORK, EngineMode.DIRECT_URNETWORK -> Route.URNETWORK
    EngineMode.SNOWFLAKE -> Route.SNOWFLAKE
}

/** Stack as a comma list so it survives process death through rememberSaveable. */
internal fun encodeStack(stack: List<Route>): String = stack.joinToString(",") { it.name }
internal fun decodeStack(raw: String): List<Route> =
    raw.split(',').mapNotNull { n -> Route.entries.firstOrNull { it.name == n } }

/**
 * Renders one route. Pages written for the shell use [SubPage]; the engine settings and tool
 * pages keep their own bodies and draw with the shell palette (see UacThemeState.override), in
 * the layout direction they were built for.
 */
@Composable
internal fun RouteHost(
    route: Route,
    state: ConnectionState,
    onBack: () -> Unit,
    onOpen: (Route) -> Unit,
    onConnect: () -> Unit,
    onSwitchProfile: () -> Unit,
    topInset: androidx.compose.ui.unit.Dp,
    bottomInset: androidx.compose.ui.unit.Dp,
) {
    val sx = LocalSx.current
    val pagePadding = remember(topInset, bottomInset) {
        PaddingValues(start = 16.dp, end = 16.dp, top = topInset + 8.dp, bottom = bottomInset + 24.dp)
    }
    Box(Modifier.fillMaxSize().sxBackdrop(sx)) {
        when (route) {
            // One screen for every way in (home location card, servers button, profile).
            Route.LOCATIONS, Route.SERVERS -> ServersTab(state = state, onConnect = onConnect, onOpen = onOpen, onBack = onBack, contentPadding = pagePadding)
            Route.PERSONALIZE -> PersonalizeScreen(onBack = onBack, contentPadding = pagePadding)
            Route.SETTINGS -> com.uacspoofer.mobile.ui.SettingsScreen(onBack = onBack, onOpen = onOpen)
            Route.AUTO_SETTINGS -> AutoSettingsPage(onBack = onBack)
            Route.SUPPORT -> SupportPage(onBack = onBack, onOpen = onOpen)
            Route.REPORT -> ReportPage(onBack = onBack, onOpen = onOpen)
            Route.SHARE -> SharePage(onBack = onBack)
            Route.BATTERY -> BatteryPage(onBack = onBack)
            // Configs, subscriptions and every engine's country list are the same servers screen.
            Route.CONFIGS -> ServersTab(state = state, onConnect = onConnect, onOpen = onOpen, onBack = onBack, contentPadding = pagePadding, initialTab = SERVERS_TAB_PRIVATE, closeOnPick = false)
            Route.TOR_COUNTRIES -> ServersTab(state = state, onConnect = onConnect, onOpen = onOpen, onBack = onBack, contentPadding = pagePadding, initialTab = SERVERS_TAB_ALL, initialEngine = EngineMode.TOR_WEBTUNNEL)
            Route.POW_COUNTRIES -> ServersTab(state = state, onConnect = onConnect, onOpen = onOpen, onBack = onBack, contentPadding = pagePadding, initialTab = SERVERS_TAB_ALL, initialEngine = EngineMode.UAC_POW)
            Route.FOXY_COUNTRIES -> ServersTab(state = state, onConnect = onConnect, onOpen = onOpen, onBack = onBack, contentPadding = pagePadding, initialTab = SERVERS_TAB_ALL, initialEngine = EngineMode.FOXY_FIREFOX)
            Route.WIREGUARD -> WindscribePage(onBack = onBack, onConnect = onConnect, onProton = { onOpen(Route.PROTON_SIGN_IN) })
            Route.GEPH -> GephPage(onBack = onBack, onConnect = onConnect, onOpenCountries = { onOpen(Route.GEPH_COUNTRIES) })
            Route.GEPH_COUNTRIES -> ServersTab(state = state, onConnect = onConnect, onOpen = onOpen, onBack = onBack, contentPadding = pagePadding, initialTab = SERVERS_TAB_ALL, initialEngine = EngineMode.GEPH)
            Route.AMNEZIA -> AmneziaPage(onBack = onBack, onConnect = onConnect)
            Route.OUTLINE -> OutlinePage(onBack = onBack, onConnect = onConnect)
            Route.OPENVPN -> OpenVpnPage(onBack = onBack, onConnect = onConnect)
            Route.OPERA -> OperaPage(onBack = onBack, onConnect = onConnect)
            Route.FLUXCORE -> FluxcorePage(onBack = onBack, onConnect = onConnect)
            Route.OPENRUNG -> OpenRungPage(onBack = onBack, onConnect = onConnect)
            Route.SSTP -> SstpPage(onBack = onBack, onConnect = onConnect)
            Route.CLOUDFLARE -> CloudflarePage(onBack = onBack, onConnect = onConnect)
            Route.CHAIN_WARP_PSIPHON -> ChainPage(EngineMode.WARP_PSIPHON, onBack = onBack, onConnect = onConnect)
            Route.CHAIN_DIRECT_TOR -> ChainPage(EngineMode.DIRECT_TOR, onBack = onBack, onConnect = onConnect)
            Route.CHAIN_DIRECT_PSIPHON -> ChainPage(EngineMode.DIRECT_PSIPHON, onBack = onBack, onConnect = onConnect)
            Route.DNSTT -> ChainPage(EngineMode.DNSTT, onBack = onBack, onConnect = onConnect)
            Route.DONATED_QUIC -> ChainPage(EngineMode.DONATED_QUIC, onBack = onBack, onConnect = onConnect)
            Route.UNBOUNDED, Route.LANTERN -> LanternPage(onBack = onBack, onConnect = onConnect)
            Route.V2 -> ChainPage(EngineMode.V2, onBack = onBack, onConnect = onConnect)
            Route.URNETWORK -> UrnetworkPage(onBack = onBack, onConnect = onConnect)
            Route.GAME_DNS -> GameScreen(onBack = onBack)
            Route.APP_ICON -> AppIconPage(onBack = onBack)
            Route.SNOWFLAKE -> ChainPage(EngineMode.SNOWFLAKE, onBack = onBack, onConnect = onConnect)
            Route.FIREFOX -> FirefoxPage(onBack = onBack, onOpenCountries = { onOpen(Route.FOXY_COUNTRIES) })
            Route.APP_BYPASS -> SplitTunnelPage(onBack = onBack)
            Route.LIVE_LOGS -> LiveLogPage(onBack = onBack)
            Route.ENGINE_ADDONS -> EngineAddonsPage(onBack = onBack)
            else -> LegacyBody { LegacyRoute(route, state, onBack, onOpen, onSwitchProfile) }
        }
    }
}

/** Pages with their own bodies: shell palette (flat theme bridge), right-to-left like every page. */
@Composable
private fun LegacyBody(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalLayoutDirection provides com.uacspoofer.mobile.ui.i18n.I18n.dir,
        LocalWideShell provides rememberWideShell(),
        content = content,
    )
}

@Composable
private fun LegacyRoute(
    route: Route,
    state: ConnectionState,
    onBack: () -> Unit,
    onOpen: (Route) -> Unit,
    onSwitchProfile: () -> Unit,
) {
    val context = LocalContext.current
    when (route) {
        Route.XRAY_SETTINGS -> com.uacspoofer.mobile.ui.XraySettingsScreen(onBack = onBack)
        Route.POW_SETTINGS -> com.uacspoofer.mobile.ui.PowSettingsScreen(onBack = onBack, onOpenCountries = { onOpen(Route.POW_COUNTRIES) })
        Route.TOR_SETTINGS -> com.uacspoofer.mobile.ui.TorSettingsScreen(onBack = onBack, onOpenCountries = { onOpen(Route.TOR_COUNTRIES) })
        Route.DIRECT_SETTINGS -> {
            var unlocked by rememberSaveable { mutableStateOf(false) }
            com.uacspoofer.mobile.ui.DirectSettingsScreen(onBack = onBack, unlocked = unlocked, onUnlock = { unlocked = true })
        }
        Route.PROTON_SIGN_IN -> com.uacspoofer.mobile.ui.engines.ProtonSignInScreen(onBack = onBack)
        Route.FLUX -> com.uacspoofer.mobile.ui.engines.FluxSettingsScreen(onBack = onBack)
        Route.CLEAN_IP -> com.uacspoofer.mobile.ui.engines.CleanIpScreen(onBack = onBack)
        Route.SNI_MAKER -> {
            val controller = remember(context.applicationContext) { com.uacspoofer.mobile.ui.SniMakerController(context) }
            androidx.compose.runtime.DisposableEffect(controller) { onDispose { controller.close() } }
            com.uacspoofer.mobile.ui.SniMakerScreen(onMenuClick = onBack, controller = controller)
        }
        Route.ROUTE_TEST -> {
            val controller = remember(context.applicationContext) { com.uacspoofer.mobile.ui.RouteSpeedTestController.get(context) }
            com.uacspoofer.mobile.ui.RouteSpeedTestScreen(controller = controller, onBackClick = onBack)
        }
        Route.DIAGNOSTICS -> com.uacspoofer.mobile.ui.RuntimeDiagnosticsScreen(onClose = onBack)
        else -> Unit
    }
}

/** Engine in the store right now (pages that differ per engine read it). */
@Composable
internal fun currentEngineMode(): EngineMode {
    val context = LocalContext.current
    val mode by remember(context) { com.uacspoofer.mobile.engine.EngineModeStore.get(context) }.mode.collectAsStateWithLifecycle()
    return mode
}
