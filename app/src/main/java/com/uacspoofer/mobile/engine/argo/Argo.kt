package com.uacspoofer.mobile.engine.argo

import android.content.Context
import com.uacspoofer.mobile.engine.npv.NpvImport
import com.uacspoofer.mobile.engine.pow.PowNetworkScoreboard
import com.uacspoofer.mobile.engine.scanner.CleanIpProbe
import com.uacspoofer.mobile.engine.scanner.CleanIpRanges
import com.uacspoofer.mobile.engine.scanner.CleanIpScoring
import com.uacspoofer.mobile.engine.scanner.CleanIpStore
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.mci.MciEdge
import com.uacspoofer.mobile.profiles.DirectCompatProfileParser
import com.uacspoofer.mobile.profiles.ProfileNetworks
import com.uacspoofer.mobile.profiles.ProfileStore
import com.uacspoofer.mobile.profiles.ProxyProfile
import com.uacspoofer.mobile.profiles.SubscriptionConfigParser
import com.uacspoofer.mobile.profiles.SubscriptionManager
import com.uacspoofer.mobile.settings.AdvancedSettingsStore
import com.uacspoofer.mobile.vpn.ConnectEdgePoolStore
import com.uacspoofer.mobile.vpn.NetworkFingerprintResolver
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Argo on the existing Xray engine. Argo configs are v2ray-style links (vless / vmess / trojan,
 * typically behind Cloudflare tunnels) or a subscription file of them (plain, base64, or data: URI).
 *
 * Enhancements:
 *  - Accurate, fault-tolerant link and subscription parsing (strips zero-width characters, HTML
 *    entities, markdown backticks, unpadded base64, and routes non-Xray schemes to Outline/QUIC).
 *  - Automatic Cloudflare clean-IP selection for Argo/Cloudflare-fronted profiles per network.
 *  - Conditional TLS fragment probing: because classic TLS fragmentation has been blocked on most
 *    Iranian carriers since 11 Aban, fragment is ONLY enabled when a live probe proves it works
 *    on the current network and outperforms or rescues unfragmented TLS.
 *  - [OWNER_COLLECTOR_URL] ships empty until set by the owner or user.
 */
object Argo {
    /** The owner's collector subscription URL. Empty in this source: the owner sets it for a build. */
    const val OWNER_COLLECTOR_URL: String = ""

