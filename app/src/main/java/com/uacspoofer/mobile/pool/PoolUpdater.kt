package com.uacspoofer.mobile.pool

import android.content.Context
import com.uacspoofer.mobile.engine.amnezia.AmneziaPool
import com.uacspoofer.mobile.engine.argo.Argo
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.vpn.TunnelHttp
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object PoolUpdater {
    const val EVERY_MS: Long = 6 * 3600_000L
    const val RETRY_MS: Long = 30 * 60_000L

    private const val PREFS = "pool_updater"
    private const val SOCKS_HOST = "127.0.0.1"
    private const val HTTP_TIMEOUT_MS = 20_000
    private const val MAX_BYTES = 1024 * 1024
    private const val USER_AGENT = "Blackdey"
    private const val MAX_ITEMS = 200

    fun due(now: Long, lastOk: Long, lastTry: Long): Boolean =
        now - lastTry >= RETRY_MS && now - lastOk >= EVERY_MS

    suspend fun refreshAllIfDue(context: Context, socksPort: Int): Int = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        if (socksPort <= 0) return@withContext 0

        val now = System.currentTimeMillis()
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        val sourcesMap = loadSources(app, socksPort)
        var updatedEngines = 0

        for ((engine, sources) in sourcesMap) {
            if (sources.isEmpty()) continue

            val lastOk = prefs.getLong("${engine}_ok", 0L)
            val lastTry = prefs.getLong("${engine}_try", 0L)
            if (!due(now, lastOk, lastTry)) continue

            prefs.edit().putLong("${engine}_try", now).apply()
            AppLogRepository.info(LogSource.SERVICE, "[POOL] starting update for $engine")

            try {
                val success = updateEngine(app, engine, sources, socksPort)
                if (success) {
                    prefs.edit().putLong("${engine}_ok", now).apply()
                    updatedEngines++
                    AppLogRepository.success(LogSource.SERVICE, "[POOL] engine $engine successfully updated")
                } else {
                    AppLogRepository.warning(LogSource.SERVICE, "[POOL] engine $engine produced no usable items")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLogRepository.warning(LogSource.SERVICE, "[POOL] engine $engine update failed: ${e.message.orEmpty().take(120)}")
            }
        }

        updatedEngines
    }

    private suspend fun loadSources(context: Context, socksPort: Int): Map<String, List<PoolSource>> {
        val overrideUrl = PoolSources.overrideUrl(context)
        if (!overrideUrl.isNullOrBlank()) {
            val fetched = runCatching {
                TunnelHttp.get(overrideUrl, SOCKS_HOST, socksPort, HTTP_TIMEOUT_MS, MAX_BYTES, USER_AGENT)
            }.getOrNull()
            if (!fetched.isNullOrBlank()) {
                val parsed = runCatching { PoolSources.parse(fetched) }.getOrNull()
                if (parsed != null && parsed.isNotEmpty()) {
                    PoolSources.saveCached(context, fetched)
                    return parsed
                }
            }
        }
        return PoolSources.load(context)
    }

    private suspend fun updateEngine(
        context: Context,
        engine: String,
        sources: List<PoolSource>,
        socksPort: Int
    ): Boolean {
        val collectedText = StringBuilder()
        for (source in sources) {
            val url = when (source) {
                is PoolSource.Telegram -> source.url
                is PoolSource.Raw -> source.url
            }
            val content = runCatching {
                TunnelHttp.get(url, SOCKS_HOST, socksPort, HTTP_TIMEOUT_MS, MAX_BYTES, USER_AGENT)
            }.onFailure {
                AppLogRepository.warning(LogSource.SERVICE, "[POOL] failed to fetch source: ${safeSourceLog(source)}")
            }.getOrNull() ?: continue

            when (source) {
                is PoolSource.Telegram -> {
                    val messages = TelegramHtmlExtractor.extract(content)
                    for (msg in messages) {
                        collectedText.append(msg).append("\n")
                    }
                }
                is PoolSource.Raw -> {
                    collectedText.append(content).append("\n")
                }
            }
        }

        val allText = collectedText.toString()
        if (allText.isBlank()) return false

        return when (engine) {
            "argo" -> updateArgo(context, allText)
            "amnezia" -> updateAmnezia(context, allText)
            "outline" -> updateOutline(context, allText)
            else -> false
        }
    }

    private suspend fun updateArgo(context: Context, text: String): Boolean {
        val rawLinks = PoolContentParser.links(text, setOf("vless", "vmess", "trojan"))
        if (rawLinks.isEmpty()) return false

        val parsedLinks = rawLinks.mapNotNull { link ->
            parseHostPort(link)?.let { ep -> link to ep }
        }
        if (parsedLinks.isEmpty()) return false

        val endpoints = parsedLinks.map { it.second }
        val latencies = PoolTcpProber.rank(endpoints)
        val ranked = PoolTcpProber.sortByLatency(parsedLinks, latencies) { it.second }
            .map { it.first }
            .take(MAX_ITEMS)

        if (ranked.isEmpty()) return false

        val saved = PoolStorage.save(context, "argo", ranked)
        if (!saved) return false

        val joined = ranked.joinToString("\n")
        Argo.importText(context, joined)
        AppLogRepository.info(LogSource.SERVICE, "[POOL] argo imported ${ranked.size} server(s)")
        return true
    }

    private fun updateAmnezia(context: Context, text: String): Boolean {
        val configs = PoolContentParser.wireGuardConfigs(text).take(MAX_ITEMS)
        if (configs.isEmpty()) return false

        val saved = PoolStorage.save(context, "amnezia", configs)
        if (!saved) return false

        AmneziaPool.invalidate()
        AppLogRepository.info(LogSource.SERVICE, "[POOL] amnezia cached ${configs.size} config(s)")
        return true
    }

    private fun updateOutline(context: Context, text: String): Boolean {
        val links = PoolContentParser.links(text, setOf("ss")).take(MAX_ITEMS)
        if (links.isEmpty()) return false

        val saved = PoolStorage.save(context, "outline", links)
        if (!saved) return false

        AppLogRepository.info(LogSource.SERVICE, "[POOL] outline cached ${links.size} ss link(s)")
        return true
    }

    fun parseHostPort(link: String): Pair<String, Int>? = runCatching {
        val uri = URI(link)
        val host = uri.host?.removePrefix("[")?.removeSuffix("]")
        val port = uri.port
        if (host != null && port in 1..65535) {
            host to port
        } else {
            val authority = uri.authority ?: link.substringAfter("://").substringBefore('/').substringBefore('?')
            val hostPort = authority.substringAfter('@')
            val (h, p) = if (hostPort.startsWith("[")) {
                val close = hostPort.indexOf(']')
                val h = hostPort.substring(1, close)
                val p = hostPort.substring(close + 1).removePrefix(":").toInt()
                h to p
            } else {
                val colon = hostPort.lastIndexOf(':')
                val h = hostPort.substring(0, colon)
                val p = hostPort.substring(colon + 1).toInt()
                h to p
            }
            if (h.isNotBlank() && p in 1..65535) h to p else null
        }
    }.getOrNull()

    private fun safeSourceLog(source: PoolSource): String = when (source) {
        is PoolSource.Telegram -> "t.me/s/${source.channel}"
        is PoolSource.Raw -> runCatching { URI(source.url).host ?: "raw" }.getOrDefault("raw")
    }
}
