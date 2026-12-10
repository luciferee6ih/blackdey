package com.uacspoofer.mobile.simorgh

import android.content.Context
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.pow.PowEngineSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** «لایهٔ زیر» of Psiphon: what Psiphon dials through. */
enum class PsiphonUnder(val id: String) {
    NONE("none"),
    /** Psiphon over WARP (WARP UAC's chain exit, [PowEngineSettings.EXIT_CHAIN]). */
    WARP("warp"),
    /** Psiphon over DIRECT UAC ([EngineMode.DIRECT_PSIPHON]). */
    DIRECT("direct");

    companion object {
        fun fromId(raw: String?) = entries.firstOrNull { it.id == raw } ?: NONE
    }
}

/** «لایهٔ زیر» of Tor: what Tor's bridge connection rides on. */
enum class TorUnder(val id: String) {
    NONE("none"),
    /** Tor's WebTunnel bridges over DIRECT UAC ([EngineMode.DIRECT_TOR]). */
    DIRECT("direct");

    companion object {
        fun fromId(raw: String?) = entries.firstOrNull { it.id == raw } ?: NONE
    }
}

/** What WARP is chained with. */
enum class WarpChain(val id: String) {
    NONE("none"),
    /** WARP first, Psiphon picks the exit ([EngineMode.WARP_PSIPHON]). */
    PSIPHON_EXIT("psiphon_exit"),
    /** WARP carried by the user's own VLESS (Worker) link, on Xray ([EngineMode.CLOUDFLARE]). */
    VLESS("vless");

    companion object {
        fun fromId(raw: String?) = entries.firstOrNull { it.id == raw } ?: NONE
    }
}

/**
 * The chain options of the base engines. The engine list shows only base engines; a chain is an
 * option on its base engine's settings page and picking that engine's row runs the chain.
 */
data class ChainOptions(
    val psiphon: PsiphonUnder = PsiphonUnder.NONE,
    val tor: TorUnder = TorUnder.NONE,
    val warp: WarpChain = WarpChain.NONE,
    /** The Cloudflare engine was last picked through WARP's VLESS option, not its own row. */
    val cloudflareViaWarp: Boolean = false,
) {
    /** The engine mode (and WARP UAC exit, when it is WARP UAC) that [choice] runs with these options. */
    fun resolve(choice: EngineChoice): Resolved? {
        val base = choice.mode ?: return null
        return when (choice) {
            EngineChoice.PSIPHON -> when (psiphon) {
                PsiphonUnder.NONE -> Resolved(EngineMode.UAC_POW, PowEngineSettings.EXIT_PSIPHON)
                PsiphonUnder.WARP -> Resolved(EngineMode.UAC_POW, PowEngineSettings.EXIT_CHAIN)
                PsiphonUnder.DIRECT -> Resolved(EngineMode.DIRECT_PSIPHON, null)
            }
            EngineChoice.TOR -> when (tor) {
                TorUnder.NONE -> Resolved(EngineMode.TOR_WEBTUNNEL, null)
                TorUnder.DIRECT -> Resolved(EngineMode.DIRECT_TOR, null)
            }
            EngineChoice.WARP -> when (warp) {
                WarpChain.NONE -> Resolved(EngineMode.UAC_POW, PowEngineSettings.EXIT_WARP)
                WarpChain.PSIPHON_EXIT -> Resolved(EngineMode.WARP_PSIPHON, null)
                WarpChain.VLESS -> Resolved(EngineMode.CLOUDFLARE, null)
            }
            else -> Resolved(base, choice.powExit)
        }
    }

    data class Resolved(val mode: EngineMode, val powExit: String?)

    companion object {
        /**
         * A selection an older build saved as a chain row, read as its base engine plus the
         * option. Null when [mode] / [powExit] is not a chain.
         */
        fun migrate(mode: EngineMode, powExit: String, current: ChainOptions): Pair<EngineChoice, ChainOptions>? = when {
            mode == EngineMode.UAC_POW && powExit == PowEngineSettings.EXIT_CHAIN ->
                EngineChoice.PSIPHON to current.copy(psiphon = PsiphonUnder.WARP)
            mode == EngineMode.DIRECT_PSIPHON -> EngineChoice.PSIPHON to current.copy(psiphon = PsiphonUnder.DIRECT)
            mode == EngineMode.DIRECT_TOR -> EngineChoice.TOR to current.copy(tor = TorUnder.DIRECT)
            mode == EngineMode.WARP_PSIPHON -> EngineChoice.WARP to current.copy(warp = WarpChain.PSIPHON_EXIT)
            else -> null
        }
    }
}

/** Persists [ChainOptions]. */
class ChainOptionsStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(read())
    val options: StateFlow<ChainOptions> = mutable.asStateFlow()

    fun snapshot(): ChainOptions = mutable.value

    /** Whether the one-time move of an old chain-row selection into the options has run. */
    internal fun migrated(): Boolean = prefs.getBoolean(KEY_MIGRATED, false)

    internal fun markMigrated() {
        prefs.edit().putBoolean(KEY_MIGRATED, true).apply()
    }

    @Synchronized
    fun update(transform: (ChainOptions) -> ChainOptions) {
        val next = transform(mutable.value)
        prefs.edit()
            .putString(KEY_PSIPHON, next.psiphon.id)
            .putString(KEY_TOR, next.tor.id)
            .putString(KEY_WARP, next.warp.id)
            .putBoolean(KEY_CF_VIA_WARP, next.cloudflareViaWarp)
            .apply()
        mutable.value = next
    }

    private fun read() = ChainOptions(
        psiphon = PsiphonUnder.fromId(prefs.getString(KEY_PSIPHON, null)),
        tor = TorUnder.fromId(prefs.getString(KEY_TOR, null)),
        warp = WarpChain.fromId(prefs.getString(KEY_WARP, null)),
        cloudflareViaWarp = prefs.getBoolean(KEY_CF_VIA_WARP, false),
    )

    companion object {
        private const val PREFS = "engine_chain_options_v1"
        private const val KEY_PSIPHON = "psiphon_under"
        private const val KEY_TOR = "tor_under"
        private const val KEY_WARP = "warp_chain"
        private const val KEY_MIGRATED = "migrated_chain_rows"
        private const val KEY_CF_VIA_WARP = "cf_via_warp"

        @Volatile private var instance: ChainOptionsStore? = null

        fun get(context: Context): ChainOptionsStore = instance ?: synchronized(this) {
            instance ?: ChainOptionsStore(context.applicationContext).also { instance = it }
        }
    }
}
