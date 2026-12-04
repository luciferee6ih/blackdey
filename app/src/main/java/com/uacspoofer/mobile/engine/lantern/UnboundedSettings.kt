package com.uacspoofer.mobile.engine.lantern

/**
 * Lantern Unbounded (consumer) settings. The standalone consumer of getlantern/unbounded serves a
 * loopback SOCKS5 and needs two addresses: the signaling server ("freddie") that matches it with
 * volunteer WebRTC peers, and the egress server the peers relay to. Both belong to whoever runs
 * the swarm (the project's private-swarm setup: an egress in SOCKS5 mode, a signaling server and
 * volunteers who open a web page). Nothing is preset: Lantern's own production swarm hands its
 * apps a config and credentials from Lantern's account API, which this app does not use.
 */
object UnboundedSettings {
    const val FIELD_FREDDIE = "freddie"
    const val FIELD_EGRESS = "egress"

    /** Null when usable, else what is wrong (Persian, shown on the page and in the log). */
    fun problem(freddie: String, egress: String): String? = when {
        freddie.isBlank() || egress.isBlank() -> "نشانی سرور هماهنگ‌کننده (freddie) و سرور خروجی (egress) را وارد کنید"
        !freddie.startsWith("https://") && !freddie.startsWith("http://") -> "نشانی freddie باید با https:// شروع شود"
        !egress.startsWith("wss://") && !egress.startsWith("ws://") && !egress.startsWith("https://") -> "نشانی egress باید با wss:// شروع شود"
        else -> null
    }

    fun key(freddie: String, egress: String): String = "unbounded:" + (freddie.trim() + "|" + egress.trim()).hashCode().toUInt().toString(16)
}
