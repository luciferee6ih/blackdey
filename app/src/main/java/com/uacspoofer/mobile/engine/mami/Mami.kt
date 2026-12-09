// Mami engine facade for Blackdey. Catalog core ported from MLM VPN (github.com/mlmvpn, GPL-3.0).
package com.uacspoofer.mobile.engine.mami

import android.content.Context
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.profiles.ProfileStore
import com.uacspoofer.mobile.profiles.ProxyProfile
import com.uacspoofer.mobile.profiles.SubscriptionConfigParser
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * Mami on the existing Xray engine (same path as Argo): fetch the owner's signed catalog,
 * rank servers by a real connect probe (8 in parallel, 6 s each), import fastest-first into the
 * Xray server list, and keep a fastest-first id order for failover. Falls back to the last good
 * catalog when the service or network is down. Refreshes at most every 30 minutes unless forced.
 */
object Mami {
    private const val PROBE_TIMEOUT_MS = 6_000
    @Volatile private var order: List<String> = emptyList()

    private val ranker = MamiRanker(maxConcurrent = 8) { link -> probe(link) }

    /** Blocking; call off the main thread. Returns a Persian status line. */
    fun refresh(context: Context, force: Boolean = false): String = runBlocking { refreshSuspend(context, force) }

    suspend fun refreshSuspend(context: Context, force: Boolean = false): String = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        if (!MamiConfig.isConfigured(app)) return@withContext "مامی: آدرس سرویس و منبع امضاشده تنظیم نشده"
        val fresh = force || System.currentTimeMillis() - MamiConfig.lastFetchMs(app) > MamiConfig.MIN_REFRESH_INTERVAL_MS
        val links: List<String> = if (!fresh) MamiConfig.cachedLinks(app) else try {
            val source = MamiConfig.parseSource(MamiConfig.sourceJson(app))
            val res = MamiCatalog.fetch(app, MamiConfig.baseUrl(app), source)
            if (res.links.isNotEmpty()) { MamiConfig.cacheCatalog(app, res.links); ranker.reset() }
            log("[MAMI] catalog ${res.links.size} link(s) from ${res.host} ${res.decryptMode}")
            res.links.ifEmpty { MamiConfig.cachedLinks(app) }
        } catch (e: Exception) {
            MamiConfig.setLastError(app, e.message)
            log("[MAMI] fetch failed: ${e.message}; using cache")
            MamiConfig.cachedLinks(app)
        }
        if (links.isEmpty()) return@withContext "مامی: سروری دریافت نشد"
        val ranked = ranker.rank(links)
        val usable = if (ranked.isEmpty()) links else ranked.map { it.link }
        val parsed = SubscriptionConfigParser.parse(usable.joinToString("\n"))
        val byLink = parsed.profiles
        ProfileStore(app).importProfiles(byLink)
        order = byLink.map { it.id }
        log("[MAMI] imported ${byLink.size}, reachable ${ranked.size}, best ${ranked.firstOrNull()?.latencyMs ?: -1} ms")
        "مامی: ${byLink.size} سرور اضافه شد"
    }

    /** Fastest-first profile ids from the last refresh, for stepping to the next server. */
    fun orderedProfileIds(): List<String> = order

    private fun probe(link: String): Long? {
        val p: ProxyProfile = SubscriptionConfigParser.parse(link).profiles.firstOrNull() ?: return null
        if (p.serverHost.isBlank() || p.serverPort !in 1..65535) return null
        val start = System.nanoTime()
        return try {
            Socket().use { s -> s.connect(InetSocketAddress(p.serverHost, p.serverPort), PROBE_TIMEOUT_MS) }
            (System.nanoTime() - start) / 1_000_000
        } catch (_: Exception) { null }
    }

    private fun log(m: String) = runCatching { AppLogRepository.info(LogSource.SERVICE, m) }
}
