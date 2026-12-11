package com.uacspoofer.mobile.simorgh

import android.content.Context
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.core.VpnController
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.wireguard.WgTunnelStore
import com.uacspoofer.mobile.engine.EngineModeStore
import com.uacspoofer.mobile.engine.foxy.FoxyEngineStore
import com.uacspoofer.mobile.engine.pow.PowEngineStore
import com.uacspoofer.mobile.engine.tor.TorEngineStore
import com.uacspoofer.mobile.profiles.ProfileStore
import com.uacspoofer.mobile.simorgh.auto.AutoConnector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** An exact way out the user picked: engine plus country (or config). */
data class Target(val engine: EngineMode, val countryCode: String = "", val profileId: String = "")

/**
 * Applies a picked server everywhere at once (engine store, the engine's own country
 * setting, selected config), then connects or switches the live tunnel. The home card,
 * notification, widget and map all follow because they read [LocationState].
 */
object SelectionActions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + com.uacspoofer.mobile.logging.SafeCoroutines.handler)

    fun select(context: Context, target: Target) {
        val app = context.applicationContext
        val code = target.countryCode.trim().uppercase()
        runCatching {
            when (target.engine) {
                EngineMode.XRAY_CF -> if (target.profileId.isNotEmpty()) ProfileStore(app).select(target.profileId)
                EngineMode.FOXY_FIREFOX -> FoxyEngineStore.get(app).update { it.copy(countryCode = code) }
                EngineMode.TOR_WEBTUNNEL -> {
                    val store = TorEngineStore.get(app)
                    store.save(store.snapshot().copy(exitCountryCode = code.lowercase(), exitStrict = code.isNotEmpty()))
                }
                EngineMode.UAC_POW -> {
                    val store = PowEngineStore.get(app)
                    store.save(store.snapshot().copy(exitCountryCode = code))
                }
                EngineMode.UAC_DIRECT -> if (code.isNotEmpty()) VpnController.selectDirectExit(app, code)
                // The store throws when its Keystore-backed file is unreadable; never crash a tap on that.
                EngineMode.WIREGUARD -> runCatching { WgTunnelStore.get(app).select(target.profileId.takeIf { it.isNotEmpty() }) }
                EngineMode.OPERA -> Unit // region is chosen on the Opera page (EU/AS/AM)
                EngineMode.FLUXCORE -> Unit // country/transport chosen on Fluxcore page
                EngineMode.OPENRUNG -> Unit // relay chosen on OpenRung page
                EngineMode.SSTP -> Unit // server chosen on SSTP page
                EngineMode.CLOUDFLARE -> Unit // connection type/exit/region chosen on Cloudflare page
                EngineMode.GEPH -> com.uacspoofer.mobile.engine.geph.GephStore.get(app).update { it.copy(countryCode = code, city = target.profileId) }
                // Same Keystore-backed store rule as WireGuard: never crash a tap on an unreadable file.
                EngineMode.AMNEZIA -> runCatching {
                    com.uacspoofer.mobile.engine.amnezia.AmneziaStore.get(app).select(target.profileId.takeIf { it.isNotEmpty() })
                }
                EngineMode.OUTLINE -> runCatching {
                    com.uacspoofer.mobile.engine.outline.OutlineStore.get(app).select(target.profileId.takeIf { it.isNotEmpty() })
                }
                EngineMode.OPENVPN -> runCatching {
                    com.uacspoofer.mobile.engine.openvpn.OpenVpnStore.get(app).select(target.profileId.takeIf { it.isNotEmpty() })
                }
                // The chain engines pick their exit themselves (exit check, Iranian exits last).
                EngineMode.WARP_PSIPHON, EngineMode.DIRECT_TOR, EngineMode.DIRECT_PSIPHON, EngineMode.SNOWFLAKE, EngineMode.LANTERN, EngineMode.UNBOUNDED, EngineMode.DONATED_QUIC, EngineMode.DNSTT, EngineMode.URNETWORK, EngineMode.DIRECT_URNETWORK -> Unit
                // V2: a config id picks the config to try first (the Servers screen passes it here; a config
                // from the config list is put on the V2 list first).
                EngineMode.V2 -> if (target.profileId.isNotEmpty()) com.uacspoofer.mobile.simorgh.servers.ConfigEngine.selectOnV2(app, target.profileId)
            }
        }
        LocationState.bumpProfiles()
    }

    /**
     * [connect] is the activity's connect entry (it asks for VPN permission when needed).
     */
    fun apply(context: Context, target: Target, connect: () -> Unit) {
        val app = context.applicationContext
        val engines = EngineModeStore.get(app)
        select(app, target)
        val state = ConnectionStateStore.state.value
        val sameEngine = engines.snapshot() == target.engine
        when (state) {
            ConnectionState.DISCONNECTED, ConnectionState.ERROR -> {
                engines.setMode(target.engine)
                AutoConnector.bypassOnce = true
                connect()
            }
            ConnectionState.CONNECTED -> if (sameEngine && !AutoConnector.running()) {
                when (target.engine) {
                    EngineMode.XRAY_CF -> VpnController.switchProfile(app)
                    EngineMode.FOXY_FIREFOX -> VpnController.applyFoxyCountry(app)
                    EngineMode.TOR_WEBTUNNEL -> VpnController.applyTorExit(app)
                    EngineMode.UAC_POW -> VpnController.applyPowExit(app)
                    EngineMode.UAC_DIRECT -> Unit // selectDirectExit already applied it live
                    EngineMode.WIREGUARD, EngineMode.GEPH, EngineMode.OPERA, EngineMode.FLUXCORE, EngineMode.OPENRUNG, EngineMode.SSTP, EngineMode.CLOUDFLARE, EngineMode.AMNEZIA, EngineMode.OUTLINE, EngineMode.OPENVPN,
                    EngineMode.WARP_PSIPHON, EngineMode.DIRECT_TOR, EngineMode.DIRECT_PSIPHON, EngineMode.SNOWFLAKE, EngineMode.LANTERN, EngineMode.UNBOUNDED, EngineMode.DONATED_QUIC, EngineMode.DNSTT, EngineMode.V2, EngineMode.URNETWORK, EngineMode.DIRECT_URNETWORK -> restartWith(app, target.engine, connect)
                }
            } else {
                restartWith(app, target.engine, connect)
            }
            ConnectionState.CONNECTING -> restartWith(app, target.engine, connect)
            ConnectionState.DISCONNECTING -> scope.launch {
                withTimeoutOrNull(12_000L) { ConnectionStateStore.state.first { it == ConnectionState.DISCONNECTED || it == ConnectionState.ERROR } }
                engines.setMode(target.engine)
                AutoConnector.bypassOnce = true
                connect()
            }
        }
    }

    private fun restartWith(app: Context, engine: EngineMode, connect: () -> Unit) {
        scope.launch {
            AutoConnector.cancel()
            if (ConnectionStateStore.tryBeginDisconnect()) runCatching { VpnController.stop(app) }
            val done = withTimeoutOrNull(12_000L) {
                ConnectionStateStore.state.first { it == ConnectionState.DISCONNECTED || it == ConnectionState.ERROR }
            }
            if (done == null) return@launch
            delay(400L)
            EngineModeStore.get(app).setMode(engine)
            AutoConnector.bypassOnce = true
            connect()
        }
    }
}
