package com.uacspoofer.mobile.engine.v2

import android.content.Context
import com.uacspoofer.mobile.engine.wireguard.WgProbe
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** One latency result: milliseconds, or null when the config did not answer. */
data class V2Latency(val ms: Long?, val kind: Kind, val at: Long = System.currentTimeMillis()) {
    enum class Kind { TCP, URL }
}

/**
 * Per-config latency tests. TCP: time to open a TCP connection to the server (QUIC / UDP
 * protocols have no TCP handshake and are skipped). URL: one core run with a SOCKS5 inbound per
 * config, then a real request to the test URL through each, in parallel (a few at a time). Results
 * are kept in [results] for the lists until the app process ends.
 */
object V2Tester {
    private val UDP_TYPES = setOf("hysteria", "hysteria2", "tuic", "wireguard", "juicity")
    private val mutable = MutableStateFlow<Map<String, V2Latency>>(emptyMap())
    val results: StateFlow<Map<String, V2Latency>> = mutable.asStateFlow()

    private fun record(id: String, value: V2Latency) {
        mutable.value = mutable.value + (id to value)
    }

    /** True when a TCP ping means something for [node]. */
    fun tcpApplies(node: V2Node): Boolean = node.type !in UDP_TYPES && !(node.type == "mieru" && node.proxy?.optString("transport") == "UDP")

    suspend fun tcp(nodes: List<V2Node>, timeoutMs: Int = 3_000): Map<String, Long?> = withContext(Dispatchers.IO) {
        val gate = Semaphore(PARALLEL)
        coroutineScope {
            nodes.filter(::tcpApplies).map { n ->
                async {
                    gate.withPermit {
                        val ms = tcpPing(n.server, n.port, timeoutMs)
                        record(n.id, V2Latency(ms, V2Latency.Kind.TCP))
                        n.id to ms
                    }
                }
            }.awaitAll().toMap()
        }
    }

    fun tcpPing(host: String, port: Int, timeoutMs: Int): Long? = runCatching {
        if (host.isBlank() || port !in 1..65535) return null
        val started = System.nanoTime()
        Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
        ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
    }.getOrNull()

    /**
     * Real URL test through the cores. Starts one test run (its own work dirs, never the running
     * connection's), measures every runnable node, stops it. Nodes no installed core runs get null.
     */
    suspend fun url(context: Context, nodes: List<V2Node>, timeoutMs: Int = 8_000, log: (String) -> Unit = {}): Map<String, Long?> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val settings = V2Engine.settings(app)
        val caps = V2Engine.caps(app)
        val runnable = nodes.filter { V2Cores.route(it, settings, caps) != null }.take(MAX_URL_BATCH)
        val out = LinkedHashMap<String, Long?>()
        nodes.filter { it !in runnable }.forEach { out[it.id] = null }
        if (runnable.isEmpty()) return@withContext out
        val ports = runnable.associate { it.id to WgProbe.freePort() }
        val runner = V2Runner(app, "v2test", log)
        try {
            val plan = runner.start(runnable, settings, caps, entryPort = null, group = false, testPorts = ports)
            val gate = Semaphore(PARALLEL)
            coroutineScope {
                runnable.map { n ->
                    async {
                        gate.withPermit {
                            val port = ports[n.id]
                            val ms = if (port == null || plan.tags[n.id] == null) null else urlPing(port, settings.testUrl, timeoutMs)
                            record(n.id, V2Latency(ms, V2Latency.Kind.URL))
                            n.id to ms
                        }
                    }
                }.awaitAll().forEach { (id, ms) -> out[id] = ms }
            }
        } catch (error: Throwable) {
            log("V2 test: ${error.message?.take(160)}")
            runnable.forEach { out.putIfAbsent(it.id, null) }
        } finally {
            runner.stop()
        }
        out
    }

    /** Time of one GET through the SOCKS5 at 127.0.0.1:[port]; a second request is taken if faster (warm connection). */
    fun urlPing(port: Int, url: String, timeoutMs: Int): Long? {
        val first = once(port, url, timeoutMs) ?: return null
        val second = once(port, url, timeoutMs)
        return if (second != null) minOf(first, second) else first
    }

    private fun once(port: Int, url: String, timeoutMs: Int): Long? = runCatching {
        val started = System.nanoTime()
        val c = URL(url).openConnection(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))) as HttpURLConnection
        try {
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.instanceFollowRedirects = false
            c.setRequestProperty("Connection", "close")
            check(c.responseCode in 200..399)
            ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
        } finally {
            runCatching { c.inputStream?.close() }
            runCatching { c.disconnect() }
        }
    }.getOrNull()

    /** The best-tested node ids, fastest first (URL results win over TCP ones). */
    fun ranked(ids: Collection<String>): List<String> {
        val r = mutable.value
        return ids.sortedWith(
            compareBy<String> { r[it]?.ms == null }
                .thenBy { if (r[it]?.kind == V2Latency.Kind.URL) 0 else 1 }
                .thenBy { r[it]?.ms ?: Long.MAX_VALUE },
        )
    }

    private const val PARALLEL = 6
    private const val MAX_URL_BATCH = 60
}
