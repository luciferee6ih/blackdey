package com.uacspoofer.mobile.simorgh.servers

import android.content.Context
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.chain.CoreInputStore
import com.uacspoofer.mobile.engine.v2.V2Engine
import com.uacspoofer.mobile.mci.XrayUnsupported
import com.uacspoofer.mobile.profiles.ProfileStore
import com.uacspoofer.mobile.profiles.ProxyProfile
import com.uacspoofer.mobile.profiles.ProxyProtocol

/**
 * The one place that decides which engine runs a personal config (a config the user added, or one
 * from a subscription or a free feed). The servers screen, its rows and the «connect» on each row
 * all ask here.
 *
 * Xray stays the default for every config it runs. A config Xray could not start (marked by
 * [XrayUnsupported] after a failed start) goes to the V2 engine when V2 reads it and its core's
 * add-on is installed ([V2Engine.canRun]).
 */
object ConfigEngine {
    fun engineFor(profile: ProxyProfile): EngineMode = engineFor(profile.protocol)

    @Suppress("UNUSED_PARAMETER")
    fun engineFor(protocol: ProxyProtocol): EngineMode = EngineMode.XRAY_CF

    /**
     * Xray, or V2 for a config Xray cannot run that V2 can. [xrayUnsupported] is
     * [XrayUnsupported.all] when the caller already holds it (a whole list at once).
     */
    fun engineFor(context: Context, profile: ProxyProfile, xrayUnsupported: Set<String>? = null): EngineMode {
        if (!xrayCannotRun(context, profile, xrayUnsupported)) return engineFor(profile)
        return if (runCatching { V2Engine.canRun(context, profile.rawUri) }.getOrDefault(false)) EngineMode.V2 else engineFor(profile)
    }

    /** True when Xray already failed to start this config's link. */
    fun xrayCannotRun(context: Context, profile: ProxyProfile, xrayUnsupported: Set<String>? = null): Boolean {
        if (profile.rawUri.isBlank()) return false
        val keys = xrayUnsupported ?: runCatching { XrayUnsupported.all(context) }.getOrDefault(emptySet())
        return XrayUnsupported.key(profile.rawUri) in keys
    }

    /**
     * Makes [id] the config V2 tries first. An id from the config list ([ProfileStore]) has its link
     * put on V2's own list first (once); any other id is taken as a V2 list id.
     */
    fun selectOnV2(context: Context, id: String) {
        val profile = runCatching { ProfileStore(context).snapshot().customProfiles.firstOrNull { it.id == id } }.getOrNull()
        if (profile == null) {
            V2Engine.select(context, id)
            return
        }
        handToV2(context, profile)?.let { V2Engine.select(context, it) }
    }

    /** Puts [profile]'s link on the V2 list (no duplicate) and returns its V2 id, or null when V2 cannot read it. */
    fun handToV2(context: Context, profile: ProxyProfile): String? {
        if (profile.rawUri.isBlank()) return null
        val entry = runCatching { V2Engine.parse(profile.rawUri).entries.firstOrNull() }.getOrNull() ?: return null
        val store = CoreInputStore.get(context)
        store.add(EngineMode.V2, listOf(entry.first to profile.name.ifBlank { entry.second }))
        return store.of(EngineMode.V2).items.firstOrNull { it.text == entry.first }?.id
    }
}
