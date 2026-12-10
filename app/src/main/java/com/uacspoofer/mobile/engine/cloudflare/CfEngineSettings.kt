package com.uacspoofer.mobile.engine.cloudflare

import android.content.Context
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

enum class CfConnectionType(val id: String, val labelFa: String) {
    VLESS("vless", "VLESS (HTTPS)"),
    WARP("warp", "WARP");

    companion object {
        fun fromId(raw: String?): CfConnectionType =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: VLESS
    }
}

enum class CfVlessVariant(val id: String, val labelFa: String) {
    NORMAL("normal", "عادی"),
    FRAGMENT("fragment", "فرگمنت (Fragment)");

    companion object {
        fun fromId(raw: String?): CfVlessVariant =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: NORMAL
    }
}

enum class CfWarpVariant(val id: String, val labelFa: String) {
    NORMAL("normal", "عادی"),
    OBFUSCATED("obfuscated", "ضد فیلتر (Noise)");

    companion object {
        fun fromId(raw: String?): CfWarpVariant =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: NORMAL
    }
}

enum class CfExitMode(val id: String, val labelFa: String) {
    SELF("self", "خود اتصال"),
    PSIPHON("psiphon", "Psiphon"),
    TOR("tor", "Tor"),
    CHAIN("chain", "پروکسی زنجیره‌ای");

    companion object {
        fun fromId(raw: String?): CfExitMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: SELF
    }
}

data class CfWarpAccount(
    val privateKey: String,
    val publicKey: String,
    val ipv6: String,
    val reserved: List<Int> = listOf(0, 0, 0),
) {
    /** Never print the private key. */
    override fun toString(): String = "CfWarpAccount(ipv6=$ipv6, reserved=$reserved)"
}

data class CfVlessParsedLink(
    val host: String,
    val uuid: String,
    val path: String,
    val port: Int,
    val sni: String?,
)

data class CfChainParsedLink(
    val protocol: String,
    val host: String,
    val port: Int,
    val userInfo: String,
    val query: Map<String, String>,
    val name: String,
) {
    fun canChainOver(type: CfConnectionType): Boolean =
        !(type == CfConnectionType.VLESS && (protocol == "wireguard" || protocol == "wg"))
}

