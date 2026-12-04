package com.uacspoofer.mobile.engine.amnezia

import com.uacspoofer.mobile.engine.wireguard.AmneziaImport
import com.uacspoofer.mobile.engine.wireguard.WgParseException
import com.uacspoofer.mobile.simorgh.flux.CountryHint
import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.util.UUID
import java.util.zip.ZipInputStream

class AmneziaParseException(message: String) : IllegalArgumentException(message)

/**
 * Reads the user's own AmneziaWG (or plain WireGuard) configs from whatever they hand over:
 *  - one or more `.conf` texts (`[Interface]` / `[Peer]`), with Jc/Jmin/Jmax, S1..S4, H1..H4, I1..I5;
 *  - `wireguard://` / `wg://` links, including the AmneziaWG keys as query parameters and the
 *    `wnoise*` junk settings some clients write (mapped to Jc/Jmin/Jmax of the same size);
 *  - Amnezia `vpn://` share keys (their WireGuard / AWG containers);
 *  - a zip of `.conf` files.
 *
 * The output is a canonical config holding only the keys the AmneziaWG core knows: keys it would
 * refuse (`Table`, `SaveConfig`, `PostUp`, client-specific extras) are dropped, so a config copied
 * from another client does not fail for a reason the user never sees.
 */
object AmneziaConfigParser {

    /** True when [text] looks like something this parser can read. */
    fun looksLikeConfig(text: String): Boolean {
        val t = text.trim()
        return t.contains("[Interface]", ignoreCase = true) || LINK.containsMatchIn(t) || VPN_KEY.containsMatchIn(t)
    }

    /** Every config in [text]. Throws [AmneziaParseException] with a reason when there is none. */
    fun parseAll(text: String, nameHint: String? = null, now: Long = System.currentTimeMillis()): List<AmneziaConfig> {
        val clean = text.trim().trim('\uFEFF')
        val out = ArrayList<AmneziaConfig>()
        var firstError: String? = null

        VPN_KEY.findAll(clean).forEach { m ->
            runCatching { AmneziaImport.expand(m.value) }
                .onSuccess { ex ->
                    ex?.wireGuardConfigs?.forEachIndexed { n, conf ->
                        val name = if (ex.wireGuardConfigs.size > 1) "${ex.name} ${n + 1}" else ex.name
                        runCatching { parseIni(conf, name, now) }
                            .onSuccess { out += it }
                            .onFailure { firstError = firstError ?: it.message }
                    }
                    if (ex != null && ex.wireGuardConfigs.isEmpty()) {
                        firstError = firstError ?: "این کلید vpn:// کانفیگ AmneziaWG یا WireGuard ندارد"
                    }
                }
                .onFailure { e -> firstError = firstError ?: ((e as? WgParseException)?.message ?: "کلید vpn:// خوانده نشد") }
        }
        LINK.findAll(clean).forEach { m ->
            runCatching { parseLink(m.value, now) }
                .onSuccess { out += it }
                .onFailure { firstError = firstError ?: it.message }
        }
        if (clean.contains("[Interface]", ignoreCase = true)) {
            val blocks = clean.split(Regex("(?im)^(?=\\s*\\[Interface\\])")).filter { it.contains("[Interface]", true) }
            blocks.forEachIndexed { n, b ->
                val name = nameHint?.let { if (blocks.size > 1) "$it ${n + 1}" else it }
                runCatching { parseIni(b, name, now) }
                    .onSuccess { out += it }
                    .onFailure { firstError = firstError ?: it.message }
            }
        }
        if (out.isEmpty()) throw AmneziaParseException(firstError ?: "هیچ کانفیگ AmneziaWG یا WireGuard پیدا نشد")
        return out
    }

