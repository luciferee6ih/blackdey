package com.uacspoofer.mobile.engine.outline

import android.content.Context
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.vpn.TunnelHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Takes Shadowmere's current list for the Outline pool ([OutlinePool]) through a tunnel that is
 * up. Shadowmere re-checks its keys every 20-40 minutes and its API hands out only the ones that
 * passed, so a fresh copy is worth more than the one built into the app. The site is filtered in
 * Iran: it is asked only through the running engine's local SOCKS (any engine), with the name
 * resolved at the far end ([TunnelHttp]), never on the phone's own line.
 *
 * Due [EVERY_MS] after the last answer; one that did not answer is asked again [RETRY_MS] after
 * the last try, not on every connect. The pages are read together; when a page or the API does
 * not answer, the subscription (the same keys in one request) fills in. Nothing is replaced
 * unless at least one usable key came back.
 */
object OutlinePoolRefresh {
    private const val PREFS = "outline_pool"
    private const val KEY_OK = "ok"
    private const val KEY_TRY = "try"
    const val EVERY_MS = 30 * 60_000L
    const val RETRY_MS = 10 * 60_000L

    private const val API = "https://shadowmere.xyz/api"
    /** Ten keys a page: a hundred pages is far beyond any list seen. */
    private const val MAX_PAGES = 100
    private const val TIMEOUT_MS = 20_000
    private const val MAX_BYTES = 512 * 1024

    /** Pure rule, for tests: due again [EVERY_MS] after an answer, [RETRY_MS] after a failed try. */
    fun due(now: Long, lastOk: Long, lastTry: Long): Boolean = now - lastTry >= RETRY_MS && now - lastOk >= EVERY_MS

    fun isDue(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return due(now, p.getLong(KEY_OK, 0L), p.getLong(KEY_TRY, 0L))
    }

    /**
     * Refreshes the pool through the local SOCKS at [socksPort] when it is due. Returns the number of
     * keys now in the pool, or null when nothing was fetched (not due, or no answer).
     */
    suspend fun refreshIfDue(context: Context, socksPort: Int): Int? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        if (socksPort <= 0 || !isDue(app, now)) return@withContext null
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putLong(KEY_TRY, now).apply()
        AppLogRepository.info(LogSource.SERVICE, "[OUTLINE] pool refresh: asking Shadowmere through the tunnel")
        val keys = runCatching { fetch(socksPort) }
            .onFailure { AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] pool refresh failed: ${it.message.orEmpty().take(120)}") }
            .getOrDefault(emptyList())
        if (keys.isEmpty()) {
            AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] pool refresh: no usable key came back; keeping the current pool")
            return@withContext null
        }
        val snapshot = OutlinePool.Snapshot(now, keys.take(OutlinePool.MAX_SERVERS))
        runCatching { OutlinePool.save(app, snapshot) }
            .onFailure { AppLogRepository.warning(LogSource.SERVICE, "[OUTLINE] refreshed pool not saved", it) }
        OutlineStore.get(app).setPool(snapshot.keys)
        prefs.edit().putLong(KEY_OK, now).apply()
        AppLogRepository.success(LogSource.SERVICE, "[OUTLINE] pool refresh: ${snapshot.keys.size} key(s) from Shadowmere")
        snapshot.keys.size
    }

    private suspend fun fetch(socksPort: Int): List<OutlineKey> = coroutineScope {
        fun get(url: String): String? = runCatching {
            TunnelHttp.get(url, "127.0.0.1", socksPort, TIMEOUT_MS, maxBytes = MAX_BYTES, userAgent = "Blackdey")
        }.getOrNull()
        fun page(n: Int): OutlinePool.Page? = get("$API/proxies/?is_active=true&page=$n")?.let(OutlinePool::parseShadowmerePage)

        val first = page(1)
        val gate = Semaphore(4)
        val rest = (2..(first?.pages ?: 1).coerceAtMost(MAX_PAGES))
            .map { n -> async(Dispatchers.IO) { gate.withPermit { page(n) } } }
            .awaitAll()
        val pages = listOfNotNull(first) + rest.filterNotNull()
        val out = LinkedHashMap<String, OutlineKey>()
        pages.forEach { p -> p.keys.forEach { out.putIfAbsent(it.id, it) } }
        // A page lost, or keys that moved between pages while a round was being written.
        if (first == null || rest.any { it == null } || out.size < first.count) {
            get("$API/sub/")?.let(OutlinePool::parseSubscription)?.forEach { out.putIfAbsent(it.id, it) }
        }
        out.values.toList()
    }
}
