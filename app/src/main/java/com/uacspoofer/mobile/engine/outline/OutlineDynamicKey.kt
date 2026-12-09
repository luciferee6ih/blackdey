package com.uacspoofer.mobile.engine.outline

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Fetches an Outline dynamic key (`ssconf://host/path` = `https://host/path`). Blackdey excludes
 * its own package from the VPN, so the request always uses the phone's real network, the same
 * way the Outline apps fetch it before each connect. Only https; the body is capped.
 */
internal object OutlineDynamicKey {
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .build()
    }

    /** The key behind [url] (an `https://` address from [OutlineKeyParser.ssconfUrl]). */
    fun fetch(
        url: String,
        name: String?,
        now: Long = System.currentTimeMillis(),
        sourceLabel: String? = null,
    ): OutlineKey =
        OutlineKeyParser.parseDynamicBody(get(url), url, name, now, sourceLabel = sourceLabel)

    private fun get(url: String): String {
        if (!url.startsWith("https://", ignoreCase = true)) throw OutlineParseException("کلید پویا فقط از https خوانده می‌شود")
        val request = runCatching { Request.Builder().url(url).header("User-Agent", "Blackdey").get().build() }
            .getOrElse { throw OutlineParseException("آدرس کلید پویا خراب است") }
        client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("کلید پویا پاسخ نداد (HTTP ${r.code})")
            val body = r.body ?: throw IllegalStateException("کلید پویا پاسخ خالی داد")
            val source = body.source()
            source.request(MAX_BYTES + 1L)
            if (source.buffer.size > MAX_BYTES) throw IllegalStateException("پاسخ کلید پویا بیش از حد بزرگ است")
            return source.buffer.readUtf8()
        }
    }

    private const val MAX_BYTES = 64 * 1024
}
