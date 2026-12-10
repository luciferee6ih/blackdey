package com.uacspoofer.mobile.engine.geph

/**
 * Pure-JVM exit memory, attempt budget planner, and Geph + Direct split helpers.
 *
 * Addresses provable slowness causes in [GephConnectionCoordinator]:
 *  1. Sequential exit stalling: speculative remembered/measured exits use a fast-fail budget
 *     ([FAST_EXIT_BUDGET_MS]) before falling back to `auto` ([DEFAULT_CONNECT_BUDGET_MS]),
 *     cutting worst-case connect delay from 150s+ down to ~22s before fallback.
 *  2. Missing per-network exit memory: remembers fastest healthy exit per network key with a 12h
 *     TTL ([EXIT_MEMORY_TTL_MS]), and invalidates failed exits on that network immediately so
 *     Wi-Fi / cellular ISP switches do not reuse stale or blocked routes.
 *  3. Geph + Direct split: enables domestic bypass (`DomesticDirect` / `DomesticSocksSplit`) by
 *     default so `.ir` and Iranian destinations do not traverse Geph's overseas tunnel.
 *
 * TODO(geph-probe): `GephProbe.kt` was not present in the provided source set. Parallel exit
 *  probing requires isolated `cache` SQLite files and `control_listen_unix` sockets per concurrent
 *  `geph5-client` process so parallel probes do not collide on `dir(app)/ctl`.
 */
object GephExitPlanner {

    const val EXIT_MEMORY_TTL_MS: Long = 12L * 3600L * 1000L
    const val FAILURE_COOLDOWN_MS: Long = 30L * 60L * 1000L
    const val DEFAULT_CONNECT_BUDGET_MS: Long = 75_000L
    const val FAST_EXIT_BUDGET_MS: Long = 22_000L
    const val PROBE_TIMEOUT_MS: Int = 4_500
    const val MAX_MEMORY_NETWORKS: Int = 32

    enum class Source {
        USER_SELECTED,
        NETWORK_MEMORY,
        GLOBAL_MEASURED,
        AUTO_FALLBACK,
        AUTO_PRIMARY,
    }

    data class Attempt(
        val exit: GephExitChoice,
        val budgetMs: Long,
        val source: Source,
    )

    data class SplitPlan(
        val domesticDirectEnabled: Boolean,
        val directUpstreamRequested: Boolean,
        val directUpstreamActive: Boolean,
    )

    fun plan(
        prefs: GephSettings,
        networkKey: String,
        networkMemory: Map<String, Map<String, GephNetworkExitEntry>>,
        globalPings: Map<String, GephPing>,
        exits: List<GephExit>,
        level: GephLevel,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = EXIT_MEMORY_TTL_MS,
        fullBudgetMs: Long = DEFAULT_CONNECT_BUDGET_MS,
        fastBudgetMs: Long = FAST_EXIT_BUDGET_MS,
    ): List<Attempt> {
        if (prefs.countryCode.isNotBlank()) {
            val choice = GephExitChoice(prefs.countryCode.trim().uppercase(), prefs.city.trim().ifBlank { null })
            return listOf(Attempt(choice, fullBudgetMs, Source.USER_SELECTED))
        }

        val allowed = if (exits.isEmpty()) null else GephExits.countries(exits, level).map { it.code }.toSet()
        val failedOnNetwork = GephExitMemory.failedCountries(networkMemory, networkKey, nowMs)

        val networkBest = GephExitMemory.fastestForNetwork(networkMemory, networkKey, allowed, nowMs, ttlMs)
        if (networkBest != null) {
            return listOf(
                Attempt(
                    exit = GephExitChoice(networkBest.country, networkBest.city.ifBlank { null }),
                    budgetMs = fastBudgetMs,
                    source = Source.NETWORK_MEMORY,
                ),
                Attempt(
                    exit = GephExitChoice.AUTO,
                    budgetMs = fullBudgetMs,
                    source = Source.AUTO_FALLBACK,
                ),
            )
        }

        val filteredGlobal = globalPings.filterKeys { it !in failedOnNetwork }
        val globalBest = GephExits.fastestMeasured(filteredGlobal, allowed, nowMs, ttlMs)
        if (globalBest != null) {
            return listOf(
                Attempt(
                    exit = GephExitChoice(globalBest),
                    budgetMs = fastBudgetMs,
                    source = Source.GLOBAL_MEASURED,
                ),
                Attempt(
                    exit = GephExitChoice.AUTO,
                    budgetMs = fullBudgetMs,
                    source = Source.AUTO_FALLBACK,
                ),
            )
        }

        return listOf(Attempt(GephExitChoice.AUTO, fullBudgetMs, Source.AUTO_PRIMARY))
    }

