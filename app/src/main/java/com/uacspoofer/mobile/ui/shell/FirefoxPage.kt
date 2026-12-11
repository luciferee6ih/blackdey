package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.engine.foxy.FoxyAccount
import com.uacspoofer.mobile.engine.foxy.FoxyEngineStore
import com.uacspoofer.mobile.engine.foxy.FoxyErrors
import com.uacspoofer.mobile.engine.foxy.FoxyStatusStore
import com.uacspoofer.mobile.simorgh.countryName
import com.uacspoofer.mobile.simorgh.servers.FastestRepository
import com.uacspoofer.mobile.ui.FoxyAccountCard
import com.uacspoofer.mobile.ui.FoxySettingsPanel
import com.uacspoofer.mobile.ui.FoxySignInScreen
import com.uacspoofer.mobile.ui.IranDirectQuickCard
import kotlinx.coroutines.launch

/**
 * Firefox VPN settings: account, protocol and anti-filter. The country list is the shared
 * servers screen filtered to Firefox VPN ([onOpenCountries]).
 */
@Composable
internal fun FirefoxPage(onBack: () -> Unit, onOpenCountries: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { FoxyEngineStore.get(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    val account = remember(context) { FoxyAccount.get(context) }
    val accountStatus by account.status.collectAsStateWithLifecycle()
    val foxyStatus by FoxyStatusStore.status.collectAsStateWithLifecycle()
    var signingIn by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (runCatching { account.hasStoredSession() }.getOrDefault(false)) runCatching { account.refreshStatus() }
    }
    Box(Modifier.fillMaxSize()) {
        SubPage(title = "Firefox VPN", onBack = onBack, subtitle = "حساب رایگان فایرفاکس خودتان") {
            item(key = "addon") { AddonMissingNote(com.uacspoofer.mobile.engine.EngineMode.FOXY_FIREFOX) }
            item(key = "quota") { FoxyQuotaLine(size = 13f) }
            item(key = "account") {
                FoxyAccountCard(
                    status = accountStatus,
                    busy = busy,
                    onSignIn = { message = null; signingIn = true },
                    onSignOut = { scope.launch { busy = true; try { account.signOut() } finally { busy = false } } },
                )
            }
            item(key = "country") {
                SGroup("کشور") {
                    SRow(
                        Icons.Outlined.Public,
                        "انتخاب کشور",
                        settings.countryCode.takeIf { it.isNotBlank() }?.let { countryName(it).ifEmpty { it } } ?: "خودکار (کمترین پینگ)",
                        onClick = onOpenCountries,
                    )
                }
            }
            item(key = "settings") {
                FoxySettingsPanel(
                    settings = settings,
                    status = foxyStatus,
                    onProtocol = { protocol -> store.update { it.copy(protocol = protocol) } },
                    onFallback = { fallback -> store.update { it.copy(fallback = fallback) } },
                )
            }
            item(key = "iran-direct") { IranDirectQuickCard() }
        }
        if (signingIn) {
            Box(Modifier.fillMaxSize().zIndex(10f)) {
                FoxySignInScreen(
                    startUrl = remember { runCatching { account.loginUrl() }.getOrDefault("https://accounts.firefox.com") },
                    busy = busy,
                    message = message,
                    onSessionCaptured = { token ->
                        if (!busy) scope.launch {
                            busy = true
                            message = null
                            val result = try { account.completeSignIn(token) } finally { busy = false }
                            result.onSuccess {
                                signingIn = false
                                FastestRepository.loadCached(context)
                            }.onFailure { message = FoxyErrors.persian(it) }
                        }
                    },
                    onCancel = { signingIn = false; message = null },
                )
            }
        }
    }
}
