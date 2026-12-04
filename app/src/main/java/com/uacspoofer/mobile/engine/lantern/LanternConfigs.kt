package com.uacspoofer.mobile.engine.lantern

import com.uacspoofer.mobile.engine.chain.CoreItem
import com.uacspoofer.mobile.engine.chain.legs.SingBoxCandidate
import com.uacspoofer.mobile.engine.singbox.SingBoxRunConfig

/**
 * Lantern engine inputs: lantern-box (sing-box) JSON configs an operator handed the user, the way
 * lantern-box's own README describes ("run the server binary and hand JSON configs to users"):
 * Samizdat, Reflex, Hysteria2X, WATER, AmneziaWG, ALGeneva and every stock sing-box protocol.
 *
 * Lantern's own network is not reachable this way: its servers and per-device credentials come
 * from Lantern's account and config API inside Lantern's apps, which this app does not use, and
 * no servers are taken out of Lantern's apps. The engine ships with nothing.
 */
object LanternConfigs {
    /** Entries to store from imported text: each JSON config (or outbound list) that holds at least one proxy outbound. */
    fun parseImport(text: String, fileName: String?): Pair<List<Pair<String, String>>, String?> {
        val found = runCatching { SingBoxRunConfig.proxyOutbounds(text) }.getOrNull()
            ?: return emptyList<Pair<String, String>>() to "JSON معتبر نیست؛ فایل کانفیگ lantern-box (sing-box) لازم است"
        if (found.isEmpty()) return emptyList<Pair<String, String>>() to "خروجی (outbound) پراکسی در این کانفیگ نیست"
        val name = fileName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
            ?: found.joinToString(", ") { "${it.type} ${it.server}".trim() }.take(48)
        return listOf(text.trim() to name) to "${found.size} خروجی"
    }

    internal fun candidates(items: List<CoreItem>): List<SingBoxCandidate> = items.flatMap { item ->
        runCatching { SingBoxRunConfig.proxyOutbounds(item.text) }.getOrDefault(emptyList()).map { f ->
            SingBoxCandidate("lantern:${item.id}:${f.tag}", "${f.type} ${f.server.ifBlank { f.tag }}", f)
        }
    }
}
