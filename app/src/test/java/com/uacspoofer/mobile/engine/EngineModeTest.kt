package com.uacspoofer.mobile.engine

import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.vpn.ExitIpInfoRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineModeTest {
    @Test
    fun unknownStoredValueFallsBackToXray() {
        assertEquals(EngineMode.XRAY_CF, EngineMode.fromStored(null))
        assertEquals(EngineMode.XRAY_CF, EngineMode.fromStored(""))
        // "cloudflare" is engine 23 now; any other unknown id falls back to Xray.
        assertEquals(EngineMode.CLOUDFLARE, EngineMode.fromStored("cloudflare"))
        assertEquals(EngineMode.XRAY_CF, EngineMode.fromStored("no_such_engine"))
        assertEquals(EngineMode.XRAY_CF, EngineMode.fromStored("xray_cf"))
        assertEquals(EngineMode.TOR_WEBTUNNEL, EngineMode.fromStored("tor_webtunnel"))
        assertEquals(EngineMode.TOR_WEBTUNNEL, EngineMode.fromStored("TOR_WEBTUNNEL"))
        assertEquals(EngineMode.UAC_POW, EngineMode.fromStored("uac_pow"))
        assertEquals(EngineMode.UAC_POW, EngineMode.fromStored("UAC_POW"))
    }

    @Test
    fun engineFlagsAreExclusive() {
        assertTrue(EngineMode.XRAY_CF.isXray)
        assertFalse(EngineMode.XRAY_CF.isTor)
        assertFalse(EngineMode.XRAY_CF.isPow)
        assertTrue(EngineMode.TOR_WEBTUNNEL.isTor)
        assertFalse(EngineMode.TOR_WEBTUNNEL.isXray)
        assertFalse(EngineMode.TOR_WEBTUNNEL.isPow)
        assertTrue(EngineMode.UAC_POW.isPow)
        assertFalse(EngineMode.UAC_POW.isXray)
        assertFalse(EngineMode.UAC_POW.isTor)
    }

    @Test
    fun engineCanChangeOnlyWhenIdle() {
        assertTrue(canChangeEngineMode(ConnectionState.DISCONNECTED))
        assertTrue(canChangeEngineMode(ConnectionState.ERROR))
        assertFalse(canChangeEngineMode(ConnectionState.CONNECTING))
        assertFalse(canChangeEngineMode(ConnectionState.CONNECTED))
        assertFalse(canChangeEngineMode(ConnectionState.DISCONNECTING))
    }

    @Test
    fun toggledCyclesAllFourEngines() {
        assertEquals(EngineMode.TOR_WEBTUNNEL, EngineMode.XRAY_CF.toggled())
        assertEquals(EngineMode.UAC_POW, EngineMode.TOR_WEBTUNNEL.toggled())
        assertEquals(EngineMode.UAC_DIRECT, EngineMode.UAC_POW.toggled())
        assertEquals(EngineMode.FOXY_FIREFOX, EngineMode.UAC_DIRECT.toggled())
        assertEquals(EngineMode.WIREGUARD, EngineMode.FOXY_FIREFOX.toggled())
        assertEquals(EngineMode.GEPH, EngineMode.WIREGUARD.toggled())
        assertEquals(EngineMode.AMNEZIA, EngineMode.GEPH.toggled())
        assertEquals(EngineMode.OUTLINE, EngineMode.AMNEZIA.toggled())
        assertEquals(EngineMode.OPENVPN, EngineMode.OUTLINE.toggled())
        assertEquals(EngineMode.WARP_PSIPHON, EngineMode.OPENVPN.toggled())
        assertEquals(EngineMode.DIRECT_TOR, EngineMode.WARP_PSIPHON.toggled())
        assertEquals(EngineMode.DIRECT_PSIPHON, EngineMode.DIRECT_TOR.toggled())
        assertEquals(EngineMode.SNOWFLAKE, EngineMode.DIRECT_PSIPHON.toggled())
        assertEquals(EngineMode.LANTERN, EngineMode.SNOWFLAKE.toggled())
        assertEquals(EngineMode.UNBOUNDED, EngineMode.LANTERN.toggled())
        assertEquals(EngineMode.DONATED_QUIC, EngineMode.UNBOUNDED.toggled())
        assertEquals(EngineMode.DNSTT, EngineMode.DONATED_QUIC.toggled())
        assertEquals(EngineMode.OPERA, EngineMode.DNSTT.toggled())
        assertEquals(EngineMode.FLUXCORE, EngineMode.OPERA.toggled())
        assertEquals(EngineMode.OPENRUNG, EngineMode.FLUXCORE.toggled())
        assertEquals(EngineMode.SSTP, EngineMode.OPENRUNG.toggled())
        assertEquals(EngineMode.CLOUDFLARE, EngineMode.SSTP.toggled())
        assertEquals(EngineMode.V2, EngineMode.CLOUDFLARE.toggled())
        assertEquals(EngineMode.URNETWORK, EngineMode.V2.toggled())
        assertEquals(EngineMode.DIRECT_URNETWORK, EngineMode.URNETWORK.toggled())
        assertEquals(EngineMode.XRAY_CF, EngineMode.DIRECT_URNETWORK.toggled())
        assertEquals(EngineMode.AMNEZIA, EngineMode.fromStored("amnezia"))
        assertTrue(EngineMode.AMNEZIA.isAmnezia)
        assertEquals(EngineMode.OUTLINE, EngineMode.fromStored("outline"))
        assertTrue(EngineMode.OUTLINE.isOutline)
        assertEquals(EngineMode.OPENVPN, EngineMode.fromStored("openvpn"))
        assertTrue(EngineMode.OPENVPN.isOpenVpn)
        assertEquals(EngineMode.UAC_DIRECT, EngineMode.fromStored("uac_direct"))
        assertEquals(EngineMode.UAC_DIRECT, EngineMode.fromStored("act_hitch"))
        assertTrue(EngineMode.UAC_DIRECT.isDirect)
        assertFalse(EngineMode.UAC_DIRECT.isXray)
    }

    @Test
    fun torExitLookupDoesNotReuseXrayProfileCache() {
        assertEquals(
            "${ExitIpInfoRepository.TOR_LOOKUP_ID}:auto",
            ExitIpInfoRepository.lookupId("builtin:mci", torEngine = true),
        )
        assertEquals(
            "${ExitIpInfoRepository.TOR_LOOKUP_ID}:de",
            ExitIpInfoRepository.lookupId("builtin:mci", torEngine = true, "DE"),
        )
        assertEquals("builtin:mci", ExitIpInfoRepository.lookupId("builtin:mci", torEngine = false))
        assertEquals(
            "${ExitIpInfoRepository.POW_LOOKUP_ID}:auto",
            ExitIpInfoRepository.lookupId("builtin:mci", torEngine = false, powEngine = true),
        )
    }
}
