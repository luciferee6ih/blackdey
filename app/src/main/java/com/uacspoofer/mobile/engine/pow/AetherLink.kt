package com.uacspoofer.mobile.engine.pow

import android.content.Context
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.EngineModeStore
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Importer for the custom `aether://` config scheme, which configures the
 * aether/WARP-MASQUE engine (EngineMode.UAC_POW) rather than a proxy profile.
 *
 * Format:
 *   aether://HOST:PORT?protocol=masque&scan=balanced&ip=v4&transport=h3#NAME
 *
 * Mapping onto [PowEngineSettings]:
 *   protocol=masque  -> MASQUE outer leg        (outerTransport = "masque")
 *   transport=h3     -> HTTP/3                   (linkRecipe = masque-h3)
 *   transport=h2     -> HTTP/2                   (linkRecipe = masque-h2)
 *   ip=v4|v6|both    -> MASQUE IP family         (masqueIpVersion)
 *   scan=balanced    -> balanced scan mode       (scanMode, via normalizeScanMode)
 *   #NAME            -> display name of the imported config
 *
 * HOST:PORT is parsed and kept (a preferred MASQUE gateway hint); the WARP core
 * discovers endpoints on its own, so it is advisory and stored on the link, not
 * forced into settings.
 */
data class AetherLink(
    val host: String,
    val port: Int,
    val protocol: String,
    val scan: String,
    val ip: String,
    val transport: String,
    val name: String,
) {
    /** Returns [base] with the recognized scheme parameters applied, then validated. */
    fun applyTo(base: PowEngineSettings): PowEngineSettings {
        var s = base
        if (protocol.equals("masque", ignoreCase = true)) {
            s = s.copy(outerTransport = "masque")
        }
        when (transport.lowercase()) {
            "h3" -> s = s.copy(linkRecipe = PowCoreConfig.RECIPE_MASQUE_H3)
            "h2" -> s = s.copy(linkRecipe = PowCoreConfig.RECIPE_MASQUE_H2)
        }
        when (ip.lowercase()) {
            "v4", "v6", "both" -> s = s.copy(masqueIpVersion = ip.lowercase())
        }
        if (scan.isNotBlank()) {
            s = s.copy(scanMode = PowCoreConfig.normalizeScanMode(scan))
        }
        return s.validated()
    }

    companion object {
        const val SCHEME = "aether"

        fun isAetherLink(text: String): Boolean =
            text.trim().startsWith("$SCHEME://", ignoreCase = true)

        /** Parses an `aether://` link. Throws [IllegalArgumentException] on malformed input. */
        fun parse(raw: String): AetherLink {
            val text = raw.trim()
            require(isAetherLink(text)) { "Not an aether:// link" }
            val uri = runCatching { URI(text) }.getOrElse {
                throw IllegalArgumentException("Malformed aether:// link")
            }
            val host = uri.host?.trim()?.removePrefix("[")?.removeSuffix("]").orEmpty()
            require(host.isNotEmpty()) { "aether:// host is missing" }
            val port = if (uri.port == -1) 443 else uri.port
            require(port in 1..65535) { "aether:// port is invalid" }
            val query = parseQuery(uri.rawQuery)
            val name = decode(uri.rawFragment.orEmpty()).trim().ifBlank { "MASQUE • $host" }.take(80)
            return AetherLink(
                host = host,
                port = port,
                protocol = query["protocol"].orEmpty().trim(),
                scan = query["scan"].orEmpty().trim(),
                ip = query["ip"].orEmpty().trim(),
                transport = query["transport"].orEmpty().trim(),
                name = name,
            )
        }

        /**
         * Parses [raw], applies it to the WARP engine's saved settings, and selects
         * that engine. Returns the parsed link.
         */
        fun import(context: Context, raw: String): AetherLink {
            val link = parse(raw)
            val store = PowEngineStore.get(context)
            store.save(link.applyTo(store.snapshot()))
            EngineModeStore.get(context).setMode(EngineMode.UAC_POW)
            return link
        }

        private fun parseQuery(raw: String?): Map<String, String> {
            if (raw.isNullOrBlank()) return emptyMap()
            return raw.split('&').mapNotNull { part ->
                if (part.isBlank()) return@mapNotNull null
                val i = part.indexOf('=')
                if (i < 0) decode(part).lowercase() to "" else decode(part.substring(0, i)).lowercase() to decode(part.substring(i + 1))
            }.toMap()
        }

        private fun decode(value: String): String =
            runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)
    }
}
