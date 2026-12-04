package com.uacspoofer.mobile.engine.argo

import android.content.Context
import com.uacspoofer.mobile.engine.npv.NpvImport
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.profiles.ProfileStore
import com.uacspoofer.mobile.profiles.SubscriptionConfigParser
import com.uacspoofer.mobile.profiles.SubscriptionManager

/**
 * Argo on the existing Xray engine. Argo configs are v2ray-style links (vless / vmess / trojan,
 * often behind Cloudflare tunnels) or a subscription file of them, plain or base64. They come
 * from two places only:
 *  - what the user obtained themselves: pasted links, a shared post, a subscription file;
 *  - the owner's collector: one subscription URL, set in the app. It ships empty; nothing is
 *    fetched until the owner or the user sets it.
 * No server is built in, and nothing is taken from any other VPN app or its bot.
 * Everything lands in the user's Xray configs (a collector as one subscription group), so Xray's
 * connect, Flux, split, proxy mode, LAN share and Auto apply unchanged.
 */
object Argo {
    /** The owner's collector subscription URL. Empty in this source: the owner sets it for a build. */
    const val OWNER_COLLECTOR_URL: String = ""

    private const val PREFS = "argo_v1"
    private const val KEY_COLLECTOR = "collector_url"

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
     * A file or text the user obtained: a subscription body (plain or base64) goes to Xray;
     * any Shadowsocks / Hysteria2 / TUIC links in it go to their engines as NPV import does.
     * Blocking; off the main thread. Returns the line for the toast.
     */
    fun importText(context: Context, text: String): String {
        val app = context.applicationContext
        val parsed = SubscriptionConfigParser.parse(text)
        val xray = if (parsed.profiles.isEmpty()) 0 else ProfileStore(app).importProfiles(parsed.profiles).importedCount
        val split = NpvImport.split(text)
        val others = if (split.shadowsocks.isEmpty() && split.quic.isEmpty()) null
        else NpvImport.importText(app, (split.shadowsocks + split.quic).joinToString("\n"))
        log("[ARGO] import: xray=$xray others=${others?.added ?: 0} invalid=${parsed.invalidCount}")
        val total = xray + (others?.added ?: 0)
        return if (total == 0) "کانفیگ معتبری پیدا نشد" else "Argo: $total کانفیگ اضافه شد"
    }

    /** Refreshes the collector into one Xray subscription group. Blocking; off the main thread. */
    fun refreshCollector(context: Context): String {
        val url = collectorUrl(context)
        if (url.isEmpty()) return "آدرس Collector تنظیم نشده است"
        log("[ARGO] collector refresh")
        return runCatching {
            val r = SubscriptionManager.importOrRefresh(context.applicationContext, url)
            log("[ARGO] collector: ${r.addedCount} config(s)")
            "Argo: ${r.addedCount} کانفیگ از Collector"
        }.getOrElse { e ->
            runCatching { AppLogRepository.warning(LogSource.SERVICE, "[ARGO] collector failed: ${e.message}") }
            "Collector در دسترس نبود"
        }
    }

    private fun log(message: String) {
        runCatching { AppLogRepository.info(LogSource.SERVICE, message) }
    }
}
