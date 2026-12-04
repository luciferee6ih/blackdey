package com.uacspoofer.mobile.engine.npv

import android.content.Context
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.chain.CoreInputStore
import com.uacspoofer.mobile.engine.donated.DonatedQuic
import com.uacspoofer.mobile.engine.outline.OutlineStore
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.profiles.ProfileStore

/**
 * NPV import: the configs a user has from NPV Tunnel in a form they can open themselves (links
 * they exported, copied or were sent, a text file of them, or a shared post).
 *
 * Each standard link goes to the engine that runs it, the same way that engine's own import does:
 *  - vless / vmess / trojan -> Xray (the user's own configs, [ProfileStore]);
 *  - ss -> Outline (Shadowsocks access keys, [OutlineStore]);
 *  - hysteria2 / hy2 / tuic -> Hysteria2 / TUIC on sing-box ([CoreInputStore], engine 17).
 *
 * A locked NPV Tunnel file (.npvt / .npvs, or a file starting with NPVT / NPVS) is protected by
 * its author: it is recognised and refused with a clear message, never stored, opened or read
 * here. The user opens it in NPV Tunnel itself.
 */
object NpvImport {
    data class Split(
        val xray: List<String> = emptyList(),
        val shadowsocks: List<String> = emptyList(),
        val quic: List<String> = emptyList(),
        /** Links of a kind no engine here runs (socks, plain http …), counted for the message. */
        val unsupported: Int = 0,
    ) {
        val total: Int get() = xray.size + shadowsocks.size + quic.size
    }

    data class Result(val xray: Int = 0, val shadowsocks: Int = 0, val quic: Int = 0, val unsupported: Int = 0, val locked: Boolean = false) {
        val added: Int get() = xray + shadowsocks + quic
    }

    private val ANY_LINK = Regex("""(?i)(?<![a-z0-9+.-])([a-z][a-z0-9+.-]{1,15})://[^\s"'<>`]+""")
    private val XRAY = setOf("vless", "vmess", "trojan")
    private val SS = setOf("ss")
    private val QUIC = setOf("hysteria2", "hy2", "tuic")
    private val IGNORED = setOf("http", "https", "tg", "ftp", "file", "content", "intent")

    /** A locked NPV Tunnel file, by name or by its first bytes. */
    fun isLocked(name: String?, head: ByteArray): Boolean {
        val lower = name.orEmpty().lowercase()
        if (lower.endsWith(".npvt") || lower.endsWith(".npvs")) return true
        val start = String(head.copyOfRange(0, minOf(5, head.size)), Charsets.ISO_8859_1)
        return start.startsWith("NPVT") || start.startsWith("NPVS")
    }

    /** Sorts every link in [text] by the engine that runs it. Pure, so it is tested off the phone. */
    fun split(text: String): Split {
        val xray = ArrayList<String>()
        val ss = ArrayList<String>()
        val quic = ArrayList<String>()
        var unsupported = 0
        ANY_LINK.findAll(text).forEach { m ->
            val link = m.value.trimEnd(')', ',', '.', ';', ']', '}')
            when (m.groupValues[1].lowercase()) {
                in XRAY -> xray += link
                in SS -> ss += link
                in QUIC -> quic += link
                in IGNORED -> Unit
                else -> unsupported++
            }
        }
        return Split(xray.distinct(), ss.distinct(), quic.distinct(), unsupported)
    }

    /** Blocking; off the main thread. */
    fun importText(context: Context, text: String): Result {
        val s = split(text)
        val app = context.applicationContext
        val xray = if (s.xray.isEmpty()) 0 else runCatching { ProfileStore(app).importText(s.xray.joinToString("\n")).importedCount }.getOrDefault(0)
        val ss = if (s.shadowsocks.isEmpty()) 0 else runCatching { OutlineStore.get(app).importText(s.shadowsocks.joinToString("\n")).size }.getOrDefault(0)
        val quic = if (s.quic.isEmpty()) 0 else CoreInputStore.get(app).add(EngineMode.DONATED_QUIC, s.quic.map { it to DonatedQuic.name(it) })
        val r = Result(xray, ss, quic, s.unsupported)
        runCatching { AppLogRepository.info(LogSource.SERVICE, "[NPV] import: xray=$xray ss=$ss quic=$quic unsupported=${s.unsupported}") }
        return r
    }

    /** A file: a locked NPV Tunnel file is refused untouched; anything else is read for links. */
    fun importFile(context: Context, name: String?, bytes: ByteArray): Result {
        if (isLocked(name, bytes)) {
            runCatching { AppLogRepository.warning(LogSource.SERVICE, "[NPV] locked NPV Tunnel file refused, open it in NPV Tunnel") }
            return Result(locked = true)
        }
        return importText(context, String(bytes, Charsets.UTF_8))
    }

    /** One line for the toast. */
    fun message(r: Result): String = when {
        r.locked -> "فایل قفل‌شده‌ی NPV Tunnel است؛ فقط در خود NPV Tunnel باز می‌شود و اینجا وارد نمی‌شود"
        r.added == 0 && r.unsupported > 0 -> "این لینک‌ها در هیچ موتوری اجرا نمی‌شوند"
        r.added == 0 -> "کانفیگ معتبری پیدا نشد"
        else -> buildList {
            if (r.xray > 0) add("${r.xray} Xray")
            if (r.shadowsocks > 0) add("${r.shadowsocks} Outline")
            if (r.quic > 0) add("${r.quic} Hysteria2 / TUIC")
        }.joinToString("، ", postfix = " کانفیگ اضافه شد")
    }
}