    /** Every `.conf` (or link list) inside a zip the user picked. */
    fun parseZip(bytes: ByteArray, now: Long = System.currentTimeMillis()): List<AmneziaConfig> {
        val out = ArrayList<AmneziaConfig>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val name = e.name.substringAfterLast('/')
                if (!name.endsWith(".conf", true) && !name.endsWith(".txt", true)) continue
                val data = zip.readBytes()
                total += data.size
                // A zip bomb is not a config list.
                if (data.size > MAX_FILE_BYTES || total > MAX_ZIP_BYTES || out.size >= MAX_CONFIGS) break
                runCatching { parseAll(data.toString(Charsets.UTF_8), name.substringBeforeLast('.'), now) }
                    .onSuccess { out += it }
            }
        }
        if (out.isEmpty()) throw AmneziaParseException("در فایل zip هیچ کانفیگ .conf قابل استفاده‌ای نبود")
        return out
    }

    fun parseIni(text: String, name: String? = null, now: Long = System.currentTimeMillis()): AmneziaConfig {
        var section = ""
        val iface = HashMap<String, String>()
        val addresses = ArrayList<String>()
        val dns = ArrayList<String>()
        val peer = HashMap<String, String>()
        var peers = 0
        var comment: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim().trim('\uFEFF')
            if (line.startsWith("#")) {
                val c = line.removePrefix("#").trim()
                if (comment == null && c.isNotBlank()) comment = c.substringAfter("=", c).trim().take(60)
                continue
            }
            if (line.isEmpty() || line.startsWith(";")) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length - 1).trim().lowercase()
                if (section == "peer") peers++
                continue
            }
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim().lowercase()
            // I-packets hold '<' and '>' but never " #"; a trailing comment is cut.
            val value = line.substring(eq + 1).substringBefore(" #").trim()
            when (section) {
                "interface" -> when (key) {
                    "address" -> addresses += split(value)
                    "dns" -> dns += split(value)
                    else -> iface[key] = value
                }
                // Only the first peer: a config with several is a mesh, not a VPN server.
                "peer" -> if (peers == 1) peer[key] = value
            }
        }
        if (peers == 0) throw AmneziaParseException("بخش [Peer] در کانفیگ نیست")
        val endpoint = peer["endpoint"] ?: throw AmneziaParseException("Endpoint برای Peer نیست")
        val (host, port) = splitEndpoint(endpoint)
        val priv = iface["privatekey"]?.trim()
        val pub = peer["publickey"]?.trim()
        if (!AmneziaConfig.validKey(priv)) throw AmneziaParseException("PrivateKey در بخش [Interface] نیست یا خراب است")
        if (!AmneziaConfig.validKey(pub)) throw AmneziaParseException("PublicKey برای Peer نیست یا خراب است")
        if (addresses.isEmpty()) throw AmneziaParseException("Address در بخش [Interface] نیست")
        val title = (name ?: comment ?: host).take(60)
        return AmneziaConfig(
            id = newId(),
            name = title,
            privateKey = priv!!,
            addresses = addresses.map(::withPrefix),
            dns = dns.filter(::isIpLiteral),
            mtu = iface["mtu"]?.toIntOrNull()?.takeIf { it in 576..1500 },
            jc = iface["jc"]?.toIntOrNull(),
            jmin = iface["jmin"]?.toIntOrNull(),
            jmax = iface["jmax"]?.toIntOrNull(),
            s = (1..4).map { iface["s$it"]?.toIntOrNull() },
            h = (1..4).map { iface["h$it"]?.takeIf { v -> v.isNotBlank() } },
            i = (1..5).map { iface["i$it"]?.takeIf { v -> v.isNotBlank() } },
            publicKey = pub!!,
            presharedKey = peer["presharedkey"]?.trim()?.takeIf { AmneziaConfig.validKey(it) },
            endpointHost = host,
            endpointPort = port,
            keepalive = peer["persistentkeepalive"]?.toIntOrNull(),
            countryCode = CountryHint.of(title),
            addedAt = now,
        ).sane()
    }

    /**
     * `wireguard://privatekey@host:port?publickey=…&address=…&jc=…&h1=…#name`. The `wnoise*`
     * settings some clients write become AmneziaWG junk of the same count and size.
     */
    fun parseLink(link: String, now: Long = System.currentTimeMillis()): AmneziaConfig {
        val raw = link.trim()
        val rest = raw.substringAfter("://")
        val hash = rest.indexOf('#')
        val name = if (hash >= 0) dec(rest.substring(hash + 1)) else ""
        val noFrag = if (hash >= 0) rest.substring(0, hash) else rest
        val qm = noFrag.indexOf('?')
        val q = HashMap<String, String>()
        if (qm >= 0) noFrag.substring(qm + 1).split('&').forEach { kv ->
            val e = kv.indexOf('=')
            if (e > 0) q.putIfAbsent(dec(kv.substring(0, e)).lowercase(), dec(kv.substring(e + 1)))
        }
        val authority = (if (qm >= 0) noFrag.substring(0, qm) else noFrag).trimEnd('/')
        val at = authority.lastIndexOf('@')
        if (at <= 0) throw AmneziaParseException("کلید خصوصی در لینک نیست")
        val priv = dec(authority.substring(0, at)).trim()
        val (host, port) = splitEndpoint(authority.substring(at + 1))
        val pub = (q["publickey"] ?: q["public_key"] ?: q["peer_public_key"] ?: q["pk"])?.trim()
        if (!AmneziaConfig.validKey(priv)) throw AmneziaParseException("کلید خصوصی لینک خراب است")
        if (!AmneziaConfig.validKey(pub)) throw AmneziaParseException("publickey در لینک نیست یا خراب است")
        val addresses = split(q["address"] ?: q["ip"] ?: throw AmneziaParseException("address در لینک نیست"))
        val noiseCount = q["wnoisecount"]?.substringBefore('-')?.trim()?.toIntOrNull()?.coerceIn(1, 10)
        val payload = q["wpayloadsize"]?.split('-')?.mapNotNull { it.trim().toIntOrNull() }
        val hasNoise = q.containsKey("wnoise") && noiseCount != null
        val title = name.ifBlank { host }.take(60)
        return AmneziaConfig(
            id = newId(),
            name = title,
            privateKey = priv,
            addresses = addresses.map(::withPrefix),
            dns = split(q["dns"].orEmpty()).filter(::isIpLiteral),
            mtu = q["mtu"]?.toIntOrNull()?.takeIf { it in 576..1500 },
            jc = q["jc"]?.toIntOrNull() ?: (if (hasNoise) noiseCount else null),
            jmin = q["jmin"]?.toIntOrNull() ?: (if (hasNoise) (payload?.firstOrNull() ?: AmneziaConfig.DEFAULT_JMIN) else null),
            jmax = q["jmax"]?.toIntOrNull() ?: (if (hasNoise) (payload?.lastOrNull() ?: AmneziaConfig.DEFAULT_JMAX) else null),
            s = (1..4).map { q["s$it"]?.toIntOrNull() },
            h = (1..4).map { q["h$it"]?.takeIf { v -> v.isNotBlank() } },
            i = (1..5).map { q["i$it"]?.takeIf { v -> v.isNotBlank() } },
            publicKey = pub!!,
            presharedKey = (q["presharedkey"] ?: q["psk"])?.trim()?.takeIf { AmneziaConfig.validKey(it) },
            endpointHost = host,
            endpointPort = port,
            keepalive = q["keepalive"]?.toIntOrNull(),
            countryCode = CountryHint.of(title),
            addedAt = now,
        ).sane()
    }

    /** `host:port` or `[v6]:port`. */
    internal fun splitEndpoint(ep: String): Pair<String, Int> {
        val t = ep.trim()
        if (t.startsWith("[")) {
            val close = t.indexOf(']')
            if (close < 0) throw AmneziaParseException("Endpoint نامعتبر: $t")
            val port = t.substring(close + 1).removePrefix(":").toIntOrNull()?.takeIf { it in 1..65535 }
                ?: throw AmneziaParseException("پورت Endpoint نامعتبر است")
            return t.substring(1, close) to port
        }
        val colon = t.lastIndexOf(':')
        if (colon <= 0 || t.count { it == ':' } > 1) throw AmneziaParseException("Endpoint نامعتبر: $t")
        val host = t.substring(0, colon).trim().lowercase()
        val port = t.substring(colon + 1).trim().toIntOrNull()?.takeIf { it in 1..65535 }
            ?: throw AmneziaParseException("پورت Endpoint نامعتبر است")
        if (host.isEmpty() || host.any { it.isWhitespace() }) throw AmneziaParseException("Endpoint نامعتبر: $t")
        return host to port
    }

    /** Junk sizes the core accepts: min below max, both inside one packet. */
    private fun AmneziaConfig.sane(): AmneziaConfig {
        if (jc == null && jmin == null && jmax == null) return this
        val lo = (jmin ?: AmneziaConfig.DEFAULT_JMIN).coerceIn(1, 1200)
        val hi = (jmax ?: AmneziaConfig.DEFAULT_JMAX).coerceIn(1, 1280)
        return copy(jc = (jc ?: 0).coerceIn(0, 128), jmin = minOf(lo, hi - 1).coerceAtLeast(0), jmax = maxOf(hi, lo + 1))
    }

    private fun withPrefix(a: String): String {
        val t = a.trim()
        if (t.contains('/')) return t
        return if (t.contains(':')) "$t/128" else "$t/32"
    }

    private fun isIpLiteral(s: String): Boolean =
        s.isNotBlank() && (s.all { it.isDigit() || it == '.' } || (s.contains(':') && s.all { it.isLetterOrDigit() || it == ':' || it == '.' }))

    private fun split(v: String): List<String> = v.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun dec(s: String): String = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    private fun newId() = "amnezia:" + UUID.randomUUID().toString()

    private val LINK = Regex("(?i)(?<![a-z])(?:wireguard|wg)://[^\\s<>\"']+")
    private val VPN_KEY = Regex("(?i)(?<![a-z])vpn://[A-Za-z0-9_\\-+/=]+")
    private const val MAX_FILE_BYTES = 256 * 1024
    private const val MAX_ZIP_BYTES = 4L * 1024 * 1024
    const val MAX_CONFIGS = 400
}
