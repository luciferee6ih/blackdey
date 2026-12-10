package com.uacspoofer.mobile.engine.cloudflare

import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class CfWarpRegistration(
    val account: CfWarpAccount,
    val endpoints: List<String>,
)

/**
 * Registers a free Cloudflare WARP WireGuard account directly from the device.
 * Pure Kotlin X25519 (RFC 7748) key generation; never logs private keys.
 */
internal object CfWarpRegistrar {
    private const val REG_ENDPOINT = "https://api.cloudflareclient.com/v0a4005/reg"
    private const val TIMEOUT_MS = 25_000

    suspend fun register(proxy: Proxy = Proxy.NO_PROXY): CfWarpRegistration = withContext(Dispatchers.IO) {
        val (privB64, pubB64) = generateX25519KeyPair()
        val payload = JSONObject()
            .put("install_id", "")
            .put("fcm_token", "")
            .put("tos", Instant.now().toString())
            .put("type", "Android")
            .put("model", "PC")
            .put("locale", "en_US")
            .put("warp_enabled", true)
            .put("key", pubB64)
            .toString()

        val conn = (URL(REG_ENDPOINT).openConnection(proxy) as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            setRequestProperty("User-Agent", "insomnia/13.0.2")
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code != 200) error("ثبت‌نام WARP ناموفق بود (HTTP $code)")
            parseRegistrationResponse(body, privB64)
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseRegistrationResponse(body: String, privateKeyB64: String): CfWarpRegistration {
        val root = JSONObject(body)
        val cfg = root.getJSONObject("config")
        val iface = cfg.getJSONObject("interface")
        val peer = cfg.getJSONArray("peers").getJSONObject(0)
        val ipv6 = iface.getJSONObject("addresses").getString("v6").trim()
        val peerPub = peer.getString("public_key").trim()
        val reserved = reservedFromClientId(cfg.optString("client_id"))
        val endpoints = offeredEndpoints(peer.optJSONObject("endpoint"))
        return CfWarpRegistration(
            account = CfWarpAccount(
                privateKey = privateKeyB64,
                publicKey = peerPub,
                ipv6 = if (ipv6.contains('/')) ipv6 else "$ipv6/128",
                reserved = reserved,
            ),
            endpoints = endpoints.ifEmpty { CfEngineSettings.DEFAULT_WARP_ENDPOINTS },
        )
    }

    internal fun reservedFromClientId(clientId: String): List<Int> = runCatching {
        val bytes = Base64.getDecoder().decode(clientId.trim())
        if (bytes.size == 3) bytes.map { it.toInt() and 0xFF } else listOf(0, 0, 0)
    }.getOrDefault(listOf(0, 0, 0))

    internal fun offeredEndpoints(endpoint: JSONObject?): List<String> {
        if (endpoint == null) return emptyList()
        val portsArr = endpoint.optJSONArray("ports")
        val ports = if (portsArr != null && portsArr.length() > 0) {
            (0 until portsArr.length()).mapNotNull { portsArr.optInt(it, -1).takeIf { p -> p in 1..65535 } }
        } else {
            listOf(2408)
        }
        fun stripPort(raw: String): String? {
            val s = raw.trim()
            if (s.isEmpty()) return null
            val idx = s.lastIndexOf(':')
            return if (idx > 0) s.substring(0, idx) else s
        }
        val ips = listOfNotNull(
            stripPort(endpoint.optString("v4")),
            stripPort(endpoint.optString("v6")),
        )
        return buildList {
            for (ip in ips) {
                for (p in ports) add("$ip:$p")
            }
        }
    }

    // ---- RFC 7748 X25519 key pair ----
    private val P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val A24 = BigInteger.valueOf(121665)

    internal fun generateX25519KeyPair(random: SecureRandom = SecureRandom()): Pair<String, String> {
        val priv = ByteArray(32).also { random.nextBytes(it) }
        clamp(priv)
        val base = ByteArray(32).also { it[0] = 9 }
        val pub = x25519(priv, base)
        return Base64.getEncoder().encodeToString(priv) to Base64.getEncoder().encodeToString(pub)
    }

    private fun clamp(k: ByteArray) {
        k[0] = (k[0].toInt() and 248).toByte()
        k[31] = (k[31].toInt() and 127).toByte()
        k[31] = (k[31].toInt() or 64).toByte()
    }

    private fun x25519(scalar: ByteArray, uBytes: ByteArray): ByteArray {
        val k = scalar.copyOf().also(::clamp)
        val u = uBytes.copyOf().also { it[31] = (it[31].toInt() and 127).toByte() }
        val kn = decodeLE(k)
        val x1 = decodeLE(u).mod(P)

        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = x1
        var z3 = BigInteger.ONE
        var swap = 0
        for (t in 254 downTo 0) {
            val kt = if (kn.testBit(t)) 1 else 0
            swap = swap xor kt
            if (swap == 1) {
                val tx = x2; x2 = x3; x3 = tx
                val tz = z2; z2 = z3; z3 = tz
            }
            swap = kt
            val a = x2.add(z2).mod(P)
            val aa = a.multiply(a).mod(P)
            val b = x2.subtract(z2).mod(P)
            val bb = b.multiply(b).mod(P)
            val e = aa.subtract(bb).mod(P)
            val c = x3.add(z3).mod(P)
            val d = x3.subtract(z3).mod(P)
            val da = d.multiply(a).mod(P)
            val cb = c.multiply(b).mod(P)
            x3 = da.add(cb).mod(P).let { it.multiply(it).mod(P) }
            z3 = da.subtract(cb).mod(P).let { x1.multiply(it.multiply(it).mod(P)).mod(P) }
            x2 = aa.multiply(bb).mod(P)
            z2 = e.multiply(aa.add(A24.multiply(e)).mod(P)).mod(P)
        }
        if (swap == 1) {
            val tx = x2; x2 = x3; x3 = tx
            val tz = z2; z2 = z3; z3 = tz
        }
        val res = x2.multiply(z2.modPow(P.subtract(BigInteger.TWO), P)).mod(P)
        return encodeLE(res)
    }

    private fun decodeLE(b: ByteArray): BigInteger {
        val be = ByteArray(b.size + 1)
        for (i in b.indices) be[b.size - i] = b[i]
        return BigInteger(be)
    }

    private fun encodeLE(n: BigInteger): ByteArray {
        val out = ByteArray(32)
        var v = n
        val mask = BigInteger.valueOf(0xFF)
        for (i in 0 until 32) {
            out[i] = v.and(mask).toByte()
            v = v.shiftRight(8)
        }
        return out
    }
}

