package com.uacspoofer.mobile.logging

/**
 * Display-only renaming of internal engine labels to their real names. Engine code keeps the
 * original words (some messages are matched by prefix), so apply this only
 * where text reaches the screen or an exported file.
 */
internal object BrandText {
    // Real engine names on screen: only the internal labels are rewritten. Engine names match
    // EngineMode.label.
    private val map = linkedMapOf(
        "Tor / WebTunnel" to "Tor + WebTunnel",
        // The two engines that keep the word: listed first so "UAC" below never rewrites them.
        "WARP UAC" to "WARP UAC", "DIRECT UAC" to "DIRECT UAC",
        "UAC PoW" to "WARP UAC", "UAC Direct" to "DIRECT UAC",
        "PoW" to "WARP UAC", "POW" to "WARP UAC",
        "Aether" to "WARP", "AETHER" to "WARP",
        "Foxy" to "Firefox VPN", "FOXY" to "FIREFOX VPN",
        "UAC" to "Blackdey",
        // The old app name in log lines and error texts.
        "Simorgh" to "Blackdey", "SIMORGH" to "BLACKDEY", "سیمرغ" to "Blackdey",
    )
    private val regex = Regex(
        map.keys.joinToString("|", prefix = "(?<![A-Za-z0-9_./-])(", postfix = ")(?![A-Za-z0-9_/-])") { Regex.escape(it) },
    )

    fun apply(text: String): String =
        if (text.isEmpty()) text else regex.replace(text) { map[it.value] ?: it.value }
}
