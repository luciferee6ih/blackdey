package com.uacspoofer.mobile.engine.download

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/**
 * In-memory mirrors for [HttpFetcher]. Each URL gets a script of behaviours, used in order (the
 * last one repeats). Every request is recorded with the Range start it asked for.
 */
internal class FakeHttp : HttpFetcher {
    sealed interface Act {
        /** Serves [bytes], honouring Range with 206 unless [ignoreRange]. */
        data class Serve(val bytes: ByteArray, val ignoreRange: Boolean = false, val type: String = "application/octet-stream") : Act
        /** Serves [bytes] like [Serve] but the connection drops after [cutAfter] body bytes. */
        data class Drop(val bytes: ByteArray, val cutAfter: Int) : Act
        data class Status(val code: Int) : Act
        /** 206 with a Content-Range that does not start where asked. */
        data class BadRange(val bytes: ByteArray) : Act
        data object Refuse : Act
    }

    data class Call(val url: String, val rangeStart: Long)

    private val scripts = HashMap<String, MutableList<Act>>()
    val calls = ArrayList<Call>()

    fun on(url: String, vararg acts: Act): FakeHttp {
        scripts[url] = acts.toMutableList()
        return this
    }

    fun callsTo(url: String): List<Call> = calls.filter { it.url == url }

    override fun get(url: String, rangeStart: Long): HttpResponse {
        calls += Call(url, rangeStart)
        val script = scripts[url] ?: return HttpResponse(404, "text/plain", null, 0, ByteArrayInputStream(ByteArray(0)))
        val act = if (script.size > 1) script.removeAt(0) else script.first()
        return when (act) {
            is Act.Status -> HttpResponse(act.code, "text/plain", null, 0, ByteArrayInputStream(ByteArray(0)))
            Act.Refuse -> throw IOException("connection refused")
            is Act.Serve -> serve(act.bytes, rangeStart, act.ignoreRange, act.type, null)
            is Act.Drop -> serve(act.bytes, rangeStart, false, "application/octet-stream", act.cutAfter)
            is Act.BadRange -> {
                val body = act.bytes.copyOfRange(0, act.bytes.size)
                HttpResponse(206, "application/octet-stream", "bytes 0-${act.bytes.size - 1}/${act.bytes.size}", body.size.toLong(), ByteArrayInputStream(body))
            }
        }
    }

    private fun serve(bytes: ByteArray, rangeStart: Long, ignoreRange: Boolean, type: String, cutAfter: Int?): HttpResponse {
        val partial = rangeStart > 0 && !ignoreRange
        val body = if (partial) bytes.copyOfRange(rangeStart.toInt(), bytes.size) else bytes
        val stream: InputStream = if (cutAfter == null) ByteArrayInputStream(body) else DroppingStream(body, cutAfter)
        return if (partial) {
            HttpResponse(206, type, "bytes $rangeStart-${bytes.size - 1}/${bytes.size}", body.size.toLong(), stream)
        } else {
            HttpResponse(200, type, null, body.size.toLong(), stream)
        }
    }

    private class DroppingStream(private val data: ByteArray, private val cutAfter: Int) : InputStream() {
        private var pos = 0
        override fun read(): Int {
            if (pos >= cutAfter) throw IOException("connection reset")
            if (pos >= data.size) return -1
            return data[pos++].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= cutAfter) throw IOException("connection reset")
            if (pos >= data.size) return -1
            val n = minOf(len, cutAfter - pos, data.size - pos)
            System.arraycopy(data, pos, b, off, n)
            pos += n
            return n
        }
    }
}
