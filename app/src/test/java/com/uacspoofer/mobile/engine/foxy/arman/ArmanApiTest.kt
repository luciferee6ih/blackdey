package com.uacspoofer.mobile.engine.foxy.arman

import java.net.InetAddress
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ArmanApiTest {

    @Test
    fun parseStatus_runningWithWarpAndExitMismatch() {
        val raw = """
            {
              "version": "1.2.3",
              "can_exit": true,
              "connect_pending": false,
              "connect_failure": "",
              "auto_connecting": false,
              "upstream_proxy": "127.0.0.1:1080",
              "state": {
                "phase": "running",
                "message": "Connected",
                "since": "2026-01-01T00:00:00Z"
              },
              "proxy": {
                "upstream": "nl-ams-wg-001.fastly-masque.net",
                "selection_source": "server_failover",
                "wake_error": "",
                "wake_error_code": ""
              },
              "exit_mismatch": {
                "chosen_country_code": "DE",
                "chosen_country_name": "Germany",
                "exit_country_code": "NL",
                "exit_country_name": "Netherlands"
              },
              "warp": {
                "available": true,
                "on": true,
                "only": false,
                "chosen": false,
                "active": true,
                "ready": true,
                "starting": false,
                "ways": ["sni", "fragment", "fragment-fine"],
                "sni_names": ["example.com"],
                "sni": "example.com"
              }
            }
        """.trimIndent()

        val status = ArmanApi.parseStatus(JSONObject(raw))
        assertEquals("1.2.3", status.version)
        assertTrue(status.canExit)
        assertEquals("127.0.0.1:1080", status.upstreamProxy)
        assertEquals("running", status.state.phase)
        assertEquals("Connected", status.state.message)
        assertEquals("nl-ams-wg-001.fastly-masque.net", status.proxy?.upstream)
        assertEquals("server_failover", status.proxy?.selectionSource)
        assertEquals("DE", status.exitMismatch?.chosenCountryCode)
        assertEquals("NL", status.exitMismatch?.exitCountryCode)
        assertTrue(status.warp?.available == true)
        assertTrue(status.warp?.active == true)
        assertEquals(listOf("sni", "fragment", "fragment-fine"), status.warp?.ways)
        assertEquals("example.com", status.warp?.sni)
    }

    @Test
    fun parseStatus_waitingAndPortInUseError() {
        val waiting = ArmanApi.parseStatus(
            JSONObject("""{"state":{"phase":"waiting","code":"no_usable_account","message":"No usable account: 1 reserved","retry_at":"2026-01-01T00:15:00Z"}}"""),
        )
        assertEquals("waiting", waiting.state.phase)
        assertEquals("no_usable_account", waiting.state.code)
        assertEquals("2026-01-01T00:15:00Z", waiting.state.retryAt)

        val err = ArmanApi.parseStatus(
            JSONObject("""{"state":{"phase":"error","code":"proxy_port_in_use","address":"127.0.0.1:10810","message":"in use"}}"""),
        )
        assertEquals("error", err.state.phase)
        assertEquals("proxy_port_in_use", err.state.code)
        assertEquals("127.0.0.1:10810", err.state.address)
    }

    @Test
    fun parseLocations_handlesObjectWrapperAndNullPing() {
        val raw = """
            {
              "pinged_at": "2026-01-01T00:05:00Z",
              "pinged_through_warp": true,
              "locations": [
                {
                  "code": "nl",
                  "name": "Netherlands",
                  "city": "Amsterdam",
                  "server": "nl.fastly-masque.net",
                  "recommended": true,
                  "ping_ms": 142
                },
                {
                  "code": "de",
                  "name": "Germany",
                  "city": "Frankfurt",
                  "server": "de.fastly-masque.net",
                  "recommended": false,
                  "ping_ms": null,
                  "ping_error": "timed out"
                }
              ]
            }
        """.trimIndent()

        val resp = ArmanApi.parseLocations(raw)
        assertEquals("2026-01-01T00:05:00Z", resp.pingedAt)
        assertTrue(resp.pingedThroughWarp)
        assertEquals(2, resp.locations.size)
        assertEquals("nl", resp.locations[0].code)
        assertTrue(resp.locations[0].recommended)
        assertEquals(142, resp.locations[0].pingMs)
        assertEquals("de", resp.locations[1].code)
        assertNull(resp.locations[1].pingMs)
        assertEquals("timed out", resp.locations[1].pingError)
    }

    @Test
    fun parseSignIn_extractsAllDocumentedFields() {
        val raw = """
            {
              "id": "signin-42",
              "step": "need_captcha",
              "message": "Solve the CAPTCHA",
              "error": "Wrong code",
              "error_code": "wrong_code",
              "password_accepted": true,
              "captcha": "data:image/png;base64,AAAA",
              "account_id": "acc-1"
            }
        """.trimIndent()

        val parsed = ArmanApi.parseSignIn(JSONObject(raw))
        assertEquals("signin-42", parsed.id)
        assertEquals("need_captcha", parsed.step)
        assertEquals("Solve the CAPTCHA", parsed.message)
        assertEquals("Wrong code", parsed.error)
        assertEquals("wrong_code", parsed.errorCode)
        assertTrue(parsed.passwordAccepted)
        assertEquals("data:image/png;base64,AAAA", parsed.captcha)
        assertEquals("acc-1", parsed.accountId)
    }

    @Test
    fun constructor_rejectsNonLoopbackBaseUrl() {
        try {
            ArmanApi("http://0.0.0.0:10820", { "tok" })
            fail("Expected IllegalArgumentException for 0.0.0.0")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            ArmanApi("http://192.168.1.5:10820", { "tok" })
            fail("Expected IllegalArgumentException for non-loopback IP")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun httpRoundTrip_sendsLocalTokenAndParsesError() {
        var capturedToken: String? = null
        var capturedBody: String? = null
        val server = MiniHttp { path, headers, body ->
            when (path) {
                "/api/status" -> {
                    capturedToken = headers["x-local-token"]
                    200 to """{"version":"1.0.0","state":{"phase":"off","message":"Off"}}"""
                }
                "/api/power" -> {
                    capturedBody = body
                    409 to """{"error":"no usable account"}"""
                }
                else -> 404 to "{}"
            }
        }
        try {
            val api = ArmanApi("http://127.0.0.1:${server.port}", { "secret-tok" })
            val st = api.status()
            assertEquals("secret-tok", capturedToken)
            assertEquals("off", st.state.phase)
            assertFalse(st.connectPending)

            try {
                api.setPower(on = true)
                fail("Expected ArmanApiException")
            } catch (e: ArmanApiException) {
                assertEquals(409, e.httpStatus)
                assertTrue(e.message.contains("no usable account"))
                assertEquals("""{"on":true}""", capturedBody)
            }
        } finally {
            server.close()
        }
    }
}


/** Minimal loopback HTTP/1.1 server for tests (com.sun.net.httpserver is not on the Android test classpath). */
private class MiniHttp(
    private val handler: (path: String, headers: Map<String, String>, body: String) -> Pair<Int, String>,
) : AutoCloseable {
    private val socket = java.net.ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort
    private val thread = Thread {
        while (!socket.isClosed) {
            val c = runCatching { socket.accept() }.getOrNull() ?: break
            c.use { conn ->
                val input = java.io.BufferedInputStream(conn.getInputStream())
                fun line(): String {
                    val sb = StringBuilder()
                    while (true) {
                        val b = input.read()
                        if (b < 0 || b == '\n'.code) break
                        if (b != '\r'.code) sb.append(b.toChar())
                    }
                    return sb.toString()
                }
                val path = line().split(" ").getOrNull(1)?.substringBefore('?') ?: "/"
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val h = line()
                    if (h.isEmpty()) break
                    val i = h.indexOf(':')
                    if (i > 0) headers[h.substring(0, i).trim().lowercase()] = h.substring(i + 1).trim()
                }
                val len = headers["content-length"]?.toIntOrNull() ?: 0
                val buf = ByteArray(len)
                var read = 0
                while (read < len) { val n = input.read(buf, read, len - read); if (n < 0) break; read += n }
                val (code, resp) = handler(path, headers, String(buf, 0, read))
                val bytes = resp.toByteArray()
                val out = conn.getOutputStream()
                out.write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(bytes)
                out.flush()
            }
        }
    }.apply { isDaemon = true; start() }

    override fun close() { socket.close() }
}
