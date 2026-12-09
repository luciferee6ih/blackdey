package com.uacspoofer.mobile.engine.softether

import java.io.ByteArrayOutputStream
import java.net.URI

enum class SoftEtherTransport(val wireName: String) {
    TCP("tcp"),
    RUDP("rudp"),
}

/**
 * One SoftEther VPN client endpoint profile.
 *
 * Supports `softether://user:pass@host:port/HUB?transport=tcp|rudp#label` links.
 * Passwords are excluded from [toString] and must never be written to logs.
 */
data class SoftEtherProfile(
    val host: String,
    val port: Int = DEFAULT_PORT,
    val hub: String = DEFAULT_HUB,
    val username: String = "",
    val password: String = "",
    val transport: SoftEtherTransport = SoftEtherTransport.TCP,
    val label: String = "",
) {
    init {
        require(host.isNotBlank()) { "SoftEther host must not be blank" }
        require(port in 1..65535) { "SoftEther port out of range: $port" }
    }

    val endpoint: String
        get() = if (host.contains(':')) "[$host]:$port" else "$host:$port"

    /** Never print the password. */
    override fun toString(): String {
        val display = label.ifBlank { endpoint }
        return "SoftEtherProfile($display, $endpoint/$hub, user=$username, transport=${transport.wireName})"
    }

    fun toLink(): String = buildString {
        append(SCHEME)
        append("://")
        if (username.isNotEmpty() || password.isNotEmpty()) {
            append(encodeComponent(username))
            if (password.isNotEmpty()) {
                append(':')
                append(encodeComponent(password))
            }
            append('@')
        }
        append(if (host.contains(':')) "[$host]" else host)
        append(':')
        append(port)
        append('/')
        if (hub.isNotEmpty()) {
            append(encodeComponent(hub))
        }
        append("?transport=")
        append(transport.wireName)
        if (label.isNotEmpty()) {
            append('#')
            append(encodeComponent(label))
        }
    }

    companion object {
        const val SCHEME = "softether"
        const val DEFAULT_PORT = 443
        const val DEFAULT_HUB = "VPNGATE"

        fun parseLinkOrNull(link: String): SoftEtherProfile? =
            runCatching { fromLink(link) }.getOrNull()

        fun fromLink(link: String): SoftEtherProfile {
            val trimmed = link.trim()
            if (trimmed.isEmpty()) throw IllegalArgumentException("Empty SoftEther link")

            val uri = try {
                URI(trimmed)
            } catch (_: Exception) {
                throw IllegalArgumentException("Malformed SoftEther link")
            }

            if (!SCHEME.equals(uri.scheme, ignoreCase = true)) {
                throw IllegalArgumentException("Unsupported scheme: ${uri.scheme.orEmpty()}")
            }

            val host = uri.host
                ?.removeSurrounding("[", "]")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException("Missing SoftEther host")

            val port = if (uri.port == -1) DEFAULT_PORT else uri.port
            if (port !in 1..65535) {
                throw IllegalArgumentException("Invalid SoftEther port: $port")
            }

            val rawUserInfo = uri.rawUserInfo
            val (username, password) = if (rawUserInfo.isNullOrEmpty()) {
                "" to ""
            } else {
                val colon = rawUserInfo.indexOf(':')
                if (colon < 0) {
                    decodeComponent(rawUserInfo) to ""
                } else {
                    decodeComponent(rawUserInfo.substring(0, colon)) to
                        decodeComponent(rawUserInfo.substring(colon + 1))
                }
            }

            val rawHub = uri.rawPath.orEmpty().removePrefix("/")
            val hub = if (rawHub.isEmpty()) "" else decodeComponent(rawHub)

            var transport = SoftEtherTransport.TCP
            val rawQuery = uri.rawQuery
            if (!rawQuery.isNullOrEmpty()) {
                for (pair in rawQuery.split('&')) {
                    if (pair.isEmpty()) continue
                    val eq = pair.indexOf('=')
                    val key = decodeComponent(if (eq < 0) pair else pair.substring(0, eq))
                    val value = if (eq < 0) "" else decodeComponent(pair.substring(eq + 1))
                    if (key.equals("transport", ignoreCase = true) && value.isNotEmpty()) {
                        transport = when (value.lowercase()) {
                            "tcp" -> SoftEtherTransport.TCP
                            "rudp" -> SoftEtherTransport.RUDP
                            else -> throw IllegalArgumentException("Unsupported SoftEther transport: $value")
                        }
                    }
                }
            }

            val label = uri.rawFragment?.let(::decodeComponent).orEmpty()

            return SoftEtherProfile(
                host = host,
                port = port,
                hub = hub,
                username = username,
                password = password,
                transport = transport,
                label = label,
            )
        }

        private fun encodeComponent(value: String): String {
            if (value.isEmpty()) return ""
            val bytes = value.toByteArray(Charsets.UTF_8)
            val out = StringBuilder(bytes.size)
            for (b in bytes) {
                val c = b.toInt() and 0xFF
                if (isUnreserved(c)) {
                    out.append(c.toChar())
                } else {
                    out.append('%')
                    out.append(HEX[(c ushr 4) and 0x0F])
                    out.append(HEX[c and 0x0F])
                }
            }
            return out.toString()
        }

        private fun decodeComponent(value: String): String {
            if (value.isEmpty() || !value.contains('%')) return value
            val out = ByteArrayOutputStream(value.length)
            var i = 0
            while (i < value.length) {
                val ch = value[i]
                if (ch == '%') {
                    if (i + 2 >= value.length) {
                        throw IllegalArgumentException("Incomplete percent-encoding")
                    }
                    val hi = hexDigit(value[i + 1])
                    val lo = hexDigit(value[i + 2])
                    if (hi < 0 || lo < 0) {
                        throw IllegalArgumentException("Invalid percent-encoding")
                    }
                    out.write((hi shl 4) or lo)
                    i += 3
                } else {
                    out.write(ch.toString().toByteArray(Charsets.UTF_8))
                    i++
                }
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }

        private fun isUnreserved(c: Int): Boolean =
            (c in 'A'.code..'Z'.code) ||
                (c in 'a'.code..'z'.code) ||
                (c in '0'.code..'9'.code) ||
                c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code

        private fun hexDigit(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }

        private val HEX = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'A', 'B', 'C', 'D', 'E', 'F')
    }
}
