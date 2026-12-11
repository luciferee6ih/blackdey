package com.uacspoofer.mobile.engine.pow

import android.content.SharedPreferences
import org.json.JSONObject

/**
 * The MASQUE gateway (address:port + transport) that last carried a session on
 * one network, kept per network key in prefs.
 *
 * Why it exists: the core's own memory files (`lastconn`, endpoint cache) are
 * deleted after [PowQualityPolicy.CACHE_TTL_MS] (12 min) so a dead SIM path is
 * not retried forever. The side effect was that every connect more than 12
 * minutes after the last one started cold: UDP/1701 pass, TCP/443 edge, then a
 * full port scan, ~35 s, even though the same network had a known fast
 * gateway. This memory outlives that cleanup, is tried once with a short
 * budget, and is dropped after [MAX_FAILS] misses in a row.
 */
internal data class PowGatewayPick(
    val peer: String,
    val transport: String,
    val okAtMs: Long,
    val fails: Int,
)

internal object PowGatewayMemory {
    private const val KEY_PREFIX = "pow_gw_"
    const val TTL_MS = 7L * 24 * 60 * 60 * 1000
    const val MAX_FAILS = 2

    fun encode(pick: PowGatewayPick): String = JSONObject()
        .put("peer", pick.peer)
        .put("transport", pick.transport)
        .put("ok_at", pick.okAtMs)
        .put("fails", pick.fails)
        .toString()

    fun decode(raw: String?): PowGatewayPick? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val json = JSONObject(raw)
            val peer = json.optString("peer").trim()
            if (!isPeer(peer)) return null
            PowGatewayPick(
                peer = peer,
                transport = json.optString("transport").trim().lowercase(),
                okAtMs = json.optLong("ok_at", 0L),
                fails = json.optInt("fails", 0).coerceAtLeast(0),
            )
        }.getOrNull()
    }

    /** `host:port` with a numeric port; IPv6 in brackets. */
    fun isPeer(value: String): Boolean {
        val port = value.substringAfterLast(':', "").toIntOrNull() ?: return false
        val host = value.substringBeforeLast(':', "")
        return port in 1..65535 && host.isNotBlank()
    }

    /**
     * The pick to try first, or null when there is none, it expired, it failed
     * too often, or it was won on a different MASQUE transport than the one
     * this attempt will use (an H3 peer on 8443 means nothing to HTTP/2).
     */
    fun usable(pick: PowGatewayPick?, transport: String, nowMs: Long): PowGatewayPick? {
        if (pick == null) return null
        if (pick.fails >= MAX_FAILS) return null
        if (nowMs - pick.okAtMs > TTL_MS || pick.okAtMs > nowMs + 60_000L) return null
        if (pick.transport.isNotBlank() && transport.isNotBlank() &&
            pick.transport != transport.trim().lowercase()
        ) return null
        return pick
    }

    /**
     * Only plain MASQUE runs honour `forced_peer`: the experimental native H3
     * path returns before the core reads it, and the carried H3-over-H2 and
     * saved-only H2 recipes pick their own peers.
     */
    fun eligible(protocols: List<String>, transport: String, linkRecipe: String): Boolean =
        "masque" in protocols &&
            transport != PowCoreConfig.NATIVE_H3_OVER_H2 &&
            transport != PowCoreConfig.NATIVE_H3_EXPERIMENTAL &&
            linkRecipe != PowCoreConfig.RECIPE_MASQUE_H3_EXPERIMENTAL &&
            linkRecipe != PowCoreConfig.RECIPE_MASQUE_H3_OVER_H2 &&
            linkRecipe != PowCoreConfig.RECIPE_MASQUE_H2_SAVED

    fun afterSuccess(peer: String, transport: String, nowMs: Long): PowGatewayPick? =
        if (isPeer(peer)) PowGatewayPick(peer, transport.trim().lowercase(), nowMs, 0) else null

    fun afterFailure(pick: PowGatewayPick?): PowGatewayPick? =
        pick?.copy(fails = pick.fails + 1)?.takeIf { it.fails < MAX_FAILS }

    fun key(networkKey: String): String = KEY_PREFIX + networkKey

    fun load(prefs: SharedPreferences, networkKey: String): PowGatewayPick? =
        decode(prefs.getString(key(networkKey), null))

    fun save(prefs: SharedPreferences, networkKey: String, pick: PowGatewayPick?) {
        val editor = prefs.edit()
        if (pick == null) editor.remove(key(networkKey)) else editor.putString(key(networkKey), encode(pick))
        editor.apply()
    }

    fun clearAll(prefs: SharedPreferences): Int {
        val keys = prefs.all.keys.filter { it.startsWith(KEY_PREFIX) }
        if (keys.isEmpty()) return 0
        val editor = prefs.edit()
        keys.forEach(editor::remove)
        editor.apply()
        return keys.size
    }
}
