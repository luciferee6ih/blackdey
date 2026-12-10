package com.uacspoofer.mobile.engine.direct

import java.io.File
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.Base64
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class StrategyRecord(
    val strategyId: String,
    val attempts: Int = 0,
    val successes: Int = 0,
    val consecutiveFailures: Int = 0,
    val avgThroughputBps: Double = 0.0,
    val lastThroughputBps: Double = 0.0,
    val lastEvaluatedAtMs: Long = 0L,
    val totalUsageMs: Long = 0L,
    val usageSinceEvalMs: Long = 0L,
)

data class ThroughputProbeResult(
    val handshakeSuccess: Boolean,
    val bytesDownloaded: Long,
    val elapsedMs: Long,
    val throughputBps: Double,
    val probeUrl: String = "",
)

interface StrategyStatsPersistence {
    fun load(): Map<String, Map<String, StrategyRecord>>
    fun save(stats: Map<String, Map<String, StrategyRecord>>)
}

class InMemoryStrategyStatsPersistence : StrategyStatsPersistence {
    private var snapshot: Map<String, Map<String, StrategyRecord>> = emptyMap()

    @Synchronized
    override fun load(): Map<String, Map<String, StrategyRecord>> =
        snapshot.mapValues { (_, v) -> v.toMap() }

    @Synchronized
    override fun save(stats: Map<String, Map<String, StrategyRecord>>) {
        snapshot = stats.mapValues { (_, v) -> v.toMap() }
    }
}

class FileStrategyStatsPersistence(private val file: File) : StrategyStatsPersistence {
    @Synchronized
    override fun load(): Map<String, Map<String, StrategyRecord>> {
        if (!file.isFile) return emptyMap()
        val result = linkedMapOf<String, MutableMap<String, StrategyRecord>>()
        runCatching {
            file.readLines().forEach { line ->
                if (line.isBlank() || line.startsWith("#")) return@forEach
                val parts = line.split('\t')
                if (parts.size < 10) return@forEach
                val networkKey = decode(parts[0])
                val strategyId = decode(parts[1])
                val record = StrategyRecord(
                    strategyId = strategyId,
                    attempts = parts[2].toInt(),
                    successes = parts[3].toInt(),
                    consecutiveFailures = parts[4].toInt(),
                    avgThroughputBps = parts[5].toDouble(),
                    lastThroughputBps = parts[6].toDouble(),
                    lastEvaluatedAtMs = parts[7].toLong(),
                    totalUsageMs = parts[8].toLong(),
                    usageSinceEvalMs = parts[9].toLong(),
                )
                result.getOrPut(networkKey) { linkedMapOf() }[strategyId] = record
            }
        }
        return result
    }

    @Synchronized
    override fun save(stats: Map<String, Map<String, StrategyRecord>>) {
        file.parentFile?.mkdirs()
        val content = buildString {
            appendLine("# v1")
            for ((networkKey, strategies) in stats) {
                for ((strategyId, r) in strategies) {
                    append(encode(networkKey)).append('\t')
                    append(encode(strategyId)).append('\t')
                    append(r.attempts).append('\t')
                    append(r.successes).append('\t')
                    append(r.consecutiveFailures).append('\t')
                    append(r.avgThroughputBps).append('\t')
                    append(r.lastThroughputBps).append('\t')
                    append(r.lastEvaluatedAtMs).append('\t')
                    append(r.totalUsageMs).append('\t')
                    appendLine(r.usageSinceEvalMs)
                }
            }
        }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(file)) {
            file.writeText(content)
            tmp.delete()
        }
    }

    private fun encode(value: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun decode(encoded: String): String =
        String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8)
}

object DirectThroughputProber {
    const val TARGET_BYTES: Long = 1_048_576L
    const val TIMEOUT_CAP_MS: Long = 8_000L

    // TODO: Confirm production 1 MB throughput probe endpoints for censored networks.
    val PROBE_URLS: List<String> = listOf(
        "https://speed.cloudflare.com/__down?bytes=1048576",
        "https://www.cloudflare.com/cdn-cgi/trace",
        "https://www.google.com/robots.txt",
    )