    private const val PREFS = "argo_v1"
    private const val KEY_COLLECTOR = "collector_url"
    private const val KEY_FRAG_DECISIONS = "frag_decisions_v1"
    private const val CLEAN_IP_FRESH_MS = 6L * 60 * 60 * 1000
    private const val FRAG_DECISION_TTL_MS = 12L * 60 * 60 * 1000

    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.uacspoofer.mobile.logging.SafeCoroutines.handler)

    data class FragmentVerdict(
        val enableFragment: Boolean,
        val plainMs: Long?,
        val fragmentMs: Long?,
        val reason: String,
    )

    fun collectorUrl(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_COLLECTOR, null)?.trim()?.takeIf { it.isNotEmpty() } ?: OWNER_COLLECTOR_URL

    /** Saves the collector URL; blank clears it back to the build's value. Returns false for a non-URL. */
    fun setCollectorUrl(context: Context, url: String): Boolean {
        val clean = url.trim()
        if (clean.isNotEmpty() && !SubscriptionManager.isSubscriptionUrl(clean)) return false
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_COLLECTOR, clean).apply()
        return true
    }

    /**
     * Pure check: true when [profile] uses TLS over a Cloudflare-compatible HTTP-shaped transport
     * (ws, grpc, httpupgrade, xhttp) and is not pinned to its own IP via ECH or REALITY.
     */
    fun isCloudflareFronted(profile: ProxyProfile): Boolean {
        if (profile.usesAdvancedSettingsIdentity() || profile.isAuto) return false
        val id = DirectCompatProfileParser.parseIdentity(profile) ?: return false
        if (id.security != "tls" || id.pinnedToOwnAddress) return false
        val transportOk = id.network == "ws" ||
            id.network == "grpc" ||
            id.network == "httpupgrade" ||
            ProfileNetworks.isXhttp(id.network)
        return transportOk && (id.sni.isNotBlank() || id.host.isNotBlank())
    }

    /**
     * Pure decision rule for TLS fragmentation after 11 Aban carrier blocks:
     * Fragmentation is ONLY enabled when a live test proves fragment succeeds AND either:
     *  - unfragmented TLS failed ([plainMs] == null), OR
     *  - fragmented TLS succeeded and is at least 15% faster than unfragmented TLS.
     * In all other cases (including when both fail or plain works well), fragment stays OFF.
     */
    fun decideFragmentation(plainMs: Long?, fragmentMs: Long?): FragmentVerdict = when {
        fragmentMs == null -> FragmentVerdict(
            enableFragment = false,
            plainMs = plainMs,
            fragmentMs = null,
            reason = if (plainMs != null) "plain TLS works (${plainMs}ms); fragment blocked or failed" else "both plain and fragment probes failed; keeping fragment off",
        )
        plainMs == null -> FragmentVerdict(
            enableFragment = true,
            plainMs = null,
            fragmentMs = fragmentMs,
            reason = "plain TLS blocked; fragment succeeded (${fragmentMs}ms)",
        )
        fragmentMs < (plainMs * 0.85).toLong() -> FragmentVerdict(
            enableFragment = true,
            plainMs = plainMs,
            fragmentMs = fragmentMs,
            reason = "fragment faster (${fragmentMs}ms vs plain ${plainMs}ms)",
        )
        else -> FragmentVerdict(
            enableFragment = false,
            plainMs = plainMs,
            fragmentMs = fragmentMs,
            reason = "plain TLS healthy (${plainMs}ms vs fragment ${fragmentMs}ms); fragment not needed",
        )
    }

    /**
     * A file or text the user obtained: a subscription body (plain, base64, or data: URI) goes to
     * Xray with automatic clean-IP + conditional fragment tuning; any Shadowsocks / Hysteria2 /
     * TUIC links go to their engines as NPV import does. Blocking; off the main thread.
     */
    fun importText(context: Context, text: String): String {
        val app = context.applicationContext
        val sanitized = SubscriptionConfigParser.sanitizeInput(text)
        val parsed = SubscriptionConfigParser.parse(sanitized)
        val xray = if (parsed.profiles.isEmpty()) 0 else {
            val res = ProfileStore(app).importProfiles(parsed.profiles)
            scheduleOptimization(app, parsed.profiles)
            res.importedCount
        }
        val split = NpvImport.split(sanitized)
        val others = if (split.shadowsocks.isEmpty() && split.quic.isEmpty()) null
        else NpvImport.importText(app, (split.shadowsocks + split.quic).joinToString("\n"))
        log("[ARGO] import: xray=$xray others=${others?.added ?: 0} invalid=${parsed.invalidCount}")
        val total = xray + (others?.added ?: 0)
        return if (total == 0) "کانفیگ معتبری پیدا نشد" else "Argo: $total کانفیگ اضافه شد"
    }

    /** Refreshes the collector into one Xray subscription group and optimizes Cloudflare edges. */
    fun refreshCollector(context: Context): String {
        val app = context.applicationContext
        val url = collectorUrl(app)
        if (url.isEmpty()) return "آدرس Collector تنظیم نشده است"
        log("[ARGO] collector refresh")
        return runCatching {
            val r = SubscriptionManager.importOrRefresh(app, url)
            val argoProfiles = r.library.customProfiles.filter { it.id in r.subscription.profileIds }
            if (argoProfiles.isNotEmpty()) {
                scheduleOptimization(app, argoProfiles)
            }
            log("[ARGO] collector: ${r.addedCount} config(s)")
            "Argo: ${r.addedCount} کانفیگ از Collector"
        }.getOrElse { e ->
            runCatching { AppLogRepository.warning(LogSource.SERVICE, "[ARGO] collector failed: ${e.message}") }
            "Collector در دسترس نبود"
        }
    }

    private fun scheduleOptimization(context: Context, imported: List<ProxyProfile>) {
        val cfProfiles = imported.filter(::isCloudflareFronted)
        if (cfProfiles.isEmpty()) return
        bgScope.launch {
            runCatching { optimizeArgoProfiles(context.applicationContext, cfProfiles) }
                .onFailure { log("[ARGO] edge/fragment optimization skipped: ${it.message.orEmpty().take(120)}") }
        }
    }

    /**
     * Finds/reuses clean Cloudflare IPs for the current network, assigns them to [profiles] in
     * [ConnectEdgePoolStore], and probes whether TLS fragmentation actually works before enabling
     * it in [AdvancedSettingsStore].
     */
    suspend fun optimizeArgoProfiles(context: Context, profiles: List<ProxyProfile>) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val cfProfiles = profiles.filter(::isCloudflareFronted)
        if (cfProfiles.isEmpty()) return@withContext
        val sni = cfProfiles.firstNotNullOfOrNull { p ->
            DirectCompatProfileParser.parseIdentity(p)?.let { it.sni.ifBlank { it.host } }
        } ?: "speed.cloudflare.com"

        val cleanStore = CleanIpStore(app)
        val cached = cleanStore.last()
        val now = System.currentTimeMillis()
        val cleanIps = if (cached != null && cached.ips.isNotEmpty() && now - cached.atMs <= CLEAN_IP_FRESH_MS) {
            cached.ips
        } else {
            val userRanges = CleanIpRanges.parseUser(cleanStore.userRanges())
            val sample = CleanIpRanges.sampleV4(userRanges.ifEmpty { CleanIpRanges.V4 }, 48)
            val measured = CleanIpProbe.measureAll(
                ips = sample,
                o = CleanIpProbe.Options(sni = sni, rounds = 2, timeoutMs = 2_200),
                parallel = 16,
                onEach = {},
            )
            val ranked = CleanIpScoring.rank(measured).take(12).map { it.sample.ip }
            if (ranked.isNotEmpty()) cleanStore.save(ranked, sni)
            ranked
        }

        if (cleanIps.isEmpty()) {
            log("[ARGO] no clean Cloudflare IP answered for sni=$sni")
            return@withContext
        }

        val network = runCatching { NetworkFingerprintResolver(app).capture() }.getOrNull() ?: return@withContext
        val poolStore = ConnectEdgePoolStore(app)
        cfProfiles.forEach { profile ->
            val port = DirectCompatProfileParser.parse(profile)?.port ?: 443
            val edges = cleanIps.take(8).mapIndexed { i, ip -> MciEdge(ip, port, "argo-clean-$i") }
            poolStore.save(network, profile.id, edges)
        }
        log("[ARGO] applied ${cleanIps.take(8).size} clean Cloudflare IP(s) to ${cfProfiles.size} profile(s)")

        // Test whether TLS fragmentation actually works on this network before enabling it.
        val netKey = runCatching { PowNetworkScoreboard.networkKey(app) }.getOrNull() ?: network.learningKey()
        val cachedVerdict = readFragmentDecision(app, netKey, now)
        val verdict = cachedVerdict ?: run {
            val testIp = cleanIps.first()
            val testPort = DirectCompatProfileParser.parse(cfProfiles.first())?.port ?: 443
            val plainMs = probeTlsDirect(testIp, testPort, sni, fragment = false)
            val fragmentMs = probeTlsDirect(testIp, testPort, sni, fragment = true)
            decideFragmentation(plainMs, fragmentMs).also { saveFragmentDecision(app, netKey, it, now) }
        }
        val settingsStore = AdvancedSettingsStore(app)
        val currentSettings = settingsStore.snapshot()
        if (currentSettings.enableFinalmask != verdict.enableFragment) {
            settingsStore.save(currentSettings.copy(enableFinalmask = verdict.enableFragment))
        }
        log("[ARGO] fragment=${verdict.enableFragment} (${verdict.reason})")
    }

    /**
     * Direct TLS + HTTP trace probe to [ip]:[port] with [sni], either single-write or split
     * ClientHello (10-byte chunk, 15ms delay) to verify whether carrier DPI permits fragment.
     */
    private fun probeTlsDirect(ip: String, port: Int, sni: String, fragment: Boolean): Long? {
        val raw = Socket(Proxy.NO_PROXY)
        return try {
            raw.tcpNoDelay = true
            raw.connect(InetSocketAddress(InetAddress.getByName(ip), port), 2_500)
            raw.soTimeout = 2_500
            val out = if (fragment) FragmentingOutputStream(raw.getOutputStream(), chunkSize = 10, delayMs = 15L) else raw.getOutputStream()
            val sslSocket = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(FragmentingSocket(raw, out), sni, port, true) as SSLSocket
            runCatching {
                val params = sslSocket.sslParameters
                params.serverNames = listOf(SNIHostName(sni))
                sslSocket.sslParameters = params
            }
            val started = System.nanoTime()
            sslSocket.startHandshake()
            sslSocket.outputStream.write(
                "GET /cdn-cgi/trace HTTP/1.1\r\nHost: $sni\r\nUser-Agent: Mozilla/5.0\r\nConnection: close\r\n\r\n"
                    .toByteArray(Charsets.US_ASCII),
            )
            sslSocket.outputStream.flush()
            val firstLine = BufferedReader(InputStreamReader(sslSocket.inputStream, Charsets.US_ASCII)).readLine().orEmpty()
            runCatching { sslSocket.close() }
            if (firstLine.startsWith("HTTP/1.")) {
                ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { raw.close() }
        }
    }

    private fun readFragmentDecision(context: Context, netKey: String, now: Long): FragmentVerdict? = runCatching {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_FRAG_DECISIONS, null) ?: return null
        val entry = JSONObject(raw).optJSONObject(netKey) ?: return null
        val at = entry.optLong("at", 0L)
        if (now - at !in 0L..FRAG_DECISION_TTL_MS) return null
        FragmentVerdict(
            enableFragment = entry.optBoolean("on", false),
            plainMs = entry.optLong("plain", -1L).takeIf { it >= 0 },
            fragmentMs = entry.optLong("frag", -1L).takeIf { it >= 0 },
            reason = entry.optString("reason", "cached"),
        )
    }.getOrNull()

    private fun saveFragmentDecision(context: Context, netKey: String, verdict: FragmentVerdict, now: Long) {
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val root = runCatching { JSONObject(prefs.getString(KEY_FRAG_DECISIONS, "{}") ?: "{}") }.getOrDefault(JSONObject())
            root.put(
                netKey,
                JSONObject()
                    .put("on", verdict.enableFragment)
                    .put("plain", verdict.plainMs ?: -1L)
                    .put("frag", verdict.fragmentMs ?: -1L)
                    .put("reason", verdict.reason)
                    .put("at", now),
            )
            prefs.edit().putString(KEY_FRAG_DECISIONS, root.toString()).apply()
        }
    }

    private fun log(message: String) {
        runCatching { AppLogRepository.info(LogSource.SERVICE, message) }
    }
}

