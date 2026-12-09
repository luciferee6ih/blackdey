package com.uacspoofer.mobile.engine.softether

import com.uacspoofer.mobile.engine.openvpn.OpenVpnGateList
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Parses and fetches the public VPN Gate CSV server list into [SoftEtherProfile] entries.
 *
 * Uses the same CSV columns (`*vpn_servers`) and 3-route fetch strategy (HTTPS, direct plain
 * HTTP/1.0, and DNS-over-HTTPS resolved plain HTTP/1.0) as [OpenVpnGateList].
 */
object SoftEtherGateList {
    const val GATE_HUB = "VPNGATE"
    const val GATE_USER = "vpn"
    const val GATE_PASS = "vpn"
    const val GATE_PORT = 443
    const val MAX_SERVERS = OpenVpnGateList.MAX_SERVERS

    private const val COLUMNS = 15
    private const val API_URL_TLS = "https://www.vpngate.net/api/iphone/"
    private const val API_HOST = "www.vpngate.net"
    private const val API_PATH = "/api/iphone/"
    private const val MAX_BYTES = 8 * 1024 * 1024

    /**
     * Pure parser for a VPN Gate `*vpn_servers` CSV into SoftEther TCP/443 profiles.
     * Malformed, truncated, or unconnectable rows are skipped.
     */
    fun parse(csv: String): List<SoftEtherProfile> {
        val out = LinkedHashMap<String, SoftEtherProfile>()
        for (raw in csv.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("*") || line.startsWith("#")) continue
            val p = line.split(',')
            if (p.size < COLUMNS) continue

            val hostName = p[0].trim()
            val ip = p[1].trim()
            if (hostName.isEmpty() || !isValidHost(ip)) continue

            val cc = p[6].trim().uppercase().takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
            val label = if (cc != null) "VPN Gate $hostName ($cc)" else "VPN Gate $hostName"

            if (ip in out) continue
            out[ip] = SoftEtherProfile(
                host = ip,
                port = GATE_PORT,
                hub = GATE_HUB,
                username = GATE_USER,
                password = GATE_PASS,
                transport = SoftEtherTransport.TCP,
                label = label,
            )
            if (out.size >= MAX_SERVERS) break
        }
        return out.values.toList()
    }

    /**
     * Blocking fetch of the live VPN Gate list across HTTPS, direct HTTP/1.0, and DoH-resolved
     * HTTP/1.0 routes. Returns an empty list if all routes fail.
     */
    fun fetch(): List<SoftEtherProfile> = fetchResult().getOrDefault(emptyList())

    fun fetchResult(): Result<List<SoftEtherProfile>> {
        val routes = listOf<Pair<String, () -> String>>(
            "https" to { get(API_URL_TLS) },
            "direct" to { plainGet(API_HOST, API_HOST) },
            "resolved" to { fetchViaResolvedIp() },
        )
        var lastError: Throwable? = null
        for ((route, attempt) in routes) {
            val csv = runCatching(attempt).onFailure {
                lastError = it
                AppLogRepository.debug(
                    LogSource.SERVICE,
                    "[SOFTETHER] VPN Gate fetch via $route failed: ${it.message.orEmpty().take(120)}",
                )
            }.getOrNull() ?: continue

            val parsed = parse(csv)
            if (parsed.isEmpty()) {
                AppLogRepository.debug(
                    LogSource.SERVICE,
                    "[SOFTETHER] VPN Gate fetch via $route returned no usable servers",
                )
                continue
            }
            AppLogRepository.info(
                LogSource.SERVICE,
                "[SOFTETHER] VPN Gate list fetched via $route: ${parsed.size} server(s)",
            )
            return Result.success(parsed)
        }
        AppLogRepository.warning(
            LogSource.SERVICE,
            "[SOFTETHER] VPN Gate fetch failed on every route",
            lastError,
        )
        return Result.failure(lastError ?: IllegalStateException("VPN Gate fetch failed"))
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private fun get(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").get().build()
        client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            val body = r.body ?: throw IllegalStateException("empty body")
            val source = body.source()
            source.request(MAX_BYTES + 1L)
            if (source.buffer.size > MAX_BYTES) throw IllegalStateException("answer too large")
            return checkList(source.buffer.readUtf8())
        }
    }

    private fun plainGet(address: String, host: String): String {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(address, 80), 12_000)
            socket.soTimeout = 30_000
            val request =
                "GET $API_PATH HTTP/1.0\r\nHost: $host\r\nUser-Agent: Mozilla/5.0\r\nAccept: */*\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().apply { write(request.toByteArray(Charsets.US_ASCII)); flush() }
            val raw = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            val input = socket.getInputStream()
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                raw.write(buf, 0, n)
                if (raw.size() > MAX_BYTES) throw IllegalStateException("answer too large")
            }
            return checkList(OpenVpnGateList.parseHttpResponse(raw.toByteArray()))
        }
    }

    private fun checkList(text: String): String {
        if (!text.contains("*vpn_servers")) throw IllegalStateException("not a VPN Gate list")
        return text
    }

    private fun fetchViaResolvedIp(): String {
        val addresses = resolveOverHttps(API_HOST)
        if (addresses.isEmpty()) throw IllegalStateException("DNS-over-HTTPS gave no address")
        var last: Throwable? = null
        for (ip in addresses) {
            runCatching { return plainGet(ip, API_HOST) }.onFailure { last = it }
        }
        throw IllegalStateException("no address answered", last)
    }

    private fun resolveOverHttps(host: String): List<String> {
        val endpoints = listOf(
            "https://8.8.8.8/resolve?name=$host&type=A",
            "https://cloudflare-dns.com/dns-query?name=$host&type=A",
            "https://dns.google/resolve?name=$host&type=A",
        )
        for (url in endpoints) {
            val ips = runCatching {
                val request = Request.Builder().url(url).header("Accept", "application/dns-json").get().build()
                client.newCall(request).execute().use { r ->
                    if (!r.isSuccessful) return@use emptyList<String>()
                    val answers = JSONObject(r.body?.string().orEmpty()).optJSONArray("Answer")
                        ?: return@use emptyList<String>()
                    (0 until answers.length()).mapNotNull { i ->
                        answers.optJSONObject(i)
                            ?.takeIf { it.optInt("type") == 1 }
                            ?.optString("data")
                            ?.takeIf { it.isNotBlank() && !it.startsWith("10.10.34.") }
                    }
                }
            }.getOrDefault(emptyList())
            if (ips.isNotEmpty()) return ips
        }
        return emptyList()
    }

    private fun isValidHost(host: String): Boolean {
        if (host.isEmpty() || host.length > 253) return false
        if (host.equals("IP", ignoreCase = true)) return false
        if (host.any { it.isWhitespace() || it == '@' || it == '/' || it == '?' || it == '#' }) return false
        if (host.all { it in '0'..'9' || it == '.' }) {
            val parts = host.split('.')
            if (parts.size != 4) return false
            return parts.all { part ->
                part.isNotEmpty() && part.length <= 3 && part.toIntOrNull()?.let { it in 0..255 } == true
            }
        }
        return true
    }
}
