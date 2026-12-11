package com.uacspoofer.mobile.simorgh

import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.pow.PowEngineSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineChoiceChainTest {
    private val chainModes = setOf(EngineMode.WARP_PSIPHON, EngineMode.DIRECT_TOR, EngineMode.DIRECT_PSIPHON, EngineMode.DIRECT_URNETWORK)

    @Test
    fun everyBaseEngineHasARowAndNoChainIsARow() {
        val rowModes = EngineChoice.entries.mapNotNull { it.mode }.toSet()
        EngineMode.entries.filter { it !in chainModes }.forEach { assertTrue(it.name, it in rowModes) }
        chainModes.forEach { assertFalse(it.name, it in rowModes) }
        listOf(EngineMode.OPERA, EngineMode.FLUXCORE, EngineMode.OPENRUNG, EngineMode.SSTP, EngineMode.CLOUDFLARE)
            .forEach { m -> assertTrue(m.name, EngineChoice.entries.any { it.mode == m && it.subtitleFa.isNotBlank() }) }
    }

    @Test
    fun manualOrderIsTheOwnersOrderAndHoldsEveryRowOnce() {
        val manual = EngineChoice.manual()
        assertEquals(EngineChoice.entries.size - 1 - EngineChoice.FOLDED.size, manual.size)
        assertFalse(EngineChoice.UNBOUNDED_CORE in manual)
        assertEquals(manual.size, manual.toSet().size)
        assertFalse(EngineChoice.AUTO in manual)
        assertEquals(
            listOf("V2", "Xray", "Firefox VPN", "Windscribe", "WARP", "Psiphon", "Geph",
                "DIRECT UAC", "Cloudflare", "Opera Proxy", "Fluxcore", "Tor", "Tor Snowflake", "Lantern", "OpenRung", "URnetwork",
                "SSTP Proxy", "OpenVPN", "Amnezia", "Outline", "Hysteria2 / TUIC", "DNS Tunnel"),
            manual.map { it.title },
        )
    }

    @Test
    fun optionsResolveToTheChainModes() {
        val none = ChainOptions()
        assertEquals(ChainOptions.Resolved(EngineMode.UAC_POW, PowEngineSettings.EXIT_PSIPHON), none.resolve(EngineChoice.PSIPHON))
        assertEquals(ChainOptions.Resolved(EngineMode.UAC_POW, PowEngineSettings.EXIT_WARP), none.resolve(EngineChoice.WARP))
        assertEquals(ChainOptions.Resolved(EngineMode.TOR_WEBTUNNEL, null), none.resolve(EngineChoice.TOR))
        assertEquals(ChainOptions.Resolved(EngineMode.UAC_POW, PowEngineSettings.EXIT_CHAIN),
            none.copy(psiphon = PsiphonUnder.WARP).resolve(EngineChoice.PSIPHON))
        assertEquals(EngineMode.DIRECT_PSIPHON, none.copy(psiphon = PsiphonUnder.DIRECT).resolve(EngineChoice.PSIPHON)?.mode)
        assertEquals(EngineMode.DIRECT_TOR, none.copy(tor = TorUnder.DIRECT).resolve(EngineChoice.TOR)?.mode)
        assertEquals(EngineMode.WARP_PSIPHON, none.copy(warp = WarpChain.PSIPHON_EXIT).resolve(EngineChoice.WARP)?.mode)
        assertEquals(EngineMode.CLOUDFLARE, none.copy(warp = WarpChain.VLESS).resolve(EngineChoice.WARP)?.mode)
        assertEquals(EngineMode.GEPH, none.copy(psiphon = PsiphonUnder.WARP).resolve(EngineChoice.GEPH)?.mode)
        assertNull(none.resolve(EngineChoice.AUTO))
    }

    @Test
    fun chainSelectionsShowAsTheirBaseRow() {
        val o = ChainOptions()
        assertEquals(EngineChoice.PSIPHON, EngineChoice.current(false, EngineMode.UAC_POW, PowEngineSettings.EXIT_CHAIN, o))
        assertEquals(EngineChoice.PSIPHON, EngineChoice.current(false, EngineMode.UAC_POW, PowEngineSettings.EXIT_PSIPHON, o))
        assertEquals(EngineChoice.WARP, EngineChoice.current(false, EngineMode.UAC_POW, PowEngineSettings.EXIT_WARP, o))
        assertEquals(EngineChoice.PSIPHON, EngineChoice.current(false, EngineMode.DIRECT_PSIPHON, "", o))
        assertEquals(EngineChoice.TOR, EngineChoice.current(false, EngineMode.DIRECT_TOR, "", o))
        assertEquals(EngineChoice.WARP, EngineChoice.current(false, EngineMode.WARP_PSIPHON, "", o))
        assertEquals(EngineChoice.CLOUDFLARE, EngineChoice.current(false, EngineMode.CLOUDFLARE, "", o))
        assertEquals(EngineChoice.WARP, EngineChoice.current(false, EngineMode.CLOUDFLARE, "", o.copy(cloudflareViaWarp = true)))
        assertEquals(EngineChoice.AUTO, EngineChoice.current(true, EngineMode.DIRECT_TOR, "", o))
        EngineMode.entries.forEach { m -> assertTrue(m.name, EngineChoice.current(false, m, PowEngineSettings.EXIT_WARP, o) != EngineChoice.AUTO) }
    }

    @Test
    fun savedChainRowsMigrateToBaseEnginePlusOption() {
        val o = ChainOptions()
        assertEquals(EngineChoice.PSIPHON to o.copy(psiphon = PsiphonUnder.WARP), ChainOptions.migrate(EngineMode.UAC_POW, PowEngineSettings.EXIT_CHAIN, o))
        assertEquals(EngineChoice.PSIPHON to o.copy(psiphon = PsiphonUnder.DIRECT), ChainOptions.migrate(EngineMode.DIRECT_PSIPHON, "", o))
        assertEquals(EngineChoice.TOR to o.copy(tor = TorUnder.DIRECT), ChainOptions.migrate(EngineMode.DIRECT_TOR, "", o))
        assertEquals(EngineChoice.WARP to o.copy(warp = WarpChain.PSIPHON_EXIT), ChainOptions.migrate(EngineMode.WARP_PSIPHON, "", o))
        assertNull(ChainOptions.migrate(EngineMode.UAC_POW, PowEngineSettings.EXIT_WARP, o))
        assertNull(ChainOptions.migrate(EngineMode.XRAY_CF, "", o))
        // A migrated option resolves back to the very mode that was saved.
        listOf(
            Triple(EngineMode.UAC_POW, PowEngineSettings.EXIT_CHAIN, EngineMode.UAC_POW),
            Triple(EngineMode.DIRECT_PSIPHON, "", EngineMode.DIRECT_PSIPHON),
            Triple(EngineMode.DIRECT_TOR, "", EngineMode.DIRECT_TOR),
            Triple(EngineMode.WARP_PSIPHON, "", EngineMode.WARP_PSIPHON),
        ).forEach { (mode, exit, expected) ->
            val (row, next) = ChainOptions.migrate(mode, exit, o)!!
            assertEquals(expected, next.resolve(row)?.mode)
            assertEquals(row, EngineChoice.current(false, mode, exit, next))
        }
    }

    @Test
    fun directAndLanternChainsLiveOnTheirBaseRow() {
        val o = ChainOptions()
        assertEquals(EngineMode.UAC_DIRECT, o.resolve(EngineChoice.DIRECT)?.mode)
        assertEquals(EngineMode.DIRECT_TOR, o.copy(direct = DirectChain.TOR).resolve(EngineChoice.DIRECT)?.mode)
        assertEquals(EngineMode.DIRECT_PSIPHON, o.copy(direct = DirectChain.PSIPHON).resolve(EngineChoice.DIRECT)?.mode)
        assertEquals(EngineChoice.DIRECT, EngineChoice.current(false, EngineMode.DIRECT_TOR, "", o.copy(direct = DirectChain.TOR, directRow = true)))
        assertEquals(EngineChoice.TOR, EngineChoice.current(false, EngineMode.DIRECT_TOR, "", o.copy(direct = DirectChain.TOR, directRow = false)))
        assertEquals(EngineChoice.DIRECT, EngineChoice.current(false, EngineMode.DIRECT_PSIPHON, "", o.copy(direct = DirectChain.PSIPHON, directRow = true)))
        assertEquals(EngineMode.LANTERN, o.resolve(EngineChoice.LANTERN_CORE)?.mode)
        assertEquals(EngineMode.UNBOUNDED, o.copy(lantern = LanternVia.UNBOUNDED).resolve(EngineChoice.LANTERN_CORE)?.mode)
        assertEquals(EngineChoice.LANTERN_CORE, EngineChoice.current(false, EngineMode.UNBOUNDED, "", o))
        assertEquals(EngineChoice.LANTERN_CORE to o.copy(lantern = LanternVia.UNBOUNDED), ChainOptions.migrate(EngineMode.UNBOUNDED, "", o))
        // URnetwork: alone, over DIRECT from its own row, or from DIRECT UAC's row.
        assertEquals(EngineMode.URNETWORK, o.resolve(EngineChoice.URNETWORK)?.mode)
        assertEquals(EngineMode.DIRECT_URNETWORK, o.copy(urnetwork = UrnetworkUnder.DIRECT).resolve(EngineChoice.URNETWORK)?.mode)
        assertEquals(EngineMode.DIRECT_URNETWORK, o.copy(direct = DirectChain.URNETWORK).resolve(EngineChoice.DIRECT)?.mode)
        assertEquals(EngineChoice.URNETWORK, EngineChoice.current(false, EngineMode.DIRECT_URNETWORK, "", o))
        assertEquals(EngineChoice.DIRECT, EngineChoice.current(false, EngineMode.DIRECT_URNETWORK, "", o.copy(direct = DirectChain.URNETWORK, directRow = true)))
    }

    @Test
    fun optionIdsRoundTrip() {
        DirectChain.entries.forEach { assertEquals(it, DirectChain.fromId(it.id)) }
        LanternVia.entries.forEach { assertEquals(it, LanternVia.fromId(it.id)) }
        UrnetworkUnder.entries.forEach { assertEquals(it, UrnetworkUnder.fromId(it.id)) }
        PsiphonUnder.entries.forEach { assertEquals(it, PsiphonUnder.fromId(it.id)) }
        TorUnder.entries.forEach { assertEquals(it, TorUnder.fromId(it.id)) }
        WarpChain.entries.forEach { assertEquals(it, WarpChain.fromId(it.id)) }
        assertEquals(PsiphonUnder.NONE, PsiphonUnder.fromId("junk"))
        assertEquals(WarpChain.NONE, WarpChain.fromId(null))
    }
}
