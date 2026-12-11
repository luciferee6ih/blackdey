package com.uacspoofer.mobile.v2free

import android.content.Context
import com.uacspoofer.mobile.profiles.ProfileLatencyCache
import com.uacspoofer.mobile.profiles.SubscriptionManager
import com.uacspoofer.mobile.profiles.SubscriptionStore
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Manages public free-config feed toggles in prefs (`v2free_v1`), mapping each feed ID to its
 * imported Subscription ID and refreshing enabled feeds on foreground when older than 6 hours.
 */
internal object FreeFeedsManager {
    private const val PREFS = "v2free_v1"
    /** v2: the bundled feeds became the MIT list (2026-12-11); turn on its defaults once. */
    private const val KEY_INIT = "init_v2"
    private const val KEY_LAST_AUTO = "last_auto_ms"
    private const val STALE_MS = 6L * 3600_000L
    private val autoBusy = AtomicBoolean(false)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun ensureDefaults(context: Context) {
        val p = prefs(context)
        if (p.getBoolean(KEY_INIT, false)) return
        val edit = p.edit().putBoolean(KEY_INIT, true)
        FreeConfigFeeds.feeds(context).filter { it.defaultOn }.forEach { edit.putBoolean(enabledKey(it.id), true) }
        edit.apply()
    }

    fun isEnabled(context: Context, feedId: String): Boolean {
        ensureDefaults(context)
        return prefs(context).getBoolean(enabledKey(feedId), false)
    }

    fun subscriptionId(context: Context, feedId: String): String? =
        prefs(context).getString(subKey(feedId), null)?.takeIf { it.isNotBlank() }

    private fun setEnabled(context: Context, feedId: String, enabled: Boolean, subId: String? = null) {
        val edit = prefs(context).edit().putBoolean(enabledKey(feedId), enabled)
        if (subId != null) edit.putString(subKey(feedId), subId)
        else if (!enabled) edit.remove(subKey(feedId))
        edit.apply()
    }

    suspend fun toggleFeed(context: Context, feed: FreeConfigFeeds.Feed, enable: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            ensureDefaults(context)
            if (!enable) {
                val subId = subscriptionId(context, feed.id)
                setEnabled(context, feed.id, false, null)
                if (subId != null) {
                    val existing = SubscriptionStore(context).find(subId)
                    runCatching { SubscriptionManager.delete(context, subId) }
                    if (existing != null) {
                        runCatching { ProfileLatencyCache(context).removeAll(existing.profileIds.toSet()) }
                    }
                }
                return@withContext true
            }
            setEnabled(context, feed.id, true)
            importFeedWithMirrors(context, feed)
        }

    suspend fun refreshEnabledNow(context: Context): Pair<Int, Int> = withContext(Dispatchers.IO) {
        ensureDefaults(context)
        val enabled = FreeConfigFeeds.feeds(context).filter { isEnabled(context, it.id) }
        if (enabled.isEmpty()) return@withContext 0 to 0
        val gate = Semaphore(3)
        val results = coroutineScope {
            enabled.map { feed ->
                async { gate.withPermit { importFeedWithMirrors(context, feed) } }
            }.awaitAll()
        }
        prefs(context).edit().putLong(KEY_LAST_AUTO, System.currentTimeMillis()).apply()
        val ok = results.count { it }
        ok to (results.size - ok)
    }

    /** Called from a connected session only (battery): refreshes the on feeds older than 6 h. */
    suspend fun syncIfStale(context: Context) = withContext(Dispatchers.IO) {
        ensureDefaults(context)
        val p = prefs(context)
        val now = System.currentTimeMillis()
        val last = p.getLong(KEY_LAST_AUTO, 0L)
        val store = SubscriptionStore(context)
        val enabled = FreeConfigFeeds.feeds(context).filter { isEnabled(context, it.id) }
        val anyMissing = enabled.any { subscriptionId(context, it.id)?.let(store::find) == null }
        val anyStale = enabled.any { feed ->
            val sub = subscriptionId(context, feed.id)?.let(store::find)
            sub == null || (now - sub.updatedAt) >= STALE_MS
        }
        if (!anyMissing && !anyStale && (now - last) < STALE_MS) return@withContext
        if (!autoBusy.compareAndSet(false, true)) return@withContext
        try {
            refreshEnabledNow(context)
        } finally {
            autoBusy.set(false)
        }
    }

    private fun importFeedWithMirrors(context: Context, feed: FreeConfigFeeds.Feed): Boolean {
        val existingId = subscriptionId(context, feed.id)
        for (url in FreeConfigFeeds.mirrors(feed)) {
            val res = runCatching { SubscriptionManager.importOrRefresh(context, url, existingId) }.getOrNull()
            if (res != null) {
                setEnabled(context, feed.id, true, res.subscription.id)
                return true
            }
        }
        return false
    }

    private fun enabledKey(feedId: String) = "on_$feedId"
    private fun subKey(feedId: String) = "sub_$feedId"
}