    suspend fun measure(
        proxy: Proxy,
        probeUrls: List<String> = PROBE_URLS,
        targetBytes: Long = TARGET_BYTES,
        timeoutCapMs: Long = TIMEOUT_CAP_MS,
    ): ThroughputProbeResult = withContext(Dispatchers.IO) {
        val startedNs = System.nanoTime()
        val deadlineNs = startedNs + timeoutCapMs * 1_000_000L
        var bestResult = ThroughputProbeResult(false, 0L, 0L, 0.0)

        for (urlString in probeUrls) {
            val remainingMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).toInt()
            if (remainingMs <= 100) break
            val urlStartedNs = System.nanoTime()
            val attempt = runCatching {
                val conn = URL(urlString).openConnection(proxy) as HttpURLConnection
                try {
                    val ioTimeout = remainingMs.coerceAtMost(timeoutCapMs.toInt())
                    conn.connectTimeout = ioTimeout
                    conn.readTimeout = ioTimeout
                    conn.instanceFollowRedirects = false
                    conn.useCaches = false
                    conn.setRequestProperty("Connection", "close")
                    val status = conn.responseCode
                    if (status !in 200..299) {
                        return@runCatching ThroughputProbeResult(false, 0L, 0L, 0.0, urlString)
                    }
                    val buffer = ByteArray(16_384)
                    var totalRead = 0L
                    conn.inputStream.use { input ->
                        while (totalRead < targetBytes && System.nanoTime() < deadlineNs) {
                            val toRead = minOf(buffer.size.toLong(), targetBytes - totalRead).toInt()
                            val n = input.read(buffer, 0, toRead)
                            if (n < 0) break
                            totalRead += n
                        }
                    }
                    val elapsedMs = ((System.nanoTime() - urlStartedNs) / 1_000_000L).coerceAtLeast(1L)
                    val bps = totalRead * 1000.0 / elapsedMs
                    ThroughputProbeResult(
                        handshakeSuccess = true,
                        bytesDownloaded = totalRead,
                        elapsedMs = elapsedMs,
                        throughputBps = bps,
                        probeUrl = urlString,
                    )
                } finally {
                    conn.disconnect()
                }
            }.getOrElse {
                val elapsedMs = ((System.nanoTime() - urlStartedNs) / 1_000_000L).coerceAtLeast(1L)
                ThroughputProbeResult(false, 0L, elapsedMs, 0.0, urlString)
            }
            if (attempt.handshakeSuccess) {
                if (attempt.bytesDownloaded >= targetBytes || attempt.throughputBps > bestResult.throughputBps) {
                    bestResult = attempt
                }
                if (attempt.bytesDownloaded >= targetBytes / 4) break
            }
        }
        bestResult
    }
}

