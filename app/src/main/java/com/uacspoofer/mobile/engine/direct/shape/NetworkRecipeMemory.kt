package com.uacspoofer.mobile.engine.direct.shape

import java.io.File
import java.security.MessageDigest

class NetworkRecipeMemory(
    private val storageFile: File,
    private val maxNetworks: Int = MAX_NETWORKS,
    private val badDecayMs: Long = BAD_DECAY_MS,
    private val failuresToMarkBad: Int = FAILURES_TO_MARK_BAD,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private data class RecipeRecord(
        val id: String,
        var successCount: Int = 0,
        var consecutiveFailures: Int = 0,
        var lastSuccessAtMs: Long = 0L,
        var lastFailureAtMs: Long = 0L,
    )

    private data class NetworkEntry(
        val key: String,
        var updatedAtMs: Long,
        val recipes: MutableMap<String, RecipeRecord> = linkedMapOf(),
    )

    private val lock = Any()
    private val networks = linkedMapOf<String, NetworkEntry>()

    init {
        loadLocked()
    }

    fun recordSuccess(networkKey: String, recipeId: String) = synchronized(lock) {
        val now = clock()
        val entry = networks.getOrPut(networkKey) { NetworkEntry(networkKey, now) }
        entry.updatedAtMs = now
        val rec = entry.recipes.getOrPut(recipeId) { RecipeRecord(recipeId) }
        rec.successCount += 1
        rec.consecutiveFailures = 0
        rec.lastSuccessAtMs = now
        enforceBoundLocked()
        saveLocked()
    }

    fun recordFailure(networkKey: String, recipeId: String) = synchronized(lock) {
        val now = clock()
        val entry = networks.getOrPut(networkKey) { NetworkEntry(networkKey, now) }
        entry.updatedAtMs = now
        val rec = entry.recipes.getOrPut(recipeId) { RecipeRecord(recipeId) }
        if (rec.consecutiveFailures >= failuresToMarkBad && (now - rec.lastFailureAtMs) >= badDecayMs) {
            rec.consecutiveFailures = 0
        }
        rec.consecutiveFailures += 1
        rec.lastFailureAtMs = now
        enforceBoundLocked()
        saveLocked()
    }

    fun isBad(networkKey: String, recipeId: String): Boolean = synchronized(lock) {
        val rec = networks[networkKey]?.recipes?.get(recipeId) ?: return false
        if (rec.consecutiveFailures < failuresToMarkBad) return false
        val elapsed = clock() - rec.lastFailureAtMs
        elapsed < badDecayMs
    }

    fun bestFor(networkKey: String): String? = synchronized(lock) {
        val entry = networks[networkKey] ?: return null
        val now = clock()
        entry.recipes.values
            .filter { rec ->
                rec.successCount > 0 && !isBadRec(rec, now)
            }
            .sortedWith(
                compareBy<RecipeRecord> { it.consecutiveFailures }
                    .thenByDescending { it.lastSuccessAtMs }
                    .thenByDescending { it.successCount },
            )
            .firstOrNull()
            ?.id
    }

    fun networkCount(): Int = synchronized(lock) { networks.size }

    private fun isBadRec(rec: RecipeRecord, now: Long): Boolean {
        if (rec.consecutiveFailures < failuresToMarkBad) return false
        return (now - rec.lastFailureAtMs) < badDecayMs
    }

    private fun enforceBoundLocked() {
        while (networks.size > maxNetworks) {
            val oldestKey = networks.values.minByOrNull { it.updatedAtMs }?.key ?: break
            networks.remove(oldestKey)
        }
    }

    private fun loadLocked() {
        if (!storageFile.isFile) return
        val raw = runCatching { storageFile.readText(Charsets.UTF_8) }.getOrNull() ?: return
        val parsed = runCatching { MiniJson.parseObject(raw) }.getOrNull() ?: return
        val arr = parsed["networks"] as? List<*> ?: return
        for (item in arr) {
            val obj = item as? Map<*, *> ?: continue
            val key = obj["key"] as? String ?: continue
            val updatedAt = (obj["updatedAtMs"] as? Number)?.toLong() ?: 0L
            val entry = NetworkEntry(key, updatedAt)
            val recList = obj["recipes"] as? List<*> ?: emptyList<Any>()
            for (rItem in recList) {
                val rObj = rItem as? Map<*, *> ?: continue
                val id = rObj["id"] as? String ?: continue
                entry.recipes[id] = RecipeRecord(
                    id = id,
                    successCount = (rObj["successCount"] as? Number)?.toInt() ?: 0,
                    consecutiveFailures = (rObj["consecutiveFailures"] as? Number)?.toInt() ?: 0,
                    lastSuccessAtMs = (rObj["lastSuccessAtMs"] as? Number)?.toLong() ?: 0L,
                    lastFailureAtMs = (rObj["lastFailureAtMs"] as? Number)?.toLong() ?: 0L,
                )
            }
            networks[key] = entry
        }
        enforceBoundLocked()
    }

    private fun saveLocked() {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val json = buildJson()
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(json, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun buildJson(): String = buildString {
        append("{\"version\":1,\"networks\":[")
        networks.values.forEachIndexed { nIdx, entry ->
            if (nIdx > 0) append(',')
            append("{\"key\":\"")
            append(MiniJson.escape(entry.key))
            append("\",\"updatedAtMs\":")
            append(entry.updatedAtMs)
            append(",\"recipes\":[")
            entry.recipes.values.forEachIndexed { rIdx, rec ->
                if (rIdx > 0) append(',')
                append("{\"id\":\"")
                append(MiniJson.escape(rec.id))
                append("\",\"successCount\":")
                append(rec.successCount)
                append(",\"consecutiveFailures\":")
                append(rec.consecutiveFailures)
                append(",\"lastSuccessAtMs\":")
                append(rec.lastSuccessAtMs)
                append(",\"lastFailureAtMs\":")
                append(rec.lastFailureAtMs)
                append('}')
            }
            append("]}")
        }
        append("]}")
    }

    companion object {
        const val FILE_NAME = "direct_shape_memory.json"
        const val MAX_NETWORKS = 30
        const val FAILURES_TO_MARK_BAD = 2
        const val BAD_DECAY_MS = 24L * 60L * 60L * 1000L

        fun buildNetworkKey(transport: String, carrierOrSsid: String?): String {
            val cleanTransport = transport.trim().lowercase().ifEmpty { "other" }
            val rawId = carrierOrSsid?.trim().orEmpty()
            if (cleanTransport == "wifi") {
                if (rawId.isEmpty() || rawId.equals("<unknown ssid>", ignoreCase = true)) {
                    return "wifi:unknown"
                }
                return "wifi:${sha256Hex12(rawId)}"
            }
            val safeCarrier = rawId.lowercase()
                .replace(Regex("[^a-z0-9_]+"), "_")
                .trim('_')
                .take(24)
            return if (safeCarrier.isEmpty()) cleanTransport else "$cleanTransport:$safeCarrier"
        }

        private fun sha256Hex12(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            return digest.take(6).joinToString("") { "%02x".format(it) }
        }
    }
}

private object MiniJson {
    fun escape(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
    }

    fun parseObject(input: String): Map<String, Any?> {
        val parser = Parser(input)
        val result = parser.readObject()
        parser.skipWs()
        require(parser.atEnd()) { "Trailing characters in JSON" }
        return result
    }

    private class Parser(private val s: String) {
        private var pos = 0

        fun atEnd(): Boolean = pos >= s.length

        fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun readValue(): Any? {
            skipWs()
            if (pos >= s.length) error("Unexpected EOF")
            return when (val c = s[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f' -> readBoolean()
                'n' -> readNull()
                '-', in '0'..'9' -> readNumber()
                else -> error("Unexpected char: $c")
            }
        }

        fun readObject(): Map<String, Any?> {
            skipWs()
            expect('{')
            val map = linkedMapOf<String, Any?>()
            skipWs()
            if (peek('}')) {
                pos++
                return map
            }
            while (true) {
                skipWs()
                val key = readString()
                skipWs()
                expect(':')
                map[key] = readValue()
                skipWs()
                if (peek(',')) {
                    pos++
                } else {
                    expect('}')
                    break
                }
            }
            return map
        }

        private fun readArray(): List<Any?> {
            expect('[')
            val list = mutableListOf<Any?>()
            skipWs()
            if (peek(']')) {
                pos++
                return list
            }
            while (true) {
                list += readValue()
                skipWs()
                if (peek(',')) {
                    pos++
                } else {
                    expect(']')
                    break
                }
            }
            return list
        }

        private fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    if (pos >= s.length) error("Unterminated escape")
                    when (val esc = s[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            val hex = s.substring(pos, pos + 4)
                            pos += 4
                            sb.append(hex.toInt(16).toChar())
                        }
                        else -> error("Unknown escape: $esc")
                    }
                } else {
                    sb.append(c)
                }
            }
            error("Unterminated string")
        }

        private fun readNumber(): Long {
            val start = pos
            if (s[pos] == '-') pos++
            while (pos < s.length && s[pos].isDigit()) pos++
            return s.substring(start, pos).toLong()
        }

        private fun readBoolean(): Boolean = if (s.startsWith("true", pos)) {
            pos += 4
            true
        } else if (s.startsWith("false", pos)) {
            pos += 5
            false
        } else {
            error("Invalid boolean")
        }

        private fun readNull(): Any? {
            if (s.startsWith("null", pos)) {
                pos += 4
                return null
            }
            error("Invalid null")
        }

        private fun peek(c: Char): Boolean = pos < s.length && s[pos] == c

        private fun expect(c: Char) {
            if (pos >= s.length || s[pos] != c) error("Expected $c at $pos")
            pos++
        }
    }
}
