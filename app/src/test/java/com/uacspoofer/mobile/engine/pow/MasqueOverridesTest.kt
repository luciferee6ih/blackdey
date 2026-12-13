package com.uacspoofer.mobile.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MasqueOverridesTest {
    private val h2Plan = PowOuterPlan(listOf("masque"), "both", "h2", false, true, "MASQUE HTTP/2")
    private val h3Plan = PowOuterPlan(listOf("masque"), "v4", "h3", false, true, "MASQUE HTTP/3")
    private val baseJson = """{"protocol":"masque","gateway":false}"""

    // ---- operator mapping ----

    @Test
    fun mccMncMapsIranianOperators() {
        assertEquals(MasqueOperator.MCI, MasqueOperator.fromMccMnc("43211"))
        assertEquals(MasqueOperator.IRANCELL, MasqueOperator.fromMccMnc("43235"))
        assertEquals(MasqueOperator.RIGHTEL, MasqueOperator.fromMccMnc("43220"))
        assertEquals(MasqueOperator.IRANCELL, MasqueOperator.fromMccMnc("432-35"))
        assertEquals(MasqueOperator.MCI, MasqueOperator.fromMccMnc("432011"))
        assertEquals(MasqueOperator.OTHER, MasqueOperator.fromMccMnc("43214"))
    }

    @Test
    fun mccMncOutsideIranOrMissingIsUnknown() {
        assertNull(MasqueOperator.fromMccMnc(null))
        assertNull(MasqueOperator.fromMccMnc(""))
        assertNull(MasqueOperator.fromMccMnc("310260"))
        assertNull(MasqueOperator.fromMccMnc("432"))
    }

    @Test
    fun classifyPrefersServingNetworkThenSimThenName() {
        assertEquals(
            MasqueOperator.MCI,
            MasqueOperator.classify("cellular", networkOperator = "43211", simOperator = "43235", carrierClass = "irancell"),
        )
        assertEquals(
            MasqueOperator.RIGHTEL,
            MasqueOperator.classify("cellular", networkOperator = "", simOperator = "43220", carrierClass = "unknown"),
        )
        assertEquals(
            MasqueOperator.IRANCELL,
            MasqueOperator.classify("unknown", networkOperator = null, simOperator = null, carrierClass = "irancell"),
        )
        assertEquals(
            MasqueOperator.OTHER,
            MasqueOperator.classify("cellular", networkOperator = "", simOperator = "", carrierClass = "unknown"),
        )
    }

    @Test
    fun wifiAndEthernetUseTheDefaultEntryEvenWithAnIranianSim() {
        assertEquals(MasqueOperator.OTHER, MasqueOperator.classify("wifi", "43235", "43235", "irancell"))
        assertEquals(MasqueOperator.OTHER, MasqueOperator.classify("ethernet", "43211", "43211", "mci"))
    }

    @Test
    fun manualOperatorBeatsCarrierPickerWhichBeatsDetection() {
        assertEquals(
            MasqueOperator.RIGHTEL,
            MasqueOverrides.resolveOperator("rightel", PowCoreConfig.FIREWALL_MCI, MasqueOperator.IRANCELL),
        )
        assertEquals(
            MasqueOperator.MCI,
            MasqueOverrides.resolveOperator(MasqueOverrides.OPERATOR_AUTO, PowCoreConfig.FIREWALL_MCI, MasqueOperator.IRANCELL),
        )
        assertEquals(
            MasqueOperator.IRANCELL,
            MasqueOverrides.resolveOperator(MasqueOverrides.OPERATOR_AUTO, PowCoreConfig.FIREWALL_IRANCELL, MasqueOperator.MCI),
        )
        assertEquals(
            MasqueOperator.RIGHTEL,
            MasqueOverrides.resolveOperator(MasqueOverrides.OPERATOR_AUTO, PowCoreConfig.FIREWALL_AUTO, MasqueOperator.RIGHTEL),
        )
    }

    // ---- validation ----

    @Test
    fun sniValidation() {
        assertEquals("", MasqueInputs.normalizeSni(""))
        assertEquals("", MasqueInputs.normalizeSni("   "))
        assertEquals("chatgpt.com", MasqueInputs.normalizeSni(" ChatGPT.com "))
        assertEquals("grok.com", MasqueInputs.normalizeSni("https://grok.com/"))
        assertNull(MasqueInputs.normalizeSni("grok"))
        assertNull(MasqueInputs.normalizeSni("1.2.3.4"))
        assertNull(MasqueInputs.normalizeSni("bad host.com"))
        assertNull(MasqueInputs.normalizeSni("grok.com/path"))
        assertNull(MasqueInputs.normalizeSni("grok.com:443"))
        assertEquals(MasqueInputError.SNI_INVALID, MasqueInputs.sniError("not a domain"))
        assertNull(MasqueInputs.sniError("chatgpt.com"))
        assertNull(MasqueInputs.sniError(""))
    }

    @Test
    fun hostValidationAcceptsIpv4Ipv6AndDomains() {
        assertEquals("", MasqueInputs.normalizeHost(""))
        assertEquals("1.2.3.4", MasqueInputs.normalizeHost(" 1.2.3.4 "))
        assertEquals("2001:db8::1", MasqueInputs.normalizeHost("2001:DB8::1"))
        assertEquals("2001:db8::1", MasqueInputs.normalizeHost("[2001:db8::1]"))
        assertEquals("::ffff:1.2.3.4", MasqueInputs.normalizeHost("::ffff:1.2.3.4"))
        assertEquals("gw.example.com", MasqueInputs.normalizeHost("gw.example.com"))
        assertNull(MasqueInputs.normalizeHost("256.1.1.1"))
        assertNull(MasqueInputs.normalizeHost("1.2.3"))
        assertNull(MasqueInputs.normalizeHost("01.2.3.4"))
        assertNull(MasqueInputs.normalizeHost("1:2:3:4:5:6:7:8:9"))
        assertNull(MasqueInputs.normalizeHost("1::2::3"))
        assertNull(MasqueInputs.normalizeHost("gw example.com"))
    }

    @Test
    fun portValidation() {
        assertEquals(0, MasqueInputs.parsePort(""))
        assertEquals(443, MasqueInputs.parsePort("443"))
        assertEquals(1, MasqueInputs.parsePort("1"))
        assertEquals(65535, MasqueInputs.parsePort("65535"))
        assertNull(MasqueInputs.parsePort("0"))
        assertNull(MasqueInputs.parsePort("65536"))
        assertNull(MasqueInputs.parsePort("-1"))
        assertNull(MasqueInputs.parsePort("44a"))
        assertNull(MasqueInputs.parsePort("1000000"))
    }

    @Test
    fun endpointPairValidation() {
        assertNull(MasqueInputs.endpointError("", ""))
        assertNull(MasqueInputs.endpointError("1.2.3.4", ""))
        assertNull(MasqueInputs.endpointError("1.2.3.4", "8443"))
        assertEquals(MasqueInputError.HOST_INVALID, MasqueInputs.endpointError("1.2.3", "443"))
        assertEquals(MasqueInputError.HOST_HAS_PORT, MasqueInputs.endpointError("1.2.3.4:443", ""))
        assertEquals(MasqueInputError.HOST_HAS_PORT, MasqueInputs.endpointError("[2001:db8::1]:443", ""))
        assertEquals(MasqueInputError.PORT_INVALID, MasqueInputs.endpointError("1.2.3.4", "70000"))
        assertEquals(MasqueInputError.PORT_WITHOUT_HOST, MasqueInputs.endpointError("", "443"))
    }

    // ---- persistence ----

    @Test
    fun encodeDecodeRoundTripAndEmptyIsDefault() {
        val value = MasqueOverrides(
            operator = "mci",
            sniIrancell = "chatgpt.com",
            sniMci = "grok.com",
            sniRightel = "",
            sniOther = "example.org",
            endpointHost = "2001:db8::1",
            endpointPort = 8443,
        )
        assertEquals(value, MasqueOverrides.decode(value.encode()))
        assertEquals(MasqueOverrides.DEFAULT, MasqueOverrides.decode(null))
        assertEquals(MasqueOverrides.DEFAULT, MasqueOverrides.decode(""))
        assertEquals(MasqueOverrides.DEFAULT, MasqueOverrides.decode(MasqueOverrides.DEFAULT.encode()))
    }

    @Test
    fun invalidStoredValuesFallBackToDefaults() {
        val decoded = MasqueOverrides.decode("operator=zzz\nsni_mci=not a domain\nhost=999.1.1.1\nport=99999")
        assertEquals(MasqueOverrides.DEFAULT, decoded)
        val portWithoutHost = MasqueOverrides(endpointPort = 443).validated()
        assertEquals(0, portWithoutHost.endpointPort)
    }

    @Test
    fun settingsValidationKeepsValidOverrides() {
        val settings = PowEngineSettings(
            masqueOverrides = MasqueOverrides(sniIrancell = " ChatGPT.com ", endpointHost = "1.2.3.4", endpointPort = 0),
        ).validated()
        assertEquals("chatgpt.com", settings.masqueOverrides.sniIrancell)
        assertEquals(443, settings.masqueOverrides.effectivePort)
    }

    // ---- config resolution ----

    @Test
    fun firewallSniPicksOperatorThenDefaultEntryThenBuiltIn() {
        val o = MasqueOverrides(sniIrancell = "chatgpt.com", sniMci = "grok.com", sniOther = "")
        assertEquals("chatgpt.com", o.firewallSniFor(MasqueOperator.IRANCELL))
        assertEquals("grok.com", o.firewallSniFor(MasqueOperator.MCI))
        assertNull(o.firewallSniFor(MasqueOperator.RIGHTEL))
        assertNull(o.firewallSniFor(MasqueOperator.OTHER))
        val withDefault = o.copy(sniOther = "example.org")
        assertEquals("example.org", withDefault.firewallSniFor(MasqueOperator.RIGHTEL))
        assertEquals("grok.com", withDefault.firewallSniFor(MasqueOperator.MCI))
        assertNull(MasqueOverrides.DEFAULT.firewallSniFor(MasqueOperator.IRANCELL))
    }

    @Test
    fun customFirewallSniOverridesLearnedAndManualSni() {
        val settings = PowEngineSettings(smartSni = true, linkRecipe = PowCoreConfig.RECIPE_MASQUE_H2)
        val json = PowCoreConfig.attachConnectSni(
            json = baseJson,
            protocol = "masque",
            settings = settings,
            plan = h2Plan,
            capabilitySupported = true,
            learnedSni = "discord.com",
            firewallSni = "grok.com",
        )
        assertTrue(json.contains("\"connect_sni\":\"grok.com\""))
        assertFalse(json.contains("discord.com"))

        val manual = PowEngineSettings(smartSni = false, customSnis = "medium.com", linkRecipe = PowCoreConfig.RECIPE_MASQUE_H2)
        assertEquals(
            "chatgpt.com",
            PowCoreConfig.resolveConnectSni("masque", manual, h2Plan, true, learnedSni = null, firewallSni = "chatgpt.com"),
        )
    }

    @Test
    fun emptyFirewallSniKeepsTheBuiltInBehaviour() {
        val settings = PowEngineSettings(smartSni = true, linkRecipe = PowCoreConfig.RECIPE_MASQUE_H2)
        assertEquals(
            "discord.com",
            PowCoreConfig.resolveConnectSni("masque", settings, h2Plan, true, learnedSni = "discord.com", firewallSni = null),
        )
        assertEquals(
            "discord.com",
            PowCoreConfig.resolveConnectSni("masque", settings, h2Plan, true, learnedSni = "discord.com", firewallSni = ""),
        )
        assertEquals(baseJson, PowCoreConfig.attachConnectSni(baseJson, "masque", settings, h2Plan, true, null, null))
    }

    @Test
    fun firewallSniAppliesToEveryMasqueTransportButNotOthers() {
        val h3 = PowEngineSettings(linkRecipe = PowCoreConfig.RECIPE_MASQUE_H3)
        assertEquals("grok.com", PowCoreConfig.resolveConnectSni("masque", h3, h3Plan, true, null, "grok.com"))
        assertNull(PowCoreConfig.resolveConnectSni("wireguard", h3, h3Plan, true, null, "grok.com"))
        assertNull(PowCoreConfig.resolveConnectSni("gool", h3, h3Plan, true, null, "grok.com"))
    }

    @Test
    fun firewallSniNeedsTheCoreCapabilityAndSkipsTheBuiltInName() {
        val settings = PowEngineSettings(linkRecipe = PowCoreConfig.RECIPE_MASQUE_H2)
        assertNull(PowCoreConfig.resolveConnectSni("masque", settings, h2Plan, false, null, "grok.com"))
        assertNull(PowCoreConfig.resolveConnectSni("masque", settings, h2Plan, true, null, "www.cloudflare.com"))
        assertNull(PowCoreConfig.resolveConnectSni("masque", settings, h2Plan, true, null, "not a domain"))
    }

    @Test
    fun forcedPeerUsesIpLiteralsDirectlyWithDefaultPort() {
        val noLookup: (String) -> List<String> = { error("should not resolve an IP literal") }
        assertNull(MasqueOverrides.forcedPeerFor(MasqueOverrides.DEFAULT, resolve = noLookup))
        assertEquals("1.2.3.4:443", MasqueOverrides.forcedPeerFor(MasqueOverrides(endpointHost = "1.2.3.4"), resolve = noLookup))
        assertEquals(
            "1.2.3.4:8443",
            MasqueOverrides.forcedPeerFor(MasqueOverrides(endpointHost = "1.2.3.4", endpointPort = 8443), resolve = noLookup),
        )
        assertEquals(
            "[2001:db8::1]:500",
            MasqueOverrides.forcedPeerFor(MasqueOverrides(endpointHost = "2001:db8::1", endpointPort = 500), resolve = noLookup),
        )
    }

    @Test
    fun forcedPeerResolvesDomainsAndFallsBackWhenTheyFail() {
        val o = MasqueOverrides(endpointHost = "gw.example.com", endpointPort = 4443)
        val both: (String) -> List<String> = { listOf("2001:db8::2", "5.6.7.8") }
        assertEquals("5.6.7.8:4443", MasqueOverrides.forcedPeerFor(o, preferV6 = false, resolve = both))
        assertEquals("[2001:db8::2]:4443", MasqueOverrides.forcedPeerFor(o, preferV6 = true, resolve = both))
        assertNull(MasqueOverrides.forcedPeerFor(o, resolve = { emptyList() }))
        assertNull(MasqueOverrides.forcedPeerFor(o, resolve = { throw java.net.UnknownHostException(it) }))
    }

    @Test
    fun resetHelpersClearOnlyTheirSection() {
        val o = MasqueOverrides(operator = "mci", sniMci = "grok.com", endpointHost = "1.2.3.4", endpointPort = 8443)
        val noSni = o.withoutSnis()
        assertEquals(MasqueOverrides.OPERATOR_AUTO, noSni.operator)
        assertEquals("", noSni.sniMci)
        assertEquals("1.2.3.4", noSni.endpointHost)
        val noEndpoint = o.withoutEndpoint()
        assertEquals("grok.com", noEndpoint.sniMci)
        assertFalse(noEndpoint.hasEndpoint)
        assertEquals(MasqueOverrides.DEFAULT, o.withoutSnis().withoutEndpoint())
    }
}
