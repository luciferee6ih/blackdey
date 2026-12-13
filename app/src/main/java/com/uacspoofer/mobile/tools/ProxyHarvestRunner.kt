package com.uacspoofer.mobile.tools

import com.uacspoofer.mobile.engine.addon.EngineRunner
import com.uacspoofer.mobile.engine.addon.NativeBins

import android.content.Context
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.profiles.ProfileStore
import com.uacspoofer.mobile.vpn.LivePing
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal object ProxyHarvestRunner {
    const val LIB_NAME = "libproxyharvest.so"
    const val LOG_TAG = "[PROXYHARVEST]"
    const val MAX_RUN_MS = 180_000L // 3 minutes hard cap

    fun binary(context: Context): File? {
        return NativeBins.find(context, LIB_NAME)
    }

    fun isBundled(context: Context): Boolean = binary(context) != null

    /**
     * Runs proxyharvest on-demand, streams progress lines via [onProgress], and imports resulting
     * SOCKS5 proxies into [ProfileStore]. Always kills the child process on cancellation or timeout.
     */
    suspend fun harvestAndImport(
        context: Context,
        onProgress: (String) -> Unit,
    ): Int = withContext(Dispatchers.IO) {
        binary(context) ?: error("فایل libproxyharvest.so در این بیلد موجود نیست")
        val outFile = File(context.applicationContext.cacheDir, "proxies.txt")
        runCatching { outFile.delete() }

        val upstreamPort = if (ConnectionStateStore.state.value == ConnectionState.CONNECTED) {
            runCatching { LivePing.socksEndpoint(context).second }.getOrNull()?.takeIf { it in 1..65535 }
        } else {
            null
        }

        val args = ProxyHarvestArgs.build(
            outFilePath = outFile.absolutePath,
            upstreamSocksPort = upstreamPort,
            top = 20,
            concurrency = 50,
        )
        AppLogRepository.info(LogSource.PROXY, "$LOG_TAG starting (upstream=${upstreamPort ?: "direct"})")
        val proc = try {
            EngineRunner.start(context, LIB_NAME, "harvest", args, context.applicationContext.cacheDir, linkerFallback = false)
        } catch (t: Throwable) {
            AppLogRepository.error(LogSource.PROXY, "$LOG_TAG could not start: ${t.message.orEmpty().take(160)}")
            throw t
        }
        // Reading the output blocks, so neither withTimeout nor cancellation can stop it by
        // themselves: a watchdog and a cancel hook end the process, which ends the stream.
        val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
        val watchdog = Thread({
            try {
                Thread.sleep(MAX_RUN_MS)
                timedOut.set(true)
                AppLogRepository.warning(LogSource.PROXY, "$LOG_TAG still running after ${MAX_RUN_MS / 1000}s; stopping it")
                killFully(proc)
            } catch (_: InterruptedException) {
            }
        }, "harvest-watchdog").apply { isDaemon = true; start() }
        val cancelHook = coroutineContext[Job]?.invokeOnCompletion { cause -> if (cause != null) killFully(proc) }

        try {
            proc.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { raw ->
                    val line = raw.replace('\r', ' ').trim()
                    if (line.isNotEmpty()) {
                        AppLogRepository.info(LogSource.PROXY, "$LOG_TAG ${line.take(200)}")
                        onProgress(line.take(90))
                    }
                }
            }
            proc.waitFor(5, TimeUnit.SECONDS)
            coroutineContext.ensureActive()
            if (timedOut.get()) AppLogRepository.warning(LogSource.PROXY, "$LOG_TAG timed out; importing what it found so far")
            if (!outFile.isFile) return@withContext 0
            val uris = parseOutputToSocksUris(outFile.readText())
            if (uris.isEmpty()) return@withContext 0
            // ProfileUriParser accepts socks5:// (scheme socks|socks5).
            val result = ProfileStore(context.applicationContext).importText(uris.joinToString("\n"))
            AppLogRepository.success(LogSource.PROXY, "$LOG_TAG imported ${result.importedCount} SOCKS5 profiles")
            result.importedCount
        } catch (c: CancellationException) {
            killFully(proc)
            throw c
        } finally {
            watchdog.interrupt()
            cancelHook?.dispose()
            killFully(proc)
            runCatching { outFile.delete() }
        }
    }

    internal fun parseOutputToSocksUris(raw: String): List<String> =
        raw.lines().mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@mapNotNull null
            val cols = trimmed.split('\t')
            val url = cols.getOrNull(0)?.trim().orEmpty()
            if (!url.startsWith("socks5://", ignoreCase = true)) return@mapNotNull null
            val cc = cols.getOrNull(1)?.trim().orEmpty().takeIf { it.isNotEmpty() && it != "-" }
            val ms = cols.getOrNull(2)?.trim().orEmpty().takeIf { it.isNotEmpty() }
            val tag = listOfNotNull("FreeSOCKS", cc, ms?.let { "${it}ms" }).joinToString("-")
            "$url#$tag"
        }

    private fun killFully(proc: Process) {
        runCatching { proc.destroy() }
        if (!runCatching { proc.waitFor(1_500L, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
            runCatching { proc.destroyForcibly() }
            runCatching { proc.waitFor(1_000L, TimeUnit.MILLISECONDS) }
        }
        runCatching { proc.inputStream.close() }
        runCatching { proc.errorStream.close() }
        runCatching { proc.outputStream.close() }
    }
}