data class CfEngineSettings(
    val connectionType: CfConnectionType = CfConnectionType.VLESS,
    val vlessVariant: CfVlessVariant = CfVlessVariant.NORMAL,
    val warpVariant: CfWarpVariant = CfWarpVariant.NORMAL,
    val exitMode: CfExitMode = CfExitMode.SELF,
    /** Empty string = any region ("هر منطقه"), else 2-letter uppercase ISO code. */
    val exitRegion: String = "",
    // VLESS fields
    val workerHost: String = "",
    val uuid: String = "",
    val wsPath: String = "",
    /** TLS SNI; empty means the worker host. */
    val sni: String = "",
    val cleanIps: List<String> = DEFAULT_CLEAN_IPS,
    val ports: List<Int> = listOf(443),
    val tlsFingerprint: String = "chrome",
    // WARP fields
    val warpAccount: CfWarpAccount? = null,
    val warpEndpoints: List<String> = DEFAULT_WARP_ENDPOINTS,
    val warpKeepAlive: Int = 10,
    val warpEnableReserved: Boolean = false,
    // Chain proxy exit link (vless://, vmess://, trojan://, ss://, socks://)
    val chainProxyLink: String = "",
    /**
     * WARP over VLESS: with [connectionType] WARP, every WARP (WireGuard) outbound dials through
     * the VLESS outbound built from the worker fields above instead of the network directly.
     */
    val warpOverVless: Boolean = false,
) {
    /** Never leak UUID or WARP private key. */
    override fun toString(): String =
        "CfEngineSettings(type=$connectionType, overVless=$warpOverVless, exit=$exitMode, region=$exitRegion, host=$workerHost)"

    companion object {
        val HTTPS_PORTS = listOf(443, 8443, 2053, 2083, 2087, 2096)
        val DEFAULT_CLEAN_IPS = listOf("104.17.148.22", "104.17.147.22")
        val DEFAULT_WARP_ENDPOINTS = listOf("162.159.192.1:2408", "162.159.193.1:2408")

        /** Supported exit regions for Psiphon / Tor exits (ISO 3166-1 alpha-2). */
        val EXIT_REGIONS = listOf(
            "AT", "AU", "BE", "BG", "CA", "CH", "CZ", "DE", "DK", "EE",
            "ES", "FI", "FR", "GB", "HR", "HU", "IE", "IN", "IT", "JP",
            "LV", "NL", "NO", "PL", "PT", "RO", "RS", "SE", "SG", "SK", "US",
        )

        private const val PREFS = "cf_engine_prefs_v1"
        private const val SECRET_UUID = "vless_uuid"
        private const val SECRET_API_TOKEN = "cf_api_token"
        private const val SECRET_WARP_PRIV = "warp_private_key"

        private val UUID_REGEX =
            Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        fun isValidRegion(code: String): Boolean {
            val clean = code.trim().uppercase(Locale.US)
            return clean.isEmpty() || clean in EXIT_REGIONS
        }

        fun normalizeRegion(code: String?): String {
            val clean = code?.trim()?.uppercase(Locale.US).orEmpty()
            return if (clean in EXIT_REGIONS) clean else ""
        }

        fun isValidUuid(raw: String): Boolean = UUID_REGEX.matches(raw.trim())

        fun parseVlessLink(raw: String): CfVlessParsedLink {
            val trimmed = raw.trim()
            require(trimmed.startsWith("vless://", ignoreCase = true)) {
                "لینک باید با vless:// شروع شود"
            }
            val uri = runCatching { URI(trimmed) }.getOrElse {
                throw IllegalArgumentException("فرمت لینک VLESS نامعتبر است")
            }
            val uuid = decode(uri.rawUserInfo.orEmpty()).trim()
            require(isValidUuid(uuid)) { "UUID در لینک نامعتبر است" }
            val query = parseQuery(uri.rawQuery.orEmpty())
            val rawHost = uri.host?.removeSurrounding("[", "]")?.trim().orEmpty()
            val workerHost = query["host"]?.trim()?.takeIf { it.isNotEmpty() }
                ?: query["sni"]?.trim()?.takeIf { it.isNotEmpty() }
                ?: rawHost
            require(workerHost.isNotEmpty()) { "آدرس میزبان (host) در لینک نیست" }
            val port = uri.port.takeIf { it in 1..65535 } ?: 443
            val rawPath = query["path"]?.trim().orEmpty()
            val cleanPath = rawPath.substringBefore('?').trim()
            val sni = query["sni"]?.trim()?.takeIf { it.isNotEmpty() }
            return CfVlessParsedLink(
                host = workerHost,
                uuid = uuid,
                path = cleanPath,
                port = port,
                sni = sni,
            )
        }

        fun parseChainLink(raw: String): CfChainParsedLink {
            val trimmed = raw.trim()
            require(trimmed.isNotEmpty()) { "لینک پروکسی زنجیره‌ای خالی است" }
            val scheme = trimmed.substringBefore("://", "").lowercase(Locale.US)
            val supported = setOf("vless", "vmess", "trojan", "ss", "socks", "socks5", "wireguard", "wg")
            require(scheme in supported) { "پروتکل پشتیبانی نمی‌شود: $scheme" }
            if (scheme == "vmess") {
                return parseVmessChain(trimmed)
            }
            val uri = runCatching { URI(trimmed) }.getOrElse {
                throw IllegalArgumentException("فرمت لینک زنجیره‌ای نامعتبر است")
            }
            val host = uri.host?.removeSurrounding("[", "]")?.trim().orEmpty()
            val port = uri.port
            require(host.isNotEmpty() && port in 1..65535) { "آدرس یا پورت لینک زنجیره‌ای نامعتبر است" }
            val name = decode(uri.rawFragment.orEmpty()).ifBlank { host }
            return CfChainParsedLink(
                protocol = if (scheme == "socks5") "socks" else scheme,
                host = host,
                port = port,
                userInfo = decode(uri.rawUserInfo.orEmpty()),
                query = parseQuery(uri.rawQuery.orEmpty()),
                name = name,
            )
        }

        private fun parseVmessChain(link: String): CfChainParsedLink {
            val payload = link.substringAfter("://").trim()
            val decoded = runCatching {
                val pad = payload.replace('-', '+').replace('_', '/')
                val padded = pad + "=".repeat((4 - pad.length % 4) % 4)
                String(java.util.Base64.getDecoder().decode(padded), Charsets.UTF_8)
            }.getOrElse { throw IllegalArgumentException("لینک vmess نامعتبر است") }
            val json = JSONObject(decoded)
            val host = json.optString("add").trim()
            val port = json.optInt("port", 0)
            val id = json.optString("id").trim()
            require(host.isNotEmpty() && port in 1..65535 && id.isNotEmpty()) {
                "فیلدهای اصلی vmess ناقص است"
            }
            val q = mutableMapOf<String, String>()
            json.optString("net").takeIf { it.isNotBlank() }?.let { q["type"] = it }
            json.optString("tls").takeIf { it.isNotBlank() && it != "none" }?.let { q["security"] = it }
            json.optString("host").takeIf { it.isNotBlank() }?.let { q["host"] = it }
            json.optString("path").takeIf { it.isNotBlank() }?.let { q["path"] = it }
            json.optString("sni").takeIf { it.isNotBlank() }?.let { q["sni"] = it }
            json.optString("fp").takeIf { it.isNotBlank() }?.let { q["fp"] = it }
            return CfChainParsedLink(
                protocol = "vmess",
                host = host,
                port = port,
                userInfo = id,
                query = q,
                name = json.optString("ps").ifBlank { host },
            )
        }

        fun loadApiToken(context: Context): String = CfSecretBox.get(context, SECRET_API_TOKEN)

        fun saveApiToken(context: Context, token: String?) = CfSecretBox.put(context, SECRET_API_TOKEN, token)

        fun load(context: Context): CfEngineSettings {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val uuid = CfSecretBox.get(context, SECRET_UUID)
            val warpPriv = CfSecretBox.get(context, SECRET_WARP_PRIV)
            val warpPub = prefs.getString("warp_pub", "").orEmpty()
            val warpIpv6 = prefs.getString("warp_ipv6", "").orEmpty()
            val warpReserved = prefs.getString("warp_reserved", "0,0,0").orEmpty()
                .split(',').mapNotNull { it.trim().toIntOrNull() }
                .let { if (it.size == 3) it else listOf(0, 0, 0) }
            val warpAccount = if (warpPriv.isNotEmpty() && warpPub.isNotEmpty() && warpIpv6.isNotEmpty()) {
                CfWarpAccount(warpPriv, warpPub, warpIpv6, warpReserved)
            } else {
                null
            }
            val cleanIps = readStringList(prefs.getString("clean_ips", null)).ifEmpty { DEFAULT_CLEAN_IPS }
            val ports = readIntList(prefs.getString("ports", null)).filter { it in HTTPS_PORTS }.ifEmpty { listOf(443) }
            val warpEndpoints = readStringList(prefs.getString("warp_endpoints", null)).ifEmpty { DEFAULT_WARP_ENDPOINTS }

            return CfEngineSettings(
                connectionType = CfConnectionType.fromId(prefs.getString("conn_type", null)),
                vlessVariant = CfVlessVariant.fromId(prefs.getString("vless_variant", null)),
                warpVariant = CfWarpVariant.fromId(prefs.getString("warp_variant", null)),
                exitMode = CfExitMode.fromId(prefs.getString("exit_mode", null)),
                exitRegion = normalizeRegion(prefs.getString("exit_region", "")),
                workerHost = prefs.getString("worker_host", "").orEmpty().trim(),
                uuid = uuid,
                wsPath = prefs.getString("ws_path", "").orEmpty().trim(),
                sni = prefs.getString("sni", "").orEmpty().trim(),
                cleanIps = cleanIps,
                ports = ports,
                tlsFingerprint = prefs.getString("tls_fp", "chrome").orEmpty().ifBlank { "chrome" },
                warpAccount = warpAccount,
                warpEndpoints = warpEndpoints,
                warpKeepAlive = prefs.getInt("warp_keepalive", 10).coerceIn(0, 120),
                warpEnableReserved = prefs.getBoolean("warp_enable_reserved", false),
                chainProxyLink = prefs.getString("chain_link", "").orEmpty().trim(),
                warpOverVless = prefs.getBoolean("warp_over_vless", false),
            )
        }

        fun save(context: Context, settings: CfEngineSettings) {
            require(isValidRegion(settings.exitRegion)) { "Invalid exit region: ${settings.exitRegion}" }
            CfSecretBox.put(context, SECRET_UUID, settings.uuid)
            CfSecretBox.put(context, SECRET_WARP_PRIV, settings.warpAccount?.privateKey)
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString("conn_type", settings.connectionType.id)
                .putString("vless_variant", settings.vlessVariant.id)
                .putString("warp_variant", settings.warpVariant.id)
                .putString("exit_mode", settings.exitMode.id)
                .putString("exit_region", normalizeRegion(settings.exitRegion))
                .putString("worker_host", settings.workerHost.trim())
                .putString("ws_path", settings.wsPath.trim())
                .putString("sni", settings.sni.trim())
                .putString("clean_ips", JSONArray(settings.cleanIps).toString())
                .putString("ports", JSONArray(settings.ports.filter { it in HTTPS_PORTS }.ifEmpty { listOf(443) }).toString())
                .putString("tls_fp", settings.tlsFingerprint.trim().ifBlank { "chrome" })
                .putString("warp_pub", settings.warpAccount?.publicKey.orEmpty())
                .putString("warp_ipv6", settings.warpAccount?.ipv6.orEmpty())
                .putString("warp_reserved", settings.warpAccount?.reserved?.joinToString(",") ?: "0,0,0")
                .putString("warp_endpoints", JSONArray(settings.warpEndpoints).toString())
                .putInt("warp_keepalive", settings.warpKeepAlive)
                .putBoolean("warp_enable_reserved", settings.warpEnableReserved)
                .putString("chain_link", settings.chainProxyLink.trim())
                .putBoolean("warp_over_vless", settings.warpOverVless)
                .apply()
        }

        private fun parseQuery(raw: String): Map<String, String> =
            raw.split('&').filter { it.contains('=') }.associate {
                decode(it.substringBefore('=')).lowercase(Locale.US) to decode(it.substringAfter('='))
            }

        private fun decode(s: String): String =
            runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

        private fun readStringList(json: String?): List<String> = runCatching {
            val arr = JSONArray(json ?: return emptyList())
            List(arr.length()) { arr.optString(it).trim() }.filter { it.isNotEmpty() }
        }.getOrDefault(emptyList())

        private fun readIntList(json: String?): List<Int> = runCatching {
            val arr = JSONArray(json ?: return emptyList())
            List(arr.length()) { arr.optInt(it, -1) }.filter { it > 0 }
        }.getOrDefault(emptyList())
    }
}

