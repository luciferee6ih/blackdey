package com.uacspoofer.mobile.vpn

import com.uacspoofer.mobile.profiles.PhoneImportLan
import com.uacspoofer.mobile.settings.LanShareMode
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object JumpLink {
    private const val FRAGMENT_NAME = "Blackdey Jump"
    private const val ENCODED_FRAGMENT = "Blackdey%20Jump"

    fun forEndpoint(e: LanShareEndpoint): String? {
        if (!e.listening || e.mode != LanShareMode.SOCKS5) return null
        val address = e.address?.trim().orEmpty()
        if (!PhoneImportLan.isReachableLanIpv4(address)) return null
        if (!LanSharePolicy.isValidPort(e.port)) return null
        return "socks://$address:${e.port}#$ENCODED_FRAGMENT"
    }

    fun isJumpLink(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed.replace(" ", "%20")) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "socks" && scheme != "socks5") return false
        val host = uri.host?.trim()?.removePrefix("[")?.removeSuffix("]") ?: return false
        if (!PhoneImportLan.isReachableLanIpv4(host)) return false
        if (!LanSharePolicy.isValidPort(uri.port)) return false
        val fragment = uri.rawFragment?.let { raw ->
            runCatching {
                URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8.name())
            }.getOrDefault(raw)
        }?.trim().orEmpty()
        return fragment.equals(FRAGMENT_NAME, ignoreCase = true)
    }
}
