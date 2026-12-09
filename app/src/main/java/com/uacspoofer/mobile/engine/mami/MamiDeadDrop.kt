// Ported from MLM VPN (github.com/mlmvpn, GPL-3.0), owner's friend project. Modified for Blackdey.
package com.uacspoofer.mobile.engine.mami

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Optional host discovery for the owner's own Mami service: if the configured base URL is dead,
 * the owner can publish the live host at one or more plain-text URLs (first non-empty line that
 * looks like a host wins). No third-party sources are bundled; the list comes from MamiConfig.
 */
object MamiDeadDrop {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    private val HOST_RE = Regex("^[A-Za-z0-9](?:[A-Za-z0-9.-]{0,200})\\.[A-Za-z]{2,24}$")

    /** The live API host from the owner's dead-drop URLs, or null if none reachable. */
    fun resolve(sources: List<String>): String? {
        for (src in sources) {
            try {
                val body = client.newCall(Request.Builder().url(src).get().build()).execute().use { res ->
                    if (res.isSuccessful) res.body?.string() else null
                } ?: continue
                body.lineSequence().map { it.trim() }.firstOrNull { HOST_RE.matches(it) }?.let { return it }
            } catch (_: Exception) {}
        }
        return null
    }
}
