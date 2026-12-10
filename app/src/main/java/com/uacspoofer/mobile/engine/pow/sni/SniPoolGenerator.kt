package com.uacspoofer.mobile.engine.pow.sni

import android.content.Context
import android.content.SharedPreferences
import com.uacspoofer.mobile.engine.scanner.CleanIpRanges
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.Locale

data class IpCidr(
    val network: ByteArray,
    val prefixLen: Int,
) {
    fun contains(address: InetAddress): Boolean {
        val bytes = address.address
        if (bytes.size != network.size) return false
        val maxBits = bytes.size * 8
        if (prefixLen !in 0..maxBits) return false
        val fullBytes = prefixLen / 8
        for (i in 0 until fullBytes) {
            if (bytes[i] != network[i]) return false
        }
        val remBits = prefixLen % 8
        if (remBits > 0) {
            val mask = (0xFF shl (8 - remBits)) and 0xFF
            if ((bytes[fullBytes].toInt() and mask) != (network[fullBytes].toInt() and mask)) {
                return false
            }
        }
        return true
    }
}

class SniPoolGenerator internal constructor(
    private val prefs: SharedPreferences? = null,
    private val cloudflareCidrs: List<IpCidr> = defaultCloudflareCidrs(),
    private val dnsResolver: (String) -> List<InetAddress> = ::defaultDnsLookup,
    private val remoteFetcher: (String) -> String? = ::defaultRemoteFetch,
    private val remoteUrl: String = REMOTE_SNI_URL,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun discoverPool(
        seedDomains: List<String> = SmartSniCandidates.DEFAULTS,
        timeoutMs: Long = DNS_TIMEOUT_MS,
    ): List<String> {
        val remoteDomains = loadRemoteDomains()
        val combined = LinkedHashSet<String>(seedDomains.size + remoteDomains.size)
        for (domain in seedDomains) {
            val clean = domain.trim().lowercase(Locale.US)
            if (SmartSniCandidates.isValidHostname(clean)) combined.add(clean)
        }
        for (domain in remoteDomains) {
            val clean = domain.trim().lowercase(Locale.US)
            if (SmartSniCandidates.isValidHostname(clean)) combined.add(clean)
        }
        return filterCloudflareDomains(combined.toList(), timeoutMs = timeoutMs)
    }

    suspend fun filterCloudflareDomains(
        domains: List<String>,
        timeoutMs: Long = DNS_TIMEOUT_MS,
    ): List<String> {
        if (domains.isEmpty() || cloudflareCidrs.isEmpty()) return emptyList()
        val cleanDomains = domains.asSequence()
            .map { it.trim().lowercase(Locale.US) }
            .filter { SmartSniCandidates.isValidHostname(it) }
            .distinct()
            .toList()
        if (cleanDomains.isEmpty()) return emptyList()

        val kept = withContext(ioDispatcher) {
            withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) {
                coroutineScope {
                    cleanDomains.map { domain ->
                        async {
                            val addrs = runCatching { dnsResolver(domain) }.getOrDefault(emptyList())
                            val matchesCf = addrs.any { addr -> isCloudflareAddress(addr) }
                            if (matchesCf) domain else null
                        }
                    }.awaitAll().filterNotNull()
                }
            }
        }
        return kept ?: emptyList()
    }

    fun isCloudflareAddress(address: InetAddress): Boolean =
        cloudflareCidrs.any { cidr -> cidr.contains(address) }

    internal suspend fun loadRemoteDomains(): List<String> {
        val url = remoteUrl.trim()
        if (url.isEmpty()) return emptyList()
        val cached = prefs?.getString(KEY_REMOTE_DOMAINS, null).orEmpty()
        val lastFetchAt = prefs?.getLong(KEY_REMOTE_AT, 0L) ?: 0L
        val now = clockMs()
        val due = lastFetchAt <= 0L || (now - lastFetchAt) >= REMOTE_REFRESH_INTERVAL_MS
        if (!due) {
            return SmartSniCandidates.parseCustomSnis(cached)
        }
        val fetched = withContext(ioDispatcher) {
            runCatching { remoteFetcher(url) }.getOrNull()
        }
        val parsed = fetched?.let { SmartSniCandidates.parseCustomSnis(it) }.orEmpty()
        prefs?.edit()?.apply {
            putLong(KEY_REMOTE_AT, now)
            if (parsed.isNotEmpty()) {
                putString(KEY_REMOTE_DOMAINS, parsed.joinToString(","))
            }
        }?.apply()
        return if (parsed.isNotEmpty()) parsed else SmartSniCandidates.parseCustomSnis(cached)
    }

    companion object {
        /** Optional remote candidate list URL; empty by default => remote fetch is skipped. */
        const val REMOTE_SNI_URL = ""
        const val DNS_TIMEOUT_MS = 2_000L
        const val REMOTE_REFRESH_INTERVAL_MS = 24L * 60L * 60L * 1000L
        private const val REMOTE_HTTP_TIMEOUT_MS = 3_000
        private const val MAX_REMOTE_BYTES = 64 * 1024
        private const val PREFS = "uac_pow_sni_pool_v1"
        private const val KEY_REMOTE_AT = "remote_at"
        private const val KEY_REMOTE_DOMAINS = "remote_domains"

        private val FALLBACK_CF_V4_CIDRS = listOf(
            "173.245.48.0/20",
            "103.21.244.0/22",
            "103.22.200.0/22",
            "103.31.4.0/22",
            "141.101.64.0/18",
            "108.162.192.0/18",
            "190.93.240.0/20",
            "188.114.96.0/20",
            "197.234.240.0/22",
            "198.41.128.0/17",
            "162.158.0.0/15",
            "104.16.0.0/13",
            "104.24.0.0/14",
            "172.64.0.0/13",
            "131.0.72.0/22",
        )

        private val FALLBACK_CF_V6_CIDRS = listOf(
            "2400:cb00::/32",
            "2606:4700::/32",
            "2803:f800::/32",
            "2405:b500::/32",
            "2405:8100::/32",
            "2a06:98c0::/29",
            "2c0f:f248::/32",
        )

        fun forContext(context: Context): SniPoolGenerator = SniPoolGenerator(
            prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
        )

        internal fun defaultCloudflareCidrs(): List<IpCidr> {
            val fromCleanIp = CleanIpRanges.V4.mapNotNull { entry ->
                ((entry as Any) as? String)?.let(::parseCidr)
            }
            // TODO: if CleanIpRanges.V4 is not List<String> or CleanIpRanges exposes an IPv6 CIDR
            //  list / direct Cloudflare IP membership helper, wire it directly here.
            val v4 = if (fromCleanIp.isNotEmpty()) {
                fromCleanIp
            } else {
                FALLBACK_CF_V4_CIDRS.mapNotNull(::parseCidr)
            }
            val v6 = FALLBACK_CF_V6_CIDRS.mapNotNull(::parseCidr)
            return v4 + v6
        }

        internal fun parseCidr(raw: String): IpCidr? {
            val trimmed = raw.trim()
            val slash = trimmed.indexOf('/')
            if (slash <= 0 || slash == trimmed.lastIndex) return null
            val host = trimmed.substring(0, slash).trim()
            val prefix = trimmed.substring(slash + 1).trim().toIntOrNull() ?: return null
            val bytes = parseNumericIpBytes(host) ?: return null
            val maxPrefix = bytes.size * 8
            if (prefix !in 0..maxPrefix) return null
            return IpCidr(network = bytes, prefixLen = prefix)
        }

        private fun parseNumericIpBytes(ip: String): ByteArray? {
            if ('.' in ip && ':' !in ip) {
                val parts = ip.split('.')
                if (parts.size != 4) return null
                val out = ByteArray(4)
                for (i in 0 until 4) {
                    val v = parts[i].toIntOrNull() ?: return null
                    if (v !in 0..255) return null
                    out[i] = v.toByte()
                }
                return out
            }
            if (':' in ip) {
                val validChars = ip.all { ch ->
                    ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F' || ch == ':' || ch == '.'
                }
                if (!validChars) return null
                return runCatching { InetAddress.getByName(ip).address }
                    .getOrNull()
                    ?.takeIf { it.size == 16 }
            }
            return null
        }

        private fun defaultDnsLookup(domain: String): List<InetAddress> =
            InetAddress.getAllByName(domain).toList()

        private fun defaultRemoteFetch(urlString: String): String? {
            val conn = (URL(urlString).openConnection() as? HttpURLConnection) ?: return null
            return try {
                conn.connectTimeout = REMOTE_HTTP_TIMEOUT_MS
                conn.readTimeout = REMOTE_HTTP_TIMEOUT_MS
                conn.instanceFollowRedirects = false
                conn.requestMethod = "GET"
                if (conn.responseCode !in 200..299) return null
                conn.inputStream.bufferedReader().use { reader ->
                    val buf = CharArray(MAX_REMOTE_BYTES)
                    val read = reader.read(buf)
                    if (read <= 0) "" else String(buf, 0, read)
                }
            } finally {
                conn.disconnect()
            }
        }
    }
}
