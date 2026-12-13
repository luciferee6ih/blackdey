package com.uacspoofer.mobile.core

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.uacspoofer.mobile.engine.direct.DirectEngineStore
import com.uacspoofer.mobile.settings.NetworkGuardStore
import com.uacspoofer.mobile.vpn.UacVpnService

object VpnController {
    /** Connect: through Auto when it is on, else with the selected engine. */
    fun start(context: Context) {
        if (com.uacspoofer.mobile.simorgh.auto.AutoConnector.shouldHandle(context)) {
            com.uacspoofer.mobile.simorgh.auto.AutoConnector.start(context)
            return
        }
        startEngine(context)
    }

    /** Starts the service with whatever engine is selected right now. */
    fun startEngine(context: Context) {
        if (!com.uacspoofer.mobile.security.SignatureLock.engineStartAllowed(context)) return
        // One VPN at a time: the tunnel replaces Game DNS mode.
        if (com.uacspoofer.mobile.engine.gamedns.GameDnsVpnService.running.value != null) {
            com.uacspoofer.mobile.engine.gamedns.GameDnsVpnService.stop(context)
        }
        val intent = Intent(context, UacVpnService::class.java).setAction(UacVpnService.ACTION_CONNECT)
        ContextCompat.startForegroundService(context, intent)
    }

    fun stop(context: Context) {
        val intent = Intent(context, UacVpnService::class.java).setAction(UacVpnService.ACTION_DISCONNECT)
        context.startService(intent)
    }

    fun close(context: Context) {
        val intent = Intent(context, UacVpnService::class.java).setAction(UacVpnService.ACTION_CLOSE)
        context.startService(intent)
    }

    fun switchProfile(context: Context) {
        val intent = Intent(context, UacVpnService::class.java).setAction(UacVpnService.ACTION_SWITCH_PROFILE)
        context.startService(intent)
    }

    fun applyTorExit(context: Context) {
        val state = ConnectionStateStore.state.value
        if (state != ConnectionState.CONNECTED && state != ConnectionState.CONNECTING) return
        val intent = Intent(context, UacVpnService::class.java).setAction(UacVpnService.ACTION_APPLY_TOR_EXIT)
        context.startService(intent)
    }

    fun applyFoxyCountry(context: Context) {
        val state = ConnectionStateStore.state.value
        if (state != ConnectionState.CONNECTED) return
        val intent = Intent(context, UacVpnService::class.java).setAction(UacVpnService.ACTION_APPLY_FOXY_COUNTRY)
        context.startService(intent)
    }

    fun applyPowExit(context: Context) {
        val state = ConnectionStateStore.state.value
        if (state != ConnectionState.CONNECTED && state != ConnectionState.CONNECTING) return
        val intent = Intent(context, UacVpnService::class.java).setAction(UacVpnService.ACTION_APPLY_POW_EXIT)
        context.startService(intent)
    }

    fun selectDirectExit(context: Context, countryCode: String) {
        val store = DirectEngineStore.get(context)
        val current = store.snapshot()
        val next = current.copy(wireGuardOverDirect = true, exitCountryCode = countryCode).validated()
        if (next == current) return
        store.save(next)
        val state = ConnectionStateStore.state.value
        if (state != ConnectionState.CONNECTED && state != ConnectionState.CONNECTING) return
        val intent = Intent(context, UacVpnService::class.java).setAction(UacVpnService.ACTION_APPLY_DIRECT_EXIT)
        context.startService(intent)
    }

    fun applyNetworkGuard(context: Context) {
        val state = ConnectionStateStore.state.value
        val live = state == ConnectionState.CONNECTED ||
            state == ConnectionState.CONNECTING ||
            state == ConnectionState.DISCONNECTING ||
            NetworkGuardStore.blocking.value
        if (!live) return
        val intent = Intent(context, UacVpnService::class.java).setAction(UacVpnService.ACTION_APPLY_NETWORK_GUARD)
        context.startService(intent)
    }

    /** Rebuild routing so newly added/removed direct domains take effect without reconnect. */
    fun applyDirectWhitelist(context: Context) {
        if (ConnectionStateStore.state.value != ConnectionState.CONNECTED) return
        val intent = Intent(context, UacVpnService::class.java)
            .setAction(UacVpnService.ACTION_APPLY_DIRECT_WHITELIST)
        context.startService(intent)
    }
}
