package com.uacspoofer.mobile.engine.download

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** [HttpFetcher] over OkHttp. A client per call via [client], so it sees the network as it is now. */
class OkHttpFetcher(private val client: () -> OkHttpClient) : HttpFetcher {
    override fun get(url: String, rangeStart: Long): HttpResponse {
        val req = Request.Builder().url(url)
            .header("User-Agent", "Blackdey-Android-Engines")
            .header("Accept-Encoding", "identity")
            .apply { if (rangeStart > 0) header("Range", "bytes=$rangeStart-") }
            .build()
        val resp = client().newCall(req).execute()
        val body = resp.body ?: run {
            resp.close()
            throw IOException("empty body")
        }
        return HttpResponse(
            code = resp.code,
            contentType = resp.header("Content-Type"),
            contentRange = resp.header("Content-Range"),
            contentLength = body.contentLength(),
            body = body.byteStream(),
        )
    }
}
