package com.uacspoofer.mobile.pool

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

object PoolTcpProber {
    suspend fun rank(
        endpoints: List<Pair<String, Int>>,
        timeoutMs: Int = 2500,
        concurrency: Int = 8
    ): Map<Pair<String, Int>, Long?> = withContext(Dispatchers.IO) {
        val distinct = endpoints.distinct()
        if (distinct.isEmpty()) return@withContext emptyMap()
        val gate = Semaphore(concurrency.coerceAtLeast(1))
        coroutineScope {
            val deferreds = distinct.map { endpoint ->
                async {
                    gate.withPermit {
                        val latency = probe(endpoint.first, endpoint.second, timeoutMs)
                        endpoint to latency
                    }
                }
            }
            deferreds.awaitAll().toMap()
        }
    }

    private fun probe(host: String, port: Int, timeoutMs: Int): Long? {
        val socket = Socket(Proxy.NO_PROXY)
        return try {
            socket.tcpNoDelay = true
            val start = System.nanoTime()
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            val elapsed = (System.nanoTime() - start) / 1_000_000L
            elapsed.coerceAtLeast(1L)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { socket.close() }
        }
    }

    fun <T> sortByLatency(
        items: List<T>,
        latencies: Map<Pair<String, Int>, Long?>,
        endpointOf: (T) -> Pair<String, Int>?
    ): List<T> = items.sortedWith(
        Comparator { a, b ->
            val epA = endpointOf(a)
            val epB = endpointOf(b)
            val latA = epA?.let { latencies[it] }
            val latB = epB?.let { latencies[it] }
            when {
                latA != null && latB != null -> latA.compareTo(latB)
                latA != null -> -1
                latB != null -> 1
                else -> 0
            }
        }
    )
}
