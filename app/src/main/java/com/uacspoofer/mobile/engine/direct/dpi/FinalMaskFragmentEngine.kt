// Anti-DPI vectors adapted from Alan-RIP-Dpi (AGPL-3.0), used with the author's permission via the owner. Modified.
package com.uacspoofer.mobile.engine.direct.dpi

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Exact Kotlin port of FinalMask fragment engine:
 * - Parses {"tcp":[{"type":"fragment","settings":{...}}, ...]}
 * - Supports packets ("tlshello", single int, or "lo-hi" range), lengths/length, delays/delay, maxSplit
 * - Supports chained masks, TLS ClientHello record splitting (with single-write merge when delay=0),
 *   direct Socket wrapping, and loopback TCP Proxy for stock Xray-core.
 */
object FinalMaskFragmentEngine {

    const val PRESET_TLS_HELLO_BALANCED =
        """{"tcp":[{"type":"fragment","settings":{"packets":"tlshello","length":"10-20","delay":"5-15"}}]}"""

    const val PRESET_TLS_HELLO_STRICT =
        """{"tcp":[{"type":"fragment","settings":{"packets":"tlshello","lengths":["2-5","5-12","10-25"],"delays":["2-6","5-12"],"maxSplit":"12-20"}}]}"""

    const val PRESET_TCP_1_3_MERGED =
        """{"tcp":[{"type":"fragment","settings":{"packets":"1-3","length":"16-48","delay":"2-8"}}]}"""

    data class FragCfg(
        val hello: Boolean,
        val pFrom: Long,
        val pTo: Long,
        val lenMin: LongArray,
        val lenMax: LongArray,
        val delMin: LongArray,
        val delMax: LongArray,
        val splitMin: Long,
        val splitMax: Long
    )

    /** Accepts null, Int/Long/Double (104), "104", or "100-200". */
    fun parseRange(v: Any?): Pair<Long, Long> {
        if (v == null || v === JSONObject.NULL) return 0L to 0L
        val s: String = when (v) {
            is Number -> {
                val n = v.toLong()
                return n to n
            }
            is String -> v.trim()
            else -> throw IllegalArgumentException("invalid value: $v")
        }
        if (s.isEmpty()) return 0L to 0L
        val dashIdx = s.indexOf('-')
        val lo: Long
        var hi: Long
        if (dashIdx >= 0) {
            val a = s.substring(0, dashIdx).trim()
            val b = s.substring(dashIdx + 1).trim()
            lo = a.toLongOrNull() ?: throw IllegalArgumentException("invalid value: \"$s\"")
            hi = b.toLongOrNull() ?: throw IllegalArgumentException("invalid value: \"$s\"")
        } else {
            lo = s.toLongOrNull() ?: throw IllegalArgumentException("invalid value: \"$s\"")
            hi = lo
        }
        return if (hi < lo) hi to lo else lo to hi
    }

    private fun rangeList(settings: JSONObject, plural: String, single: String): Pair<LongArray, LongArray> {
        val arr: JSONArray? = if (settings.has(plural) && !settings.isNull(plural)) {
            settings.optJSONArray(plural)
        } else null
        if (arr != null && arr.length() > 0) {
            val mins = LongArray(arr.length())
            val maxs = LongArray(arr.length())
            for (i in 0 until arr.length()) {
                val (lo, hi) = parseRange(arr.get(i))
                mins[i] = lo
                maxs[i] = hi
            }
            return mins to maxs
        }
        val singleVal = if (settings.has(single) && !settings.isNull(single)) settings.get(single) else null
        val (lo, hi) = parseRange(singleVal)
        return longArrayOf(lo) to longArrayOf(hi)
    }

