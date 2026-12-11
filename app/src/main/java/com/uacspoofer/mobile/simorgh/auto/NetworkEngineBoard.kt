package com.uacspoofer.mobile.simorgh.auto

import android.content.Context
import com.uacspoofer.mobile.engine.EngineMode
import org.json.JSONObject

/**
 * Which engine works best on each network (operator for mobile data, SSID for Wi-Fi; the key is
 * [com.uacspoofer.mobile.engine.pow.PowNetworkScoreboard.networkKey]).
 *
 * The older per-network memory kept only the engine that connected LAST, and never learned from a
 * failure: a manual connect to a slow engine, or a fallback after the good one had a bad minute,
 * became "the engine for this network", and an engine that then failed there every time stayed
 * first until something else happened to connect. This board keeps successes, failures, latency
 * and recency per engine per network and picks the best one. Pure codec + scoring; [Store] persists.
 */
data class NetEngineStat(
    val ok: Int = 0,
    val fail: Int = 0,
    /** Smoothed tunnel latency of successful sessions, ms; 0 = unknown. */
    val latencyMs: Long = 0L,
    val lastOkMs: Long = 0L,
    val lastFailMs: Long = 0L,
    /** Failures since the last success. */
    val failStreak: Int = 0,
) {
    fun success(latency: Long?, nowMs: Long): NetEngineStat = copy(
        ok = (ok + 1).coerceAtMost(CAP),
        latencyMs = when {
            latency == null || latency <= 0L -> latencyMs
            latencyMs <= 0L -> latency
            else -> (latencyMs * 2 + latency) / 3
        },
        lastOkMs = nowMs,
        failStreak = 0,
    )

    fun failure(nowMs: Long): NetEngineStat = copy(
        fail = (fail + 1).coerceAtMost(CAP),
        lastFailMs = nowMs,
        failStreak = failStreak + 1,
    )

    companion object { const val CAP = 50 }
}

object NetworkEngineBoard {
    /** A win older than this is not evidence for today. */
    const val FRESH_MS = 14L * 24 * 60 * 60 * 1000
    /** Two failures in a row since the last win and the engine is not first any more. */
    const val MAX_FAIL_STREAK = 2
    const val MAX_NETWORKS = 24

    /**
     * Higher is better; null = not a candidate to lead (never worked here, stale, or failing now).
     * Success rate with a prior (2 ok / 1 fail) so one lucky connect does not beat a long record,
     * gently penalised by latency (300 ms costs ~10%).
     */
    fun score(stat: NetEngineStat, nowMs: Long): Double? {
        if (stat.ok <= 0 || stat.lastOkMs <= 0L) return null
        if (nowMs - stat.lastOkMs > FRESH_MS) return null
        if (stat.failStreak >= MAX_FAIL_STREAK) return null
        val rate = (stat.ok + 2.0) / (stat.ok + stat.fail + 3.0)
        val latency = if (stat.latencyMs > 0L) 1.0 / (1.0 + stat.latencyMs / 3_000.0) else 0.9
        return rate * latency
    }

    fun best(board: Map<EngineMode, NetEngineStat>, allowed: Collection<EngineMode>, nowMs: Long): EngineMode? =
        board.entries
            .filter { it.key in allowed }
            .mapNotNull { e -> score(e.value, nowMs)?.let { e.key to it } }
            .maxByOrNull { it.second }
            ?.first

    /** Engines that keep failing here go to the back of [plan], in their original order. */
    fun demoteFailing(plan: List<EngineMode>, board: Map<EngineMode, NetEngineStat>): List<EngineMode> {
        val failing = plan.filter { (board[it]?.failStreak ?: 0) >= MAX_FAIL_STREAK }
        return (plan - failing.toSet()) + failing
    }

    /** [plan] with this network's best engine first and its failing engines last. */
    fun reorder(plan: List<EngineMode>, board: Map<EngineMode, NetEngineStat>, nowMs: Long): List<EngineMode> {
        val demoted = demoteFailing(plan, board)
        val lead = best(board, plan, nowMs) ?: return demoted
        return listOf(lead) + (demoted - lead)
    }

    fun encode(all: Map<String, Map<EngineMode, NetEngineStat>>): String {
        val root = JSONObject()
        all.forEach { (net, board) ->
            val o = JSONObject()
            board.forEach { (mode, s) ->
                o.put(
                    mode.id,
                    JSONObject().put("ok", s.ok).put("fail", s.fail).put("ms", s.latencyMs)
                        .put("okAt", s.lastOkMs).put("failAt", s.lastFailMs).put("streak", s.failStreak),
                )
            }
            root.put(net, o)
        }
        return root.toString()
    }

    fun decode(raw: String?): Map<String, Map<EngineMode, NetEngineStat>> = runCatching {
        if (raw.isNullOrBlank()) return emptyMap()
        val root = JSONObject(raw)
        buildMap {
            root.keys().forEach { net ->
                val o = root.optJSONObject(net) ?: return@forEach
                val board = buildMap {
                    o.keys().forEach { id ->
                        val mode = EngineMode.entries.firstOrNull { it.id == id } ?: return@forEach
                        val s = o.optJSONObject(id) ?: return@forEach
                        put(
                            mode,
                            NetEngineStat(
                                ok = s.optInt("ok"), fail = s.optInt("fail"), latencyMs = s.optLong("ms"),
                                lastOkMs = s.optLong("okAt"), lastFailMs = s.optLong("failAt"),
                                failStreak = s.optInt("streak"),
                            ),
                        )
                    }
                }
                if (board.isNotEmpty()) put(net, board)
            }
        }
    }.getOrDefault(emptyMap())

    /** Newest-touched networks kept, oldest dropped past [MAX_NETWORKS]. */
    fun trim(all: Map<String, Map<EngineMode, NetEngineStat>>): Map<String, Map<EngineMode, NetEngineStat>> {
        if (all.size <= MAX_NETWORKS) return all
        return all.entries
            .sortedByDescending { e -> e.value.values.maxOf { maxOf(it.lastOkMs, it.lastFailMs) } }
            .take(MAX_NETWORKS)
            .associate { it.key to it.value }
    }

    class Store private constructor(context: Context) {
        private val prefs = context.applicationContext.getSharedPreferences("net_engine_board_v1", Context.MODE_PRIVATE)
        @Volatile private var all = decode(prefs.getString(KEY, null))

        fun board(networkKey: String?): Map<EngineMode, NetEngineStat> = networkKey?.let { all[it] }.orEmpty()

        @Synchronized
        fun record(networkKey: String?, mode: EngineMode, ok: Boolean, latencyMs: Long?, nowMs: Long = System.currentTimeMillis()) {
            if (networkKey.isNullOrBlank() || networkKey.endsWith(":unknown") && networkKey.startsWith("other")) return
            val board = all[networkKey].orEmpty()
            val stat = board[mode] ?: NetEngineStat()
            val next = if (ok) stat.success(latencyMs, nowMs) else stat.failure(nowMs)
            all = trim(all + (networkKey to (board + (mode to next))))
            prefs.edit().putString(KEY, encode(all)).apply()
        }

        @Synchronized
        fun clear() {
            all = emptyMap()
            prefs.edit().remove(KEY).apply()
        }

        companion object {
            private const val KEY = "board"
            @Volatile private var instance: Store? = null
            fun get(context: Context): Store = instance ?: synchronized(this) {
                instance ?: Store(context.applicationContext).also { instance = it }
            }
        }
    }
}