class DirectStrategyLearner(
    private val persistence: StrategyStatsPersistence = InMemoryStrategyStatsPersistence(),
    private val random: Random = Random.Default,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val epsilon: Double = DEFAULT_EPSILON,
    private val reevalIntervalMs: Long = REEVAL_INTERVAL_MS,
    private val strategyOrder: List<DirectStrategyKind> = DirectStrategyKind.DEFAULT_ORDER,
) {
    private val statsByNetwork: MutableMap<String, MutableMap<String, StrategyRecord>> =
        persistence.load().mapValuesTo(linkedMapOf()) { (_, v) -> v.toMutableMap() }

    init {
        require(epsilon in 0.0..1.0) { "epsilon must be in [0.0, 1.0]" }
        require(strategyOrder.isNotEmpty()) { "strategyOrder must not be empty" }
    }

    @Synchronized
    fun rankedStrategyIds(networkKey: String): List<String> {
        val records = statsByNetwork[networkKey].orEmpty()
        val defaultIndex = strategyOrder.withIndex().associate { (idx, kind) -> kind.id to idx }
        if (records.values.all { it.attempts == 0 }) {
            return strategyOrder.map { it.id }
        }
        return strategyOrder.map { it.id }.sortedWith(
            compareByDescending<String> { id ->
                val rec = records[id]
                if (rec == null || rec.attempts == 0) UNTRIED_BASELINE_SCORE else scoreOf(rec)
            }.thenBy { id ->
                defaultIndex[id] ?: Int.MAX_VALUE
            },
        )
    }

    @Synchronized
    fun selectStrategyKind(networkKey: String): DirectStrategyKind {
        val records = statsByNetwork[networkKey].orEmpty()
        if (records.values.all { it.attempts == 0 }) {
            return strategyOrder.first()
        }
        val ranked = rankedStrategyIds(networkKey)
        val bestId = ranked.first()
        val explore = strategyOrder.size > 1 && random.nextDouble() < epsilon
        val chosenId = if (explore) {
            val candidates = ranked.filter { it != bestId }
            candidates[random.nextInt(candidates.size)]
        } else {
            bestId
        }
        return DirectStrategyKind.fromId(chosenId) ?: strategyOrder.first()
    }

    fun selectStrategy(networkKey: String, strategyRandom: Random = random): DirectStrategy =
        DirectStrategy.create(selectStrategyKind(networkKey), strategyRandom)

    @Synchronized
    fun recordEvaluation(
        networkKey: String,
        strategyId: String,
        handshakeSuccess: Boolean,
        bytesDownloaded: Long,
        elapsedMs: Long,
    ) {
        val networkMap = statsByNetwork.getOrPut(networkKey) { linkedMapOf() }
        val prev = networkMap[strategyId] ?: StrategyRecord(strategyId)
        val safeBytes = bytesDownloaded.coerceAtLeast(0L)
        val safeMs = elapsedMs.coerceAtLeast(1L)
        val measuredBps = if (handshakeSuccess) safeBytes * 1000.0 / safeMs else 0.0
        val newAvgBps = when {
            !handshakeSuccess -> prev.avgThroughputBps
            prev.successes == 0 || prev.avgThroughputBps <= 0.0 -> measuredBps
            else -> EWMA_ALPHA * measuredBps + (1.0 - EWMA_ALPHA) * prev.avgThroughputBps
        }
        val updated = prev.copy(
            attempts = prev.attempts + 1,
            successes = if (handshakeSuccess) prev.successes + 1 else prev.successes,
            consecutiveFailures = if (handshakeSuccess) 0 else prev.consecutiveFailures + 1,
            avgThroughputBps = newAvgBps,
            lastThroughputBps = if (handshakeSuccess) measuredBps else 0.0,
            lastEvaluatedAtMs = clockMs(),
            usageSinceEvalMs = 0L,
        )
        networkMap[strategyId] = updated
        persistence.save(statsByNetwork)
    }

    fun recordEvaluation(networkKey: String, strategyId: String, result: ThroughputProbeResult) {
        recordEvaluation(
            networkKey = networkKey,
            strategyId = strategyId,
            handshakeSuccess = result.handshakeSuccess,
            bytesDownloaded = result.bytesDownloaded,
            elapsedMs = result.elapsedMs,
        )
    }

    @Synchronized
    fun recordFailure(networkKey: String, strategyId: String) {
        val networkMap = statsByNetwork.getOrPut(networkKey) { linkedMapOf() }
        val prev = networkMap[strategyId] ?: StrategyRecord(strategyId)
        networkMap[strategyId] = prev.copy(
            attempts = prev.attempts + 1,
            consecutiveFailures = prev.consecutiveFailures + 1,
            lastThroughputBps = 0.0,
        )
        persistence.save(statsByNetwork)
    }

    @Synchronized
    fun recordUsage(networkKey: String, strategyId: String, durationMs: Long) {
        if (durationMs <= 0L) return
        val networkMap = statsByNetwork.getOrPut(networkKey) { linkedMapOf() }
        val prev = networkMap[strategyId] ?: StrategyRecord(strategyId)
        networkMap[strategyId] = prev.copy(
            totalUsageMs = prev.totalUsageMs + durationMs,
            usageSinceEvalMs = prev.usageSinceEvalMs + durationMs,
        )
        persistence.save(statsByNetwork)
    }

    @Synchronized
    fun needsReevaluation(networkKey: String, strategyId: String): Boolean {
        val record = statsByNetwork[networkKey]?.get(strategyId) ?: return true
        if (record.attempts == 0) return true
        if (record.consecutiveFailures > 0) return true
        if (record.usageSinceEvalMs >= reevalIntervalMs) return true
        return false
    }

    @Synchronized
    fun recordsFor(networkKey: String): Map<String, StrategyRecord> =
        statsByNetwork[networkKey]?.toMap().orEmpty()

    fun scoreOf(record: StrategyRecord): Double {
        if (record.attempts <= 0) return UNTRIED_BASELINE_SCORE
        if (record.successes <= 0) return -10.0 * record.consecutiveFailures.coerceAtLeast(1)
        val successRate = record.successes.toDouble() / record.attempts
        val throughputMbps = (record.avgThroughputBps / 125_000.0).coerceAtMost(100.0)
        val failurePenalty = record.consecutiveFailures * 25.0
        return (successRate * 100.0 + throughputMbps - failurePenalty).coerceAtLeast(1.0)
    }

    companion object {
        const val DEFAULT_EPSILON = 0.1
        const val REEVAL_INTERVAL_MS = 30L * 60L * 1000L
        private const val EWMA_ALPHA = 0.7
        private const val UNTRIED_BASELINE_SCORE = 50.0

        val DEFAULT_ORDER_IDS: List<String> = listOf(
            DirectStrategyKind.FRAGMENT_RANDOM.id,
            DirectStrategyKind.MIXED.id,
            DirectStrategyKind.TCP_ONLY.id,
            DirectStrategyKind.NOISE.id,
        )
    }
}
