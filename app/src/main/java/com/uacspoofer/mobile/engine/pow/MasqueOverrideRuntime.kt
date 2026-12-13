package com.uacspoofer.mobile.engine.pow

import android.content.Context
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress

/** Reads the phone's operator and turns [MasqueOverrides] into what the MASQUE core gets at connect time. */
internal object MasqueOverrideRuntime {
    private const val RESOLVE_TIMEOUT_MS = 6_000L

    /** Operator of the network the traffic leaves on (MCC-MNC of the data SIM, Wi-Fi counts as [MasqueOperator.OTHER]). */
    fun detectOperator(context: Context): MasqueOperator = runCatching {
        val identity = PowCarrier.radioIdentity(context)
        val sim = runCatching {
            val tm = context.getSystemService(TelephonyManager::class.java)
            val sub = SubscriptionManager.getDefaultDataSubscriptionId()
            val bound = if (sub >= 0) runCatching { tm?.createForSubscriptionId(sub) }.getOrNull() ?: tm else tm
            bound?.simOperator.orEmpty()
        }.getOrDefault("")
        MasqueOperator.classify(
            transport = identity.transport,
            networkOperator = identity.operatorCode,
            simOperator = sim,
            carrierClass = identity.carrierClass,
        )
    }.getOrDefault(MasqueOperator.OTHER)

    fun activeOperator(context: Context, settings: PowEngineSettings): MasqueOperator {
        val valid = settings.validated()
        val overrides = valid.masqueOverrides
        // Only touch the radio when neither picker is set by hand.
        val needsRadio = MasqueOperator.fromId(overrides.operator) == null &&
            valid.firewallProfile == PowCoreConfig.FIREWALL_AUTO
        val detected = if (needsRadio) detectOperator(context) else MasqueOperator.OTHER
        return MasqueOverrides.resolveOperator(overrides.operator, valid.firewallProfile, detected)
    }

    /** The user's firewall domain for the current operator, or null for the built-in SNI behaviour. */
    fun firewallSni(context: Context, settings: PowEngineSettings): String? {
        val overrides = settings.validated().masqueOverrides
        if (overrides.sniIrancell.isEmpty() && overrides.sniMci.isEmpty() &&
            overrides.sniRightel.isEmpty() && overrides.sniOther.isEmpty()
        ) {
            return null
        }
        return overrides.firewallSniFor(activeOperator(context, settings))
    }

    /** `forced_peer` for the user's custom address, or null (none set, or the name did not resolve). */
    suspend fun customPeer(settings: PowEngineSettings): String? {
        val valid = settings.validated()
        val overrides = valid.masqueOverrides
        if (!overrides.hasEndpoint) return null
        val preferV6 = valid.masqueIpVersion == "v6"
        // getAllByName blocks and ignores cancellation, so it runs detached and is abandoned on timeout.
        val lookup = CoroutineScope(Dispatchers.IO).async {
            MasqueOverrides.forcedPeerFor(overrides, preferV6) { host ->
                InetAddress.getAllByName(host).mapNotNull { it.hostAddress }
            }
        }
        val peer = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { lookup.await() }
        if (peer == null) lookup.cancel()
        if (peer == null) {
            AppLogRepository.warning(
                LogSource.POW,
                "Custom MASQUE address ${overrides.endpointHost} could not be resolved; using the built-in search",
            )
        }
        return peer
    }
}