    /**
     * Parses {"tcp":[{"type":"fragment","settings":{...}}, ...]}.
     * Only fragment masks are supported; unsupported masks throw an explicit error instead of being silently ignored.
     */
    fun parseFinalmask(text: String): List<FragCfg> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        val root = try {
            JSONObject(trimmed)
        } catch (e: Throwable) {
            throw IllegalArgumentException("finalmask: invalid JSON: ${e.message}")
        }
        val list = root.optJSONArray("tcp") ?: return emptyList()
        val out = ArrayList<FragCfg>(list.length())
        for (i in 0 until list.length()) {
            val mk = list.optJSONObject(i) ?: continue
            val typeStr = mk.optString("type", "")
            if (typeStr != "fragment") {
                throw IllegalArgumentException("finalmask: mask \"$typeStr\" is not supported (only fragment)")
            }
            val st = mk.optJSONObject("settings") ?: JSONObject()
            var hello = false
            var pFrom = 0L
            var pTo = 0L
            if (st.has("packets") && !st.isNull("packets")) {
                when (val p = st.get("packets")) {
                    is String -> {
                        if (p.trim().equals("tlshello", ignoreCase = true)) {
                            hello = true
                            pFrom = 0L
                            pTo = 1L
                        } else {
                            val r = parseRange(p)
                            pFrom = r.first
                            pTo = r.second
                        }
                    }
                    is Number -> {
                        pFrom = p.toLong()
                        pTo = p.toLong()
                    }
                }
            }
            if (!hello && pFrom == 0L) {
                throw IllegalArgumentException("finalmask: packets cannot be 0 or empty")
            }
            val (lenMin, lenMax) = rangeList(st, "lengths", "length")
            if (lenMin.isEmpty() || lenMin[lenMin.size - 1] == 0L) {
                throw IllegalArgumentException("finalmask: the last value of lengths cannot be 0")
            }
            val (delMin, delMax) = rangeList(st, "delays", "delay")
            val splitVal = if (st.has("maxSplit") && !st.isNull("maxSplit")) st.get("maxSplit") else null
            val (splitMin, splitMax) = parseRange(splitVal)

            out.add(
                FragCfg(
                    hello = hello,
                    pFrom = pFrom,
                    pTo = pTo,
                    lenMin = lenMin,
                    lenMax = lenMax,
                    delMin = delMin,
                    delMax = delMax,
                    splitMin = splitMin,
                    splitMax = splitMax
                )
            )
        }
        return out
    }

    fun validateFinalmask(text: String): Pair<Boolean, String> {
        if (text.trim().isEmpty()) return true to "خالی (پیش‌فرض TLS Hello)"
        return try {
            val masks = parseFinalmask(text)
            if (masks.isEmpty()) {
                false to "هیچ ماسک fragment در آرایه tcp یافت نشد."
            } else {
                true to "معتبر (${masks.size} لایه fragment فعال)"
            }
        } catch (t: Throwable) {
            false to (t.message ?: "خطا در فرمت finalmask")
        }
    }

    internal fun between(lo: Long, hi: Long): Long {
        if (hi <= lo) return lo
        val span = (hi - lo) + 1L
        if (span <= 0L) return lo
        return lo + ThreadLocalRandom.current().nextLong(span)
    }

    internal fun pick(min: LongArray, max: LongArray, i: Int): Pair<Long, Long> {
        val idx = if (i >= min.size) min.size - 1 else i
        return min[idx] to max[idx]
    }

    /** Stacks masks so the first mask sees application writes and the last writes to the wire. */
    fun chainOutputStreams(cfgs: List<FragCfg>, wire: OutputStream): OutputStream {
        var w = wire
        for (i in cfgs.indices.reversed()) {
            w = FragOutputStream(cfgs[i], w)
        }
        return w
    }

    /** Wraps an already-connected raw Socket so TLS/HTTP writes pass through the chained finalmask writers. */
    fun wrapSocket(raw: Socket, masks: List<FragCfg>): Socket {
        if (masks.isEmpty()) return raw
        return FinalMaskSocketWrapper(raw, masks)
    }
}

