package com.uacspoofer.mobile.engine.direct

import com.uacspoofer.mobile.vpn.AdaptiveDnsResolver
import com.uacspoofer.mobile.vpn.AdaptiveDnsResolvers
import com.uacspoofer.mobile.vpn.SocksDnsProbe
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

internal data class DirectDnsSelection(
    val resolver: AdaptiveDnsResolver,
    val latencyMs: Long,
    val hasWorkingIpv6: Boolean = false,
    val secondaryResolver: AdaptiveDnsResolver? = null,
)

internal class DirectDnsSelector(
    private val dnsProbe: SocksDnsProbe,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val ipv6Probe: (() -> Boolean)? = null,
) {
    private data class CachedDnsEntry(val response: ByteArray, val expiresAtMs: Long)

    private val responseCache = ConcurrentHashMap<String, CachedDnsEntry>()

    suspend fun select(proxy: Proxy): DirectDnsSelection? = coroutineScope {
        val ipv6Deferred = async(Dispatchers.IO) { detectWorkingIpv6(proxy) }
        val ranked = resolvers.map { resolver ->
            async {
                var total = 0L
                for (host in probeHosts) {
                    val elapsed = runInterruptible(Dispatchers.IO) { probe(resolver, proxy, host) }
                        ?: return@async null
                    total += elapsed
                }
                resolver to (total / probeHosts.size)
            }
        }.awaitAll().filterNotNull().sortedBy { it.second }
        val workingIpv6 = ipv6Deferred.await()
        val primary = ranked.firstOrNull() ?: return@coroutineScope null
        val secondary = ranked.getOrNull(1)?.first
        DirectDnsSelection(
            resolver = primary.first,
            latencyMs = primary.second,
            hasWorkingIpv6 = workingIpv6,
            secondaryResolver = secondary,
        )
    }

    /**
     * Queries up to 2 DoH resolvers in parallel (through [proxy], e.g. the fragmenting outbound),
     * backed by a local TTL cache.
     */
    suspend fun queryParallel(
        host: String,
        proxy: Proxy,
        preferredResolvers: List<AdaptiveDnsResolver> = resolvers,
        qType: Int = 1,
    ): ByteArray? = coroutineScope {
        val cacheKey = "${host.lowercase()}:$qType"
        val now = clockMs()
        val cached = responseCache[cacheKey]
        if (cached != null && cached.expiresAtMs > now) {
            return@coroutineScope cached.response.copyOf()
        } else if (cached != null) {
            responseCache.remove(cacheKey, cached)
        }

        val candidates = preferredResolvers.distinctBy { it.id }.take(2)
        if (candidates.isEmpty()) return@coroutineScope null
        val channel = Channel<ByteArray?>(candidates.size)
        val group = launch {
            for (resolver in candidates) {
                launch {
                    val resp = runInterruptible(Dispatchers.IO) { queryDoh(resolver, proxy, host, qType) }
                    channel.trySend(resp)
                }
            }
        }
        var winner: ByteArray? = null
        repeat(candidates.size) {
            val result = channel.receive()
            if (result != null && winner == null) {
                winner = result
                group.cancelChildren()
                group.cancel()
                cacheResponse(cacheKey, result, qType)
                return@repeat
            }
        }
        group.cancel()
        channel.close()
        winner
    }

    fun clearCache() {
        responseCache.clear()
    }

    fun detectWorkingIpv6(proxy: Proxy = Proxy.NO_PROXY): Boolean {
        ipv6Probe?.let { return runCatching { it() }.getOrDefault(false) }
        val hasGlobalLocalIpv6 = hasGlobalIpv6Interface()
        if (!hasGlobalLocalIpv6 && proxy == Proxy.NO_PROXY) return false
        return resolvers.take(2).any { resolver ->
            runCatching { queryDoh(resolver, proxy, probeHosts.first(), qType = 28) != null }
                .getOrDefault(false)
        } && (hasGlobalLocalIpv6 || proxy != Proxy.NO_PROXY)
    }

    private fun cacheResponse(cacheKey: String, response: ByteArray, qType: Int) {
        if (responseCache.size >= MAX_CACHE_ENTRIES) {
            val now = clockMs()
            responseCache.entries.removeIf { it.value.expiresAtMs <= now }
            if (responseCache.size >= MAX_CACHE_ENTRIES) {
                responseCache.keys.firstOrNull()?.let { responseCache.remove(it) }
            }
        }
        val ttlSec = extractMinTtlSeconds(response, qType).coerceIn(MIN_CACHE_TTL_SEC, MAX_CACHE_TTL_SEC)
        responseCache[cacheKey] = CachedDnsEntry(response.copyOf(), clockMs() + ttlSec * 1000L)
    }

    private fun probe(resolver: AdaptiveDnsResolver, proxy: Proxy, host: String): Long? = runCatching {
        val started = System.nanoTime()
        val response = queryDoh(resolver, proxy, host, qType = 1) ?: return null
        val cacheKey = "${host.lowercase()}:1"
        cacheResponse(cacheKey, response, 1)
        ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
    }.getOrNull()

    private fun queryDoh(
        resolver: AdaptiveDnsResolver,
        proxy: Proxy,
        host: String,
        qType: Int,
    ): ByteArray? = runCatching {
        // A zero ID follows RFC 8484's recommendation for cache-friendly queries.
        val query = if (qType == 1) dnsProbe.buildDnsQuery(0, host) else buildDnsQuery(0, host, qType)
        val conn = URL(resolver.url).openConnection(proxy) as HttpsURLConnection
        try {
            conn.connectTimeout = 2_500
            conn.readTimeout = 2_500
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Accept", "application/dns-message")
            conn.setRequestProperty("Content-Type", "application/dns-message")
            conn.setFixedLengthStreamingMode(query.size)
            conn.outputStream.use { it.write(query) }
            if (conn.responseCode != 200 ||
                !conn.contentType.orEmpty().substringBefore(';').trim().equals("application/dns-message", true)
            ) return null
            val response = conn.inputStream.use { input ->
                val bytes = ByteArray(4_097)
                var count = 0
                while (count < bytes.size) {
                    val size = input.read(bytes, count, bytes.size - count)
                    if (size < 0) break
                    count += size
                }
                bytes.copyOf(count)
            }
            val valid = if (qType == 28) {
                answersWithPublicIpv6(query, response)
            } else {
                answersWithPublicIpv4(query, response)
            }
            if (!valid) return null
            response
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    companion object {
        private const val MIN_CACHE_TTL_SEC = 30L
        private const val MAX_CACHE_TTL_SEC = 300L
        private const val MAX_CACHE_ENTRIES = 512
        private val probeHosts = listOf("www.google.com", "m.youtube.com")
        private val resolvers = AdaptiveDnsResolvers.all + listOf(
            AdaptiveDnsResolver("rethink-sky", "ReThinkDNS Sky", "https://sky.rethinkdns.com/dns-query", emptyMap()),
            AdaptiveDnsResolver("rethink-max", "ReThinkDNS Max", "https://max.rethinkdns.com/dns-query", emptyMap()),
        )

        internal fun hasGlobalIpv6Interface(): Boolean = runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return false
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet6Address &&
                        !addr.isAnyLocalAddress &&
                        !addr.isLoopbackAddress &&
                        !addr.isLinkLocalAddress &&
                        !addr.isSiteLocalAddress &&
                        !addr.isMulticastAddress
                    ) {
                        val firstByte = addr.address[0].toInt() and 0xff
                        // Global unicast 2000::/3
                        if ((firstByte and 0xe0) == 0x20) return true
                    }
                }
            }
            false
        }.getOrDefault(false)

        internal fun buildDnsQuery(id: Int, host: String, qType: Int): ByteArray {
            val labels = host.trimEnd('.').split('.').filter { it.isNotEmpty() }
            val qnameSize = labels.sumOf { 1 + it.toByteArray(Charsets.UTF_8).size } + 1
            val buf = ByteBuffer.allocate(12 + qnameSize + 4)
            buf.putShort(id.toShort())
            buf.putShort(0x0100.toShort()) // standard recursive query
            buf.putShort(1) // QDCOUNT
            buf.putShort(0) // ANCOUNT
            buf.putShort(0) // NSCOUNT
            buf.putShort(0) // ARCOUNT
            for (label in labels) {
                val bytes = label.toByteArray(Charsets.UTF_8)
                buf.put(bytes.size.toByte())
                buf.put(bytes)
            }
            buf.put(0)
            buf.putShort(qType.toShort())
            buf.putShort(1) // IN
            return buf.array()
        }

        internal fun extractMinTtlSeconds(response: ByteArray, qType: Int): Long = runCatching {
            val dns = ByteBuffer.wrap(response)
            dns.position(6)
            val answers = dns.short.toInt() and 0xffff
            dns.position(12)
            skipName(dns)
            dns.short // QTYPE
            dns.short // QCLASS
            var minTtl = MAX_CACHE_TTL_SEC
            repeat(answers) {
                skipName(dns)
                val type = dns.short.toInt()
                dns.short // CLASS
                val ttl = (dns.int.toLong() and 0xffffffffL)
                val length = dns.short.toInt() and 0xffff
                if (type == qType && ttl > 0L) {
                    minTtl = minOf(minTtl, ttl)
                }
                dns.position(dns.position() + length)
            }
            minTtl
        }.getOrDefault(MIN_CACHE_TTL_SEC)

        internal fun answersWithPublicIpv4(query: ByteArray, response: ByteArray): Boolean = runCatching {
            if (response.size !in query.size..4_096) return false
            val dns = ByteBuffer.wrap(response)
            if (dns.short != ByteBuffer.wrap(query).short) return false
            val flags = dns.short.toInt() and 0xffff
            if (flags and 0xfa0f != 0x8000 || dns.short.toInt() != 1) return false
            val answers = dns.short.toInt() and 0xffff
            if (!(12 until query.size).all { query[it] == response[it] }) return false
            dns.position(query.size)
            repeat(answers) {
                skipName(dns)
                val type = dns.short.toInt()
                val dnsClass = dns.short.toInt()
                dns.int // TTL
                val length = dns.short.toInt() and 0xffff
                if (type == 1 && dnsClass == 1 && length == 4) {
                    val bytes = ByteArray(4).also { dns.get(it) }
                    val addr = InetAddress.getByAddress(bytes)
                    if (!addr.isAnyLocalAddress && !addr.isLoopbackAddress && !addr.isLinkLocalAddress &&
                        !addr.isSiteLocalAddress && !addr.isMulticastAddress && (bytes[0].toInt() and 0xff) in 1..223
                    ) return true
                } else {
                    dns.position(dns.position() + length)
                }
            }
            false
        }.getOrDefault(false)

        internal fun answersWithPublicIpv6(query: ByteArray, response: ByteArray): Boolean = runCatching {
            if (response.size !in query.size..4_096) return false
            val dns = ByteBuffer.wrap(response)
            if (dns.short != ByteBuffer.wrap(query).short) return false
            val flags = dns.short.toInt() and 0xffff
            if (flags and 0xfa0f != 0x8000 || dns.short.toInt() != 1) return false
            val answers = dns.short.toInt() and 0xffff
            if (!(12 until query.size).all { query[it] == response[it] }) return false
            dns.position(query.size)
            repeat(answers) {
                skipName(dns)
                val type = dns.short.toInt()
                val dnsClass = dns.short.toInt()
                dns.int // TTL
                val length = dns.short.toInt() and 0xffff
                if (type == 28 && dnsClass == 1 && length == 16) {
                    val bytes = ByteArray(16).also { dns.get(it) }
                    val addr = InetAddress.getByAddress(bytes)
                    if (!addr.isAnyLocalAddress && !addr.isLoopbackAddress && !addr.isLinkLocalAddress &&
                        !addr.isSiteLocalAddress && !addr.isMulticastAddress && (bytes[0].toInt() and 0xe0) == 0x20
                    ) return true
                } else {
                    dns.position(dns.position() + length)
                }
            }
            false
        }.getOrDefault(false)

        private fun skipName(dns: ByteBuffer) {
            while (true) {
                val length = dns.get().toInt() and 0xff
                if (length == 0) return
                if (length and 0xc0 == 0xc0) {
                    val target = (length and 0x3f) * 256 + (dns.get().toInt() and 0xff)
                    require(target < dns.position() - 2)
                    return
                }
                require(length <= 63)
                dns.position(dns.position() + length)
            }
        }
    }
}