/** Splits the very first TLS ClientHello write into small TCP segments, then passes through raw. */
private class FragmentingOutputStream(
    private val delegate: java.io.OutputStream,
    private val chunkSize: Int,
    private val delayMs: Long,
) : java.io.OutputStream() {
    private var fragmentedFirstRecord = false

    override fun write(b: Int) {
        delegate.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (!fragmentedFirstRecord && len >= 6 && (b[off].toInt() and 0xFF) == 0x16) {
            fragmentedFirstRecord = true
            var pos = off
            val end = off + len
            while (pos < end) {
                val n = minOf(chunkSize, end - pos)
                delegate.write(b, pos, n)
                delegate.flush()
                pos += n
                if (pos < end && delayMs > 0) Thread.sleep(delayMs)
            }
            return
        }
        delegate.write(b, off, len)
    }

    override fun flush() = delegate.flush()
    override fun close() = delegate.close()
}

private class FragmentingSocket(
    private val raw: Socket,
    private val customOut: java.io.OutputStream,
) : Socket() {
    override fun getInputStream() = raw.inputStream
    override fun getOutputStream() = customOut
    override fun getInetAddress() = raw.inetAddress
    override fun getPort() = raw.port
    override fun getLocalAddress() = raw.localAddress
    override fun getLocalPort() = raw.localPort
    override fun isConnected() = raw.isConnected
    override fun isClosed() = raw.isClosed
    override fun setSoTimeout(timeout: Int) { raw.soTimeout = timeout }
    override fun getSoTimeout() = raw.soTimeout
    override fun close() = raw.close()
}