internal class FragOutputStream(
    private val c: FinalMaskFragmentEngine.FragCfg,
    private val wire: OutputStream
) : OutputStream() {

    private var count: Long = 0L

    override fun write(b: Int) {
        write(byteArrayOf(b.toByte()), 0, 1)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len <= 0) return
        val p = if (off == 0 && len == b.size) b else b.copyOfRange(off, off + len)
        count++

        if (c.hello) {
            if (count != 1L || p.size <= 5 || (p[0].toInt() and 0xFF) != 22) {
                wire.write(p)
                wire.flush()
                return
            }
            val recordLen = 5 + (((p[3].toInt() and 0xFF) shl 8) or (p[4].toInt() and 0xFF))
            if (p.size < recordLen) {
                wire.write(p)
                wire.flush()
                return
            }
            val data = p.copyOfRange(5, recordLen)
            val merge = c.delMax.size == 1 && c.delMax[0] == 0L
            val maxSplit = FinalMaskFragmentEngine.between(c.splitMin, c.splitMax)
            val merged = if (merge) ByteArrayOutputStream(recordLen + 64) else null

            var n = 0L
            var from = 0
            while (true) {
                val (lo, hi) = FinalMaskFragmentEngine.pick(c.lenMin, c.lenMax, n.toInt())
                var to = from + FinalMaskFragmentEngine.between(lo, hi).toInt()
                if (to > data.size || (maxSplit > 0L && n + 1L >= maxSplit)) {
                    to = data.size
                }
                val l = (to - from).coerceAtLeast(0)
                val rec = ByteArray(5 + l)
                rec[0] = p[0]
                rec[1] = p[1]
                rec[2] = p[2]
                rec[3] = ((l ushr 8) and 0xFF).toByte()
                rec[4] = (l and 0xFF).toByte()
                if (l > 0) System.arraycopy(data, from, rec, 5, l)
                from = to

                if (merge) {
                    merged!!.write(rec)
                } else {
                    val (dlo, dhi) = FinalMaskFragmentEngine.pick(c.delMin, c.delMax, n.toInt())
                    wire.write(rec)
                    wire.flush()
                    if (dhi > 0L) {
                        val ms = FinalMaskFragmentEngine.between(dlo, dhi)
                        if (ms > 0L) try { Thread.sleep(ms) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw IOException("Interrupted") }
                    }
                }
                n++
                if (from >= data.size) {
                    if (merged != null && merged.size() > 0) {
                        wire.write(merged.toByteArray())
                        wire.flush()
                    }
                    if (p.size > recordLen) {
                        wire.write(p, recordLen, p.size - recordLen)
                        wire.flush()
                    }
                    return
                }
            }
        }

        if (c.pFrom != 0L && (count < c.pFrom || count > c.pTo)) {
            wire.write(p)
            wire.flush()
            return
        }

        val maxSplit = FinalMaskFragmentEngine.between(c.splitMin, c.splitMax)
        var n = 0L
        var from = 0
        while (true) {
            val (lo, hi) = FinalMaskFragmentEngine.pick(c.lenMin, c.lenMax, n.toInt())
            var to = from + FinalMaskFragmentEngine.between(lo, hi).toInt()
            if (to > p.size || (maxSplit > 0L && n + 1L >= maxSplit)) {
                to = p.size
            }
            val l = (to - from).coerceAtLeast(0)
            if (l > 0) {
                wire.write(p, from, l)
                wire.flush()
            }
            from = to
            val (dlo, dhi) = FinalMaskFragmentEngine.pick(c.delMin, c.delMax, n.toInt())
            if (dhi > 0L) {
                val ms = FinalMaskFragmentEngine.between(dlo, dhi)
                if (ms > 0L) try { Thread.sleep(ms) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw IOException("Interrupted") }
            }
            n++
            if (from >= p.size) return
        }
    }

    override fun flush() {
        wire.flush()
    }
}

/**
 * Ensures the first TLS handshake record (0x16) reaches the chained FragOutputStream
 * as ONE write even if Conscrypt splits the 5-byte header from the body.
 */
internal class FirstTlsRecordCoalescingOutputStream(
    private val downstream: OutputStream
) : FilterOutputStream(downstream) {
    private var firstDone = false
    private val pending = ByteArrayOutputStream(1024)

    override fun write(b: Int) {
        write(byteArrayOf(b.toByte()), 0, 1)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len <= 0) return
        if (firstDone) {
            downstream.write(b, off, len)
            return
        }
        pending.write(b, off, len)
        val buf = pending.toByteArray()
        if ((buf[0].toInt() and 0xFF) != 22) {
            firstDone = true
            pending.reset()
            downstream.write(buf)
            return
        }
        if (buf.size < 5) return
        val recLen = 5 + (((buf[3].toInt() and 0xFF) shl 8) or (buf[4].toInt() and 0xFF))
        if (buf.size >= recLen) {
            firstDone = true
            pending.reset()
            downstream.write(buf)
        }
    }

    override fun flush() {
        if (!firstDone && pending.size() > 0) {
            val buf = pending.toByteArray()
            if ((buf[0].toInt() and 0xFF) != 22 || buf.size >= 5) {
                val recLen = if (buf.size >= 5) 5 + (((buf[3].toInt() and 0xFF) shl 8) or (buf[4].toInt() and 0xFF)) else Int.MAX_VALUE
                if ((buf[0].toInt() and 0xFF) != 22 || buf.size >= recLen) {
                    firstDone = true
                    pending.reset()
                    downstream.write(buf)
                }
            }
        }
        downstream.flush()
    }
}

internal class FinalMaskSocketWrapper(
    private val delegate: Socket,
    private val masks: List<FinalMaskFragmentEngine.FragCfg>
) : Socket() {

    private val wrappedOut: OutputStream by lazy {
        val chained = FinalMaskFragmentEngine.chainOutputStreams(masks, delegate.getOutputStream())
        if (masks.any { it.hello }) FirstTlsRecordCoalescingOutputStream(chained) else chained
    }

    override fun getInputStream(): InputStream = delegate.getInputStream()
    override fun getOutputStream(): OutputStream = wrappedOut
    override fun close() = delegate.close()
    override fun isClosed(): Boolean = delegate.isClosed
    override fun isConnected(): Boolean = delegate.isConnected
    override fun isBound(): Boolean = delegate.isBound
    override fun getInetAddress(): InetAddress = delegate.inetAddress
    override fun getLocalAddress(): InetAddress = delegate.localAddress
    override fun getPort(): Int = delegate.port
    override fun getLocalPort(): Int = delegate.localPort
    override fun setSoTimeout(timeout: Int) { delegate.soTimeout = timeout }
    override fun getSoTimeout(): Int = delegate.soTimeout
    override fun setTcpNoDelay(on: Boolean) { delegate.tcpNoDelay = on }
    override fun getTcpNoDelay(): Boolean = delegate.tcpNoDelay
    override fun shutdownInput() = delegate.shutdownInput()
    override fun shutdownOutput() = delegate.shutdownOutput()
}

