package com.uacspoofer.mobile.simorgh.servers

import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.profiles.ProxyProfile
import com.uacspoofer.mobile.profiles.ProxyProtocol

/**
 * The one place that decides which engine runs a personal config (a config the user added, or one
 * from a subscription or a free feed). The servers screen, its rows and the «connect» on each row
 * all ask here, so moving configs to another engine later is a change to this file only.
 *
 * Today every config runs on Xray.
 */
object ConfigEngine {
    fun engineFor(profile: ProxyProfile): EngineMode = engineFor(profile.protocol)

    @Suppress("UNUSED_PARAMETER")
    fun engineFor(protocol: ProxyProtocol): EngineMode = EngineMode.XRAY_CF
}
