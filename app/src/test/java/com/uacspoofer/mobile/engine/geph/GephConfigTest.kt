package com.uacspoofer.mobile.engine.geph

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class GephConfigTest {

    private fun run(
        cred: GephCredential? = GephCredential.Secret("123456789012345678901234"),
        exit: GephExitChoice = GephExitChoice.AUTO,
        dryRun: Boolean = false,
        socks: String? = "127.0.0.1:20850",
        allowDirect: Boolean = true,
    ) = GephRun(
        credential = cred, exit = exit, dryRun = dryRun,
        controlSocket = "/data/geph/ctl.sock", cacheFile = "/data/geph/cache/db-x",
        socks5 = socks, allowDirect = allowDirect,
    )

    /** geph5-client's Config is deny_unknown_fields: exactly these keys, nothing else. */
    @Test fun writesExactlyTheUpstreamKeys() {
        val cfg = GephConfig.build(run())
        assertEquals(GephConfig.KEYS.toSet(), cfg.keys().asSequence().toSet())
    }

    @Test fun secretCredentialAndSocksOnly() {
        val cfg = GephConfig.build(run())
        assertEquals("123456789012345678901234", cfg.getJSONObject("credentials").getString("secret"))
        assertEquals("127.0.0.1:20850", cfg.getString("socks5_listen"))
        assertTrue(cfg.isNull("http_proxy_listen"))
        assertTrue(cfg.isNull("pac_listen"))
        // Never an unauthenticated TCP control port.
        assertTrue(cfg.isNull("control_listen"))
        assertEquals("/data/geph/ctl.sock", cfg.getString("control_listen_unix"))
        assertFalse(cfg.getBoolean("dry_run"))
        assertTrue(cfg.getBoolean("allow_direct"))
        assertTrue(cfg.isNull("task_limit"))
        assertFalse(cfg.getBoolean("passthrough_china"))
    }

    @Test fun legacyCredentialShape() {
        val cfg = GephConfig.build(run(cred = GephCredential.Legacy("ali", "pw")))
        val legacy = cfg.getJSONObject("credentials").getJSONObject("legacy_username_password")
        assertEquals("ali", legacy.getString("username"))
        assertEquals("pw", legacy.getString("password"))
    }

    @Test fun queryEngineHasDummyCredentialNoPortsNoDirect() {
        val cfg = GephConfig.build(run(cred = null, dryRun = true, socks = null))
        assertEquals("", cfg.getJSONObject("credentials").getString("secret"))
        assertTrue(cfg.getBoolean("dry_run"))
        assertTrue(cfg.isNull("socks5_listen"))
        assertFalse(cfg.getBoolean("allow_direct"))
    }

    @Test fun exitConstraintShapes() {
        assertEquals("auto", GephConfig.exitConstraint(GephExitChoice.AUTO))
        val country = GephConfig.exitConstraint(GephExitChoice("de")) as JSONObject
        assertEquals("DE", country.getString("country"))
        val city = GephConfig.exitConstraint(GephExitChoice("ca", "Toronto")) as JSONObject
        val pair = city.getJSONArray("country_city")
        assertEquals("CA", pair.getString(0))
        assertEquals("Toronto", pair.getString(1))
    }

    @Test fun brokerIsUpstreamRaceWithFourRoutes() {
        val race = GephConfig.broker().getJSONObject("priority_race")
        assertEquals(setOf("0", "500", "1000", "1500"), race.keys().asSequence().toSet())
        assertTrue(race.getJSONObject("1500").has("aws_lambda"))
        assertEquals("broker-gcore.geph.io", race.getJSONObject("1000").getJSONObject("fronted").getString("host"))
        val keys = GephConfig.brokerKeys()
        assertEquals(setOf("master", "mizaru_free", "mizaru_plus", "mizaru_bw"), keys.keys().asSequence().toSet())
    }

    @Test fun forwardsAreWritten() {
        val cfg = GephConfig.build(run().copy(forwards = listOf(GephForward("127.0.0.1:1", "www.gstatic.com:443"))))
        val fw = cfg.getJSONArray("port_forward").getJSONObject(0)
        assertEquals("www.gstatic.com:443", fw.getString("connect"))
    }

    @Test fun cacheTagDiffersPerAccount() {
        val a = GephCredential.Secret("111111111111111111111111").tag()
        val b = GephCredential.Secret("222222222222222222222222").tag()
        assertEquals(32, a.length)
        assertTrue(a != b)
    }

    @Test fun connInfoParsesTaggedStates() {
        assertFalse(GephConnInfo.parse(JSONObject().put("state", "Connecting")).connected)
        val connected = JSONObject().put("state", "Connected").put(
            "sessions",
            JSONArray().put(
                JSONObject().put("protocol", "sosistab3").put("bridge", JSONObject.NULL)
                    .put("exit", JSONObject().put("country", "nl").put("city", "Amsterdam").put("b2e_listen", "1.2.3.4:28080").put("load", 0.3)),
            ),
        )
        val info = GephConnInfo.parse(connected)
        assertTrue(info.connected)
        assertEquals("NL", info.sessions.single().country)
        assertNull(info.sessions.single().bridge)
        assertFalse(GephConnInfo.parse(null).connected)
    }

    @Test fun registrationPollAndOkWrapping() {
        assertEquals(0.5 to null, GephControl.parseRegistration(JSONObject().put("progress", 0.5).put("secret", JSONObject.NULL)))
        val done = GephControl.parseRegistration(GephControl.unwrapOk(JSONObject().put("Ok", JSONObject().put("progress", 1.0).put("secret", "123"))))
        assertEquals("123", done.second)
    }
}