/**
 * Loopback TCP proxy on 127.0.0.1 that fragments outgoing connections via FinalMaskFragmentEngine.
 * Allows stock Xray-core (which cannot parse FinalMask JSON) to get identical fragment behavior.
 */
class FinalMaskLoopbackProxy private constructor(
    private val server: ServerSocket,
    private val targetHost: String,
    private val targetPort: Int,
    private val masks: List<FinalMaskFragmentEngine.FragCfg>,
    private val upstreamFactory: () -> Socket
) : AutoCloseable {

    private val closed = AtomicBoolean(false)

    val host: String = "127.0.0.1"
    val port: Int = server.localPort

    init {
        Thread({
            while (!closed.get()) {
                val client = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                Thread({ handleClient(client) }, "FinalMaskProxy-Conn").apply {
                    isDaemon = true
                    start()
                }
            }
        }, "FinalMaskProxy-Accept-$port").apply {
            isDaemon = true
            start()
        }
    }

    private fun handleClient(client: Socket) {
        var up: Socket? = null
        try {
            client.tcpNoDelay = true
            up = upstreamFactory().apply {
                tcpNoDelay = true
                connect(InetSocketAddress(targetHost, targetPort), 10_000)
            }
            val upSock = up

            // Upstream -> Client pump
            Thread({
                try {
                    val buf = ByteArray(32 * 1024)
                    val uIn = upSock.getInputStream()
                    val cOut = client.getOutputStream()
                    while (true) {
                        val n = uIn.read(buf)
                        if (n <= 0) break
                        cOut.write(buf, 0, n)
                        cOut.flush()
                    }
                } catch (_: Throwable) {
                } finally {
                    try { client.close() } catch (_: Throwable) {}
                }
            }, "FinalMaskProxy-Down").apply {
                isDaemon = true
                start()
            }

            // Client -> Upstream pump with chained finalmask writers
            val maskedOut = FinalMaskFragmentEngine.chainOutputStreams(masks, upSock.getOutputStream())
            val br = BufferedInputStream(client.getInputStream(), 64 * 1024)

            // Hand the first TLS record to the masks as ONE write, like a real TLS stack
            br.mark(5)
            val hdr = ByteArray(5)
            if (readExactly(br, hdr, 0, 5)) {
                if ((hdr[0].toInt() and 0xFF) == 22) {
                    val bodyLen = ((hdr[3].toInt() and 0xFF) shl 8) or (hdr[4].toInt() and 0xFF)
                    if (bodyLen in 1..65535) {
                        val rec = ByteArray(5 + bodyLen)
                        System.arraycopy(hdr, 0, rec, 0, 5)
                        if (!readExactly(br, rec, 5, bodyLen)) return
                        maskedOut.write(rec)
                        maskedOut.flush()
                    } else {
                        maskedOut.write(hdr)
                        maskedOut.flush()
                    }
                } else {
                    br.reset()
                }
            } else {
                return
            }

            val buf = ByteArray(32 * 1024)
            while (true) {
                val n = br.read(buf)
                if (n <= 0) break
                maskedOut.write(buf, 0, n)
                maskedOut.flush()
            }
        } catch (_: Throwable) {
        } finally {
            try { up?.close() } catch (_: Throwable) {}
            try { client.close() } catch (_: Throwable) {}
        }
    }

    private fun readExactly(inp: InputStream, buf: ByteArray, offset: Int, length: Int): Boolean {
        var pos = 0
        while (pos < length) {
            val n = inp.read(buf, offset + pos, length - pos)
            if (n < 0) return false
            pos += n
        }
        return true
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            try { server.close() } catch (_: Throwable) {}
        }
    }

    companion object {
        /** Returns null when disabled or no fragment masks are present (caller keeps direct address). */
        fun start(
            enabled: Boolean,
            finalmaskJson: String,
            targetHost: String,
            targetPort: Int,
            upstreamFactory: () -> Socket // caller must pass a VpnService-protected socket
        ): FinalMaskLoopbackProxy? {
            if (!enabled) return null
            val masks = FinalMaskFragmentEngine.parseFinalmask(finalmaskJson)
            if (masks.isEmpty()) return null
            val srv = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
            return FinalMaskLoopbackProxy(srv, targetHost, targetPort, masks, upstreamFactory)
        }
    }
}
