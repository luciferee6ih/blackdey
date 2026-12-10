package com.uacspoofer.mobile.engine.pow.sni

import android.content.Context
import com.uacspoofer.mobile.engine.pow.PowNetworkScoreboard
import com.uacspoofer.mobile.engine.scanner.CleanIpRanges
import com.uacspoofer.mobile.engine.scanner.CleanIpStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet6Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

data class SniScanTarget(
    val sni: String,
    val ip: String,
)

data class SniScanResult(
    val best: SniProbeResult?,
    val ranked: List<SniProbeResult>,
    val allResults: List<SniProbeResult>,
    val bestIsIpv6: Boolean,
)

class SniScanner(
    private val prober: SniProber = SniProbe,
    private val hasIpv6Provider: () -> Boolean = ::deviceHasGlobalIpv6,
    private val random: Random = Random.Default,
) {
    suspend fun scan(
        snis: List<String>,
        ipv4Edges: List<String>,
        ipv6Edges: List<String> = emptyList(),
        budgetMs: Long = DEFAULT_BUDGET_MS,
        probeTimeoutMs: Int = DEFAULT_PROBE_TIMEOUT_MS,
        maxConcurrency: Int = MAX_CONCURRENCY,
        earlyStopCount: Int = EARLY_STOP_GOOD_COUNT,
    ): SniScanResult = scanInternal(
        snis = snis,
        ipv4Edges = ipv4Edges,
        ipv6Edges = ipv6Edges,
        budgetMs = budgetMs,
        probeTimeoutMs = probeTimeoutMs,
        maxConcurrency = maxConcurrency,
        earlyStopCount = earlyStopCount,
        onResult = null,
    )

    private suspend fun scanInternal(
        snis: List<String>,
        ipv4Edges: List<String>,
        ipv6Edges: List<String>,
        budgetMs: Long,
        probeTimeoutMs: Int,
        maxConcurrency: Int,
        earlyStopCount: Int,
        onResult: ((SniProbeResult) -> Unit)?,
    ): SniScanResult {
        val targets = buildTargets(snis, ipv4Edges, ipv6Edges)
        if (targets.isEmpty()) {
            return SniScanResult(best = null, ranked = emptyList(), allResults = emptyList(), bestIsIpv6 = false)
        }

        val collected = Collections.synchronizedList(ArrayList<SniProbeResult>())
        val goodCount = AtomicInteger(0)
        val gate = Semaphore(maxConcurrency.coerceIn(1, MAX_CONCURRENCY))

        withTimeoutOrNull(budgetMs) {
            coroutineScope {
                val scanJob = coroutineContext[Job]!!
                targets.forEach { target ->
                    launch {
                        gate.withPermit {
                            currentCoroutineContext().ensureActive()
                            val res = prober.probe(
                                ip = target.ip,
                                port = SniProbe.DEFAULT_PORT,
                                sni = target.sni,
                                alpn = SniProbe.DEFAULT_ALPN,
                                timeoutMs = probeTimeoutMs,
                            )
                            collected.add(res)
                            onResult?.invoke(res)
                            if (res.ok && goodCount.incrementAndGet() >= earlyStopCount) {
                                scanJob.cancelChildren()
                            }
                        }
                    }
                }
            }
        }

        val snapshot = synchronized(collected) { collected.toList() }
        val ranked = rank(snapshot)
        val best = ranked.firstOrNull()
        return SniScanResult(
            best = best,
            ranked = ranked,
            allResults = snapshot,
            bestIsIpv6 = best != null && isIpv6(best.ip),
        )
    }

    suspend fun scanForContext(
        context: Context,
        customSnis: String = "",
        budgetMs: Long = DEFAULT_BUDGET_MS,
    ): SniScanResult {
        val startedMs = System.currentTimeMillis()
        val netKey = PowNetworkScoreboard.networkKey(context)
        val learning = SniLearning.get(context)
        val poolBudgetMs = minOf(SniPoolGenerator.DNS_TIMEOUT_MS, (budgetMs / 3L).coerceAtLeast(500L))
        val pool = SniPoolGenerator.forContext(context).discoverPool(timeoutMs = poolBudgetMs)
        val nowMs = System.currentTimeMillis()
        val custom = SmartSniCandidates.parseCustomSnis(customSnis)
        val plan = SniRanker.planCandidates(
            customSnis = custom,
            localStats = learning.statsForNetwork(netKey, nowMs = nowMs),
            globalStats = learning.globalStats(excludeNetKey = netKey, nowMs = nowMs),
            discoveryPool = pool,
            nowMs = nowMs,
            epsilon = SniRanker.DEFAULT_EPSILON,
            random = random,
        )
        val snis = if (plan.ordered.isNotEmpty()) {
            plan.ordered
        } else {
            SmartSniCandidates.candidates(customSnis)
        }
        val (v4, v6) = collectEdgeIps(context, hasIpv6 = hasIpv6Provider())
        val elapsedMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
        val remainingBudgetMs = (budgetMs - elapsedMs).coerceAtLeast(minOf(budgetMs, MIN_SCAN_BUDGET_MS))
        return scanInternal(
            snis = snis,
            ipv4Edges = v4,
            ipv6Edges = v6,
            budgetMs = remainingBudgetMs,
            probeTimeoutMs = DEFAULT_PROBE_TIMEOUT_MS,
            maxConcurrency = MAX_CONCURRENCY,
            earlyStopCount = EARLY_STOP_GOOD_COUNT,
        ) { res ->
            learning.recordProbeResult(netKey, res)
        }
    }

    companion object {
        const val MAX_CONCURRENCY = 8
        const val DEFAULT_BUDGET_MS = 6_000L
        const val DEFAULT_PROBE_TIMEOUT_MS = 2_500
        const val EARLY_STOP_GOOD_COUNT = 2
        private const val MIN_SCAN_BUDGET_MS = 2_000L
        private const val MAX_V4_EDGES = 6
        private const val MAX_V6_EDGES = 4

        fun isIpv6(ip: String): Boolean = ip.contains(':')

        fun buildTargets(
            snis: List<String>,
            ipv4Edges: List<String>,
            ipv6Edges: List<String>,
        ): List<SniScanTarget> {
            val out = LinkedHashSet<SniScanTarget>()
            // Probe IPv6 with default SNI first; on working IPv6 paths SNI can stay default.
            for (ip in ipv6Edges.distinct()) {
                out.add(SniScanTarget(sni = SmartSniCandidates.DEFAULT_SNI, ip = ip))
            }
            val cleanV4 = ipv4Edges.distinct()
            for (sni in snis.distinct()) {
                for (ip in cleanV4) {
                    out.add(SniScanTarget(sni = sni, ip = ip))
                }
            }
            return out.toList()
        }

        /**
         * Rank successful probes: prefer IPv6 path if it works (then SNI can stay default),
         * else best (sni, ip) by success then latency.
         */
        fun rank(results: List<SniProbeResult>): List<SniProbeResult> =
            results.asSequence()
                .filter { it.ok }
                .sortedWith(
                    compareByDescending<SniProbeResult> { isIpv6(it.ip) }
                        .thenBy { it.latencyMs },
                )
                .toList()

        internal fun collectEdgeIps(
            context: Context,
            hasIpv6: Boolean,
        ): Pair<List<String>, List<String>> {
            val store = CleanIpStore(context)
            val savedIps = store.last()?.ips.orEmpty()
            val userRanges = CleanIpRanges.parseUser(store.userRanges())

            val savedV4 = savedIps.filter(CleanIpRanges::isIpv4)
            val userV4 = if (userRanges.isNotEmpty()) {
                CleanIpRanges.sampleV4(userRanges, MAX_V4_EDGES)
            } else {
                emptyList()
            }
            val sampledV4 = CleanIpRanges.sampleV4(CleanIpRanges.V4, MAX_V4_EDGES)
            val v4 = (savedV4 + userV4 + sampledV4).distinct().take(MAX_V4_EDGES)

            val v6 = if (hasIpv6) {
                val savedV6 = savedIps.filter(::isIpv6)
                val sampledV6 = CleanIpRanges.sampleV6(MAX_V6_EDGES)
                (savedV6 + sampledV6).distinct().take(MAX_V6_EDGES)
            } else {
                emptyList()
            }
            return v4 to v6
        }

        internal fun deviceHasGlobalIpv6(): Boolean = runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return false
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet6Address &&
                        !addr.isLoopbackAddress &&
                        !addr.isLinkLocalAddress &&
                        !addr.isMulticastAddress &&
                        !addr.isSiteLocalAddress
                    ) {
                        return true
                    }
                }
            }
            false
        }.getOrDefault(false)
    }
}
