package com.uacspoofer.mobile.simorgh.auto

import android.content.Context
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.chain.ChainAppLog
import com.uacspoofer.mobile.engine.chain.ChainAvailability
import com.uacspoofer.mobile.engine.chain.ChainInner
import com.uacspoofer.mobile.engine.chain.ChainNetProbe
import com.uacspoofer.mobile.engine.chain.ChainOuter
import com.uacspoofer.mobile.engine.chain.ChainRunner
import com.uacspoofer.mobile.engine.chain.ChainSpecs
import com.uacspoofer.mobile.engine.chain.ChainStore
import com.uacspoofer.mobile.engine.chain.CoreInputStore
import com.uacspoofer.mobile.engine.chain.InnerLeg
import com.uacspoofer.mobile.engine.chain.NoOuterLeg
import com.uacspoofer.mobile.engine.chain.OuterLeg
import com.uacspoofer.mobile.engine.chain.legs.DirectOuterLeg
import com.uacspoofer.mobile.engine.chain.legs.DnsttInnerLeg
import com.uacspoofer.mobile.engine.chain.legs.SingBoxInnerLeg
import com.uacspoofer.mobile.engine.chain.legs.SnowflakeInnerLeg
import com.uacspoofer.mobile.engine.chain.legs.TorInnerLeg
import com.uacspoofer.mobile.engine.chain.legs.UnboundedInnerLeg
import com.uacspoofer.mobile.engine.donated.DonatedQuicSource
import com.uacspoofer.mobile.engine.lantern.LanternConfigs
import com.uacspoofer.mobile.engine.wireguard.WgProbe
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Race probes for the engines that run on the chain plumbing without the VPN service: the
 * same legs, runner, real request and exit check as a real connect, on loopback ports only,
 * stopped as soon as the result is known. Engines whose legs need the VPN service to protect
 * their sockets (WARP, Psiphon) are not raced; Auto tries them in order as before.
 */
class ChainEngineProber(context: Context) : EngineProber {
    private val app = context.applicationContext

    override suspend fun probe(mode: EngineMode): RaceWin? = withContext(Dispatchers.IO) {
        val spec = ChainSpecs.of(mode) ?: return@withContext null
        if (!raceable(app, mode)) return@withContext null
        val log: (String) -> Unit = { AppLogRepository.info(LogSource.SERVICE, "${spec.tag} race: $it") }
        val outer: OuterLeg = when (spec.outer) {
            ChainOuter.DIRECT -> DirectOuterLeg(app, log)
            ChainOuter.NONE -> NoOuterLeg
            ChainOuter.WARP -> return@withContext null
        }
        val inner: InnerLeg = when (spec.inner) {
            ChainInner.TOR -> TorInnerLeg(app, log)
            ChainInner.SNOWFLAKE -> SnowflakeInnerLeg(app, log)
            ChainInner.DNSTT -> DnsttInnerLeg(app, log)
            ChainInner.UNBOUNDED -> UnboundedInnerLeg(app, log)
            ChainInner.DONATED_QUIC -> SingBoxInnerLeg(app, "Hysteria2/TUIC", "libfoxybox.so", { DonatedQuicSource.candidates(app) }, { cfg -> listOf("run", "-c", cfg, "-D", File(cfg).parent.orEmpty(), "--disable-color") }, log, firewall = com.uacspoofer.mobile.engine.firewall.FirewallEngine.QUIC)
            ChainInner.V2 -> com.uacspoofer.mobile.engine.chain.legs.V2InnerLeg(app, log)
            ChainInner.LANTERN -> SingBoxInnerLeg(app, "Lantern", "liblantern.so", { LanternConfigs.candidates(CoreInputStore.get(app).of(EngineMode.LANTERN).items) }, { cfg -> listOf("run", "--config", cfg, "--geo-city-url=", "--geo-isp-url=") }, log, firewall = com.uacspoofer.mobile.engine.firewall.FirewallEngine.LANTERN)
            ChainInner.PSIPHON, ChainInner.GEPH, ChainInner.URNETWORK -> return@withContext null
        }
        val store = ChainStore.get(app)
        val runner = ChainRunner(spec, outer, inner, ChainNetProbe, ChainAppLog, freePort = { WgProbe.freePort() }, maxAttempts = RACE_ATTEMPTS)
        try {
            val session = runner.run(store.memory(mode)) { attempt, result -> runCatching { store.record(mode, attempt.key, result) } }
            RaceWin(mode, session.latencyMs, session.exitCountry)
        } catch (_: Throwable) {
            null
        } finally {
            // The real connect brings the engine up again under the VPN service.
            withContext(NonCancellable) {
                runCatching { inner.stop() }
                runCatching { outer.stop() }
            }
        }
    }

    companion object {
        /** A race probe is a first look, not the whole engine: two servers at most. */
        private const val RACE_ATTEMPTS = 2

        /** Engines Smart Auto can race (their legs run without the VPN service). */
        val RACEABLE: Set<EngineMode> = setOf(
            EngineMode.DIRECT_TOR, EngineMode.SNOWFLAKE, EngineMode.LANTERN,
            EngineMode.UNBOUNDED, EngineMode.DONATED_QUIC, EngineMode.DNSTT, EngineMode.V2,
        )

        fun raceable(context: Context, mode: EngineMode): Boolean {
            if (mode !in RACEABLE) return false
            val spec = ChainSpecs.of(mode) ?: return false
            return ChainAvailability.available(context, spec) &&
                runCatching { ChainAvailability.hasInputs(context, spec) }.getOrDefault(false)
        }

        /** Engines on one core binary are never probed together (shared work dirs and files). */
        fun group(mode: EngineMode): String = when (mode) {
            EngineMode.DIRECT_TOR, EngineMode.SNOWFLAKE -> "tor"
            EngineMode.LANTERN, EngineMode.DONATED_QUIC -> "singbox-${mode.id}"
            else -> mode.id
        }
    }
}