    fun planSplit(
        directSplitPref: Boolean,
        guardIranDirect: Boolean,
        directUpstreamPref: Boolean,
        proxyMode: Boolean,
    ): SplitPlan {
        // DomesticDirect + DomesticSocksSplit handle Iranian destinations in both TUN and proxy
        // mode when split is enabled.
        val domesticDirectEnabled = directSplitPref || guardIranDirect
        // TODO(direct-upstream): geph5-client Config (GephConfig.KEYS) has no upstream proxy
        //  field and uses #[serde(deny_unknown_fields)], so directUpstream cannot be wired yet.
        val directUpstreamActive = false
        return SplitPlan(
            domesticDirectEnabled = domesticDirectEnabled,
            directUpstreamRequested = directUpstreamPref && !proxyMode,
            directUpstreamActive = directUpstreamActive,
        )
    }
}

data class GephNetworkExitEntry(
    val country: String,
    val city: String = "",
    val ok: Boolean,
    val ms: Long?,
    val atMs: Long,
)

object GephExitMemory {

    fun normalizeNetworkKey(raw: String?): String =
        raw?.trim()?.takeIf { it.isNotEmpty() } ?: "default"

    fun buildNetworkKey(
        transport: String,
        interfaceName: String?,
        dnsServers: List<String>,
    ): String {
        val cleanTransport = transport.trim().lowercase().ifBlank { "other" }
        val cleanIface = interfaceName?.trim().orEmpty()
        val cleanDns = dnsServers.map { it.trim() }.filter { it.isNotEmpty() }.sorted().distinct()
        if (cleanIface.isEmpty() && cleanDns.isEmpty()) return "$cleanTransport:default"
        val fingerprint = sha256Hex("$cleanIface|${cleanDns.joinToString(",")}").take(12)
        return "$cleanTransport:$fingerprint"
    }

    fun record(
        memory: Map<String, Map<String, GephNetworkExitEntry>>,
        networkKey: String,
        country: String,
        city: String = "",
        ok: Boolean,
        ms: Long?,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = GephExitPlanner.EXIT_MEMORY_TTL_MS,
        maxNetworks: Int = GephExitPlanner.MAX_MEMORY_NETWORKS,
    ): Map<String, Map<String, GephNetworkExitEntry>> {
        val code = country.trim().uppercase().takeIf { it.length == 2 } ?: return memory
        val netKey = normalizeNetworkKey(networkKey)
        val cleanMs = if (ok && ms != null && ms >= 0L) ms else null
        val entry = GephNetworkExitEntry(
            country = code,
            city = city.trim(),
            ok = ok && cleanMs != null,
            ms = cleanMs,
            atMs = nowMs,
        )

        val pruned = LinkedHashMap<String, Map<String, GephNetworkExitEntry>>()
        for ((k, entries) in memory) {
            val validEntries = entries.filterValues { nowMs - it.atMs in 0L..ttlMs }
            if (validEntries.isNotEmpty()) pruned[k] = validEntries
        }

        val updatedForNet = (pruned[netKey] ?: emptyMap()) + (code to entry)
        pruned[netKey] = updatedForNet

        if (pruned.size <= maxNetworks) return pruned
        val newest = pruned.entries
            .sortedByDescending { (_, map) -> map.values.maxOfOrNull { it.atMs } ?: 0L }
            .take(maxNetworks)
        return LinkedHashMap<String, Map<String, GephNetworkExitEntry>>(newest.size).apply {
            newest.forEach { put(it.key, it.value) }
        }
    }

    fun fastestForNetwork(
        memory: Map<String, Map<String, GephNetworkExitEntry>>,
        networkKey: String,
        allowed: Set<String>?,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = GephExitPlanner.EXIT_MEMORY_TTL_MS,
    ): GephNetworkExitEntry? {
        val netEntries = memory[normalizeNetworkKey(networkKey)] ?: return null
        return netEntries.values
            .filter { e ->
                e.ok && e.ms != null && e.ms >= 0L &&
                    nowMs - e.atMs in 0L..ttlMs &&
                    (allowed == null || e.country in allowed)
            }
            .minByOrNull { it.ms!! }
    }

    fun failedCountries(
        memory: Map<String, Map<String, GephNetworkExitEntry>>,
        networkKey: String,
        nowMs: Long = System.currentTimeMillis(),
        cooldownMs: Long = GephExitPlanner.FAILURE_COOLDOWN_MS,
    ): Set<String> {
        val netEntries = memory[normalizeNetworkKey(networkKey)] ?: return emptySet()
        return netEntries.values
            .filter { !it.ok && nowMs - it.atMs in 0L..cooldownMs }
            .mapTo(HashSet()) { it.country }
    }
}

/**
 * Pure-JVM Iranian destination matcher helper for Geph + Direct split.
 *
 * TODO(category-ir): Runtime SOCKS split uses `DomesticDirect` / `DomesticSocksSplit` (whose
 *  internal rule list is outside the provided source files). If `DomesticDirect` does not bundle
 *  the full `category-ir` geosite domain list, load `category-ir` into `DomesticDirect` here.
 */
object GephDirectSplit {
    fun isIranianDomain(host: String): Boolean {
        val normalized = host.trim().trimEnd('.').lowercase()
        if (normalized.isEmpty()) return false
        return normalized == "ir" || normalized.endsWith(".ir")
    }
}
