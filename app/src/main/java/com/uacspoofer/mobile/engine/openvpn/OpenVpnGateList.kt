package com.uacspoofer.mobile.engine.openvpn

import android.content.Context
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.profiles.Base64Codec
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * The built-in servers of the OpenVPN engine: the public VPN Gate list (volunteer relays run for
 * the VPN Gate academic project of the University of Tsukuba, https://www.vpngate.net/). Its API
 * answers a CSV (`*vpn_servers`, one server per row, the last column a complete inline `.ovpn`
 * in base64), so the engine connects on first use with nothing imported.
 *
 * Two sources, newest first:
 *  1. the copy of the last successful refresh (`files/openvpn/vpngate.csv`);
 *  2. the list bundled in the APK (`assets/vpngate/servers.csv`).
 * [refresh] fetches the live list from the VPN Gate API: over https, then over its plain http
 * address, then (where the ISP poisons DNS for www.vpngate.net) by an address resolved over
 * DNS-over-HTTPS with the real Host header. The app forbids cleartext in its HTTP stack, so the
 * two http routes are a bare HTTP/1.0 request on a socket, for this one public list only.
 *
 * Each server gets a stable id from its endpoint and client certificate, so its last result (kept
 * in [OpenVpnStore]) survives a refresh that still lists it. The list is never written to the
 * encrypted store, and the user's own profiles are always ranked before it.
 */
object OpenVpnGateList {
    const val ASSET = "vpngate/servers.csv"
    const val ID_PREFIX = "gate:"
    const val API_URL = "http://www.vpngate.net/api/iphone/"
    private const val API_URL_TLS = "https://www.vpngate.net/api/iphone/"
    private const val API_HOST = "www.vpngate.net"
    private const val API_PATH = "/api/iphone/"
    private const val CACHE_DIR = "openvpn"
    private const val CACHE_FILE = "vpngate.csv"
    /** A refresh at most this often, from a connect; the page's button ignores it. */
    const val REFRESH_INTERVAL_MS = 6 * 60 * 60 * 1000L
    private const val MAX_BYTES = 8 * 1024 * 1024
    /** Rows kept from one list: VPN Gate serves about a hundred, best score first. */
    const val MAX_SERVERS = 120

    @Volatile private var cached: List<OpenVpnProfile>? = null
    @Volatile private var lastRefreshAttempt = 0L

    /** The current list, read once per process (and again after a refresh). Empty when unreadable. */
    fun load(context: Context): List<OpenVpnProfile> = cached ?: synchronized(this) {
        cached ?: readBest(context.applicationContext).also { cached = it }
    }

    fun isGate(id: String): Boolean = id.startsWith(ID_PREFIX)

    /** When the cached copy was fetched, 0 when only the bundled list is there. */
    fun fetchedAt(context: Context): Long = runCatching { cacheFile(context).takeIf { it.isFile }?.lastModified() ?: 0L }.getOrDefault(0L)

    private fun readBest(context: Context): List<OpenVpnProfile> {
        runCatching { cacheFile(context).takeIf { it.isFile }?.readText() }.getOrNull()?.let { csv ->
            val parsed = parseCsv(csv)
            if (parsed.isNotEmpty()) {
                AppLogRepository.info(LogSource.SERVICE, "[OPENVPN] VPN Gate list: ${parsed.size} server(s), refreshed copy")
                return parsed
            }
        }
        return runCatching {
            context.assets.open(ASSET).bufferedReader().use { parseCsv(it.readText()) }
        }.onSuccess {
            AppLogRepository.info(LogSource.SERVICE, "[OPENVPN] VPN Gate list: ${it.size} server(s), built-in copy")
        }.getOrElse {
            AppLogRepository.warning(LogSource.SERVICE, "[OPENVPN] VPN Gate list not loaded", it)
            emptyList()
        }
    }

    /**
     * Fetches the live list and keeps it when it parses. Returns the number of servers, or null
     * when every route failed. Blocking: call off the main thread. With [force] false it does
     * nothing when the last attempt was less than [REFRESH_INTERVAL_MS] ago.
     */
    fun refresh(context: Context, force: Boolean): Int? {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        if (!force) {
            val last = maxOf(lastRefreshAttempt, fetchedAt(app))
            if (now - last < REFRESH_INTERVAL_MS) return null
        }
        lastRefreshAttempt = now
        val routes = listOf<Pair<String, () -> String>>(
            "https" to { get(API_URL_TLS) },
            "direct" to { plainGet(API_HOST, API_HOST) },
            "resolved" to { fetchViaResolvedIp() },
        )
        for ((route, fetch) in routes) {
            val csv = runCatching(fetch).onFailure {
                AppLogRepository.debug(LogSource.SERVICE, "[OPENVPN] VPN Gate refresh via $route failed: ${it.message.orEmpty().take(120)}")
            }.getOrNull() ?: continue
            val parsed = parseCsv(csv)
            if (parsed.isEmpty()) {
                AppLogRepository.debug(LogSource.SERVICE, "[OPENVPN] VPN Gate refresh via $route: no usable server in the answer")
                continue
            }
            writeAtomically(cacheFile(app), csv)
            synchronized(this) { cached = parsed }
            AppLogRepository.info(LogSource.SERVICE, "[OPENVPN] VPN Gate list refreshed via $route: ${parsed.size} server(s)")
            runCatching { OpenVpnStore.get(app).reloadGateList() }
            return parsed.size
        }
        AppLogRepository.warning(LogSource.SERVICE, "[OPENVPN] VPN Gate refresh failed on every route; keeping the current list")
        return null
    }

    /**
     * Every connectable row of a VPN Gate `*vpn_servers` CSV. A malformed row is skipped; rows
     * without a profile, or with one the core cannot run, are dropped. The columns are
     * HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,
     * TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64 (commas inside text fields
     * are served as underscores, so a plain split is safe).
     */
    fun parseCsv(csv: String): List<OpenVpnProfile> {
        val out = LinkedHashMap<String, OpenVpnProfile>()
        for (raw in csv.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("*") || line.startsWith("#")) continue
            val p = line.split(',')
            if (p.size < COLUMNS) continue
            val hostName = p[0].trim()
            val configB64 = p[14].trim()
            if (hostName.isEmpty() || configB64.isEmpty()) continue
            val cc = p[6].trim().uppercase().takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
            val ovpn = runCatching { Base64Codec.decode(configB64).decodeToString() }.getOrNull() ?: continue
            val parsed = runCatching { OpenVpnProfileParser.parse(ovpn, "VPN Gate $hostName", now = 0L, countryCode = cc) }.getOrNull() ?: continue
            val id = ID_PREFIX + OpenVpnProfileParser.digest("${parsed.remoteHost}|${parsed.port}|${parsed.proto}|${parsed.cert.hashCode()}")
            if (id in out) continue
            out[id] = parsed.copy(id = id, addedAt = 0L)
            if (out.size >= MAX_SERVERS) break
        }
        return out.values.toList()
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

    /** `GET /api/iphone/` as HTTP/1.0 on a plain socket to [address], with [host] as the Host header. */
    private fun plainGet(address: String, host: String): String {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(address, 80), 12_000)
            socket.soTimeout = 30_000
            val request = "GET $API_PATH HTTP/1.0\r\nHost: $host\r\nUser-Agent: Mozilla/5.0\r\nAccept: */*\r\nConnection: close\r\n\r\n"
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
            return checkList(parseHttpResponse(raw.toByteArray()))
        }
    }

    /** The body of a raw HTTP/1.x answer: status 200 required, chunked bodies decoded. */
    internal fun parseHttpResponse(bytes: ByteArray): String {
        val text = String(bytes, Charsets.ISO_8859_1)
        val split = text.indexOf("\r\n\r\n").takeIf { it >= 0 } ?: throw IllegalStateException("no HTTP header")
        val head = text.substring(0, split).split("\r\n")
        val status = head.first().split(' ').getOrNull(1)?.toIntOrNull()
        if (status != 200) throw IllegalStateException("HTTP ${status ?: "?"}")
        val chunked = head.drop(1).any { it.lowercase().replace(" ", "") == "transfer-encoding:chunked" }
        var body = text.substring(split + 4)
        if (chunked) {
            val out = StringBuilder()
            var i = 0
            while (i < body.length) {
                val eol = body.indexOf("\r\n", i).takeIf { it >= 0 } ?: break
                val size = body.substring(i, eol).substringBefore(';').trim().toIntOrNull(16) ?: break
                if (size == 0) break
                val start = eol + 2
                if (start + size > body.length) break
                out.append(body, start, start + size)
                i = start + size + 2
            }
            body = out.toString()
        }
        return String(body.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
    }

    private fun checkList(text: String): String {
        if (!text.contains("*vpn_servers")) throw IllegalStateException("not a VPN Gate list")
        return text
    }

    /** The API by an address from DNS-over-HTTPS, with the real Host header. */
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
                    val answers = JSONObject(r.body?.string().orEmpty()).optJSONArray("Answer") ?: return@use emptyList<String>()
                    (0 until answers.length()).mapNotNull { i ->
                        answers.optJSONObject(i)?.takeIf { it.optInt("type") == 1 }?.optString("data")
                            // 10.10.34.x is the Iranian block page, never a real answer.
                            ?.takeIf { it.isNotBlank() && !it.startsWith("10.10.34.") }
                    }
                }
            }.getOrDefault(emptyList())
            if (ips.isNotEmpty()) return ips
        }
        return emptyList()
    }

    private fun cacheFile(context: Context): File =
        File(File(context.applicationContext.filesDir, CACHE_DIR).apply { mkdirs() }, CACHE_FILE)

    private fun writeAtomically(target: File, text: String) {
        runCatching {
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(text)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) tmp.delete()
        }.onFailure { AppLogRepository.warning(LogSource.SERVICE, "[OPENVPN] VPN Gate list not saved", it) }
    }

    private const val COLUMNS = 15
}
