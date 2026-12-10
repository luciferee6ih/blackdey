package com.uacspoofer.mobile.engine.pow.sni

import android.content.Context
import android.content.SharedPreferences
import com.uacspoofer.mobile.engine.pow.PowNetworkScoreboard
import java.util.Locale

class SniLearning internal constructor(
    private val prefs: SharedPreferences,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private data class EntryKey(
        val netKey: String,
        val sni: String,
    )

    private data class Record(
        val netKey: String,
        val sni: String,
        val successes: Double,
        val failures: Double,
        val lastUpdatedMs: Long,
    )

    private val lock = Any()
    private var loaded = false
    private val records = LinkedHashMap<EntryKey, Record>()

    fun recordSuccess(netKey: String, sni: String) {
        recordOutcome(netKey, sni, success = true)
    }

    fun recordFailure(netKey: String, sni: String) {
        recordOutcome(netKey, sni, success = false)
    }

    fun recordProbeResult(netKey: String, result: SniProbeResult) {
        recordOutcome(netKey, result.sni, success = result.ok)
    }

    fun recordSuccessForCurrentNetwork(context: Context, sni: String) {
        recordSuccess(PowNetworkScoreboard.networkKey(context), sni)
    }

    fun recordFailureForCurrentNetwork(context: Context, sni: String) {
        recordFailure(PowNetworkScoreboard.networkKey(context), sni)
    }

    fun recordProbeResultForCurrentNetwork(context: Context, result: SniProbeResult) {
        recordProbeResult(PowNetworkScoreboard.networkKey(context), result)
    }

    fun statsForNetwork(netKey: String, nowMs: Long = clockMs()): List<SniStats> {
        val cleanNet = netKey.trim()
        if (cleanNet.isEmpty()) return emptyList()
        synchronized(lock) {
            ensureLoadedLocked()
            return records.values
                .asSequence()
                .filter { it.netKey == cleanNet }
                .map { rec ->
                    val (s, f) = SniRanker.decayCounts(
                        successes = rec.successes,
                        failures = rec.failures,
                        lastUpdatedMs = rec.lastUpdatedMs,
                        nowMs = nowMs,
                        halfLifeMs = HALF_LIFE_MS,
                    )
                    SniStats(
                        sni = rec.sni,
                        successes = s,
                        failures = f,
                        lastUpdatedMs = nowMs,
                    )
                }
                .toList()
        }
    }

    fun globalStats(excludeNetKey: String? = null, nowMs: Long = clockMs()): List<SniStats> {
        val excluded = excludeNetKey?.trim()?.takeIf { it.isNotEmpty() }
        synchronized(lock) {
            ensureLoadedLocked()
            val aggregated = HashMap<String, Pair<Double, Double>>()
            for (rec in records.values) {
                if (excluded != null && rec.netKey == excluded) continue
                val (s, f) = SniRanker.decayCounts(
                    successes = rec.successes,
                    failures = rec.failures,
                    lastUpdatedMs = rec.lastUpdatedMs,
                    nowMs = nowMs,
                    halfLifeMs = HALF_LIFE_MS,
                )
                val prev = aggregated[rec.sni]
                aggregated[rec.sni] = if (prev == null) {
                    s to f
                } else {
                    (prev.first + s) to (prev.second + f)
                }
            }
            return aggregated.entries.map { (sni, counts) ->
                SniStats(
                    sni = sni,
                    successes = counts.first,
                    failures = counts.second,
                    lastUpdatedMs = nowMs,
                )
            }
        }
    }

    fun rankForNetwork(
        netKey: String,
        candidates: List<String> = emptyList(),
        nowMs: Long = clockMs(),
    ): List<String> {
        val stats = statsForNetwork(netKey, nowMs)
        val ranked = SniRanker.rank(stats, nowMs = nowMs, halfLifeMs = HALF_LIFE_MS).map { it.sni }
        if (candidates.isEmpty()) return ranked
        val cleanCandidates = candidates.asSequence()
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .toSet()
        val ordered = LinkedHashSet<String>(cleanCandidates.size)
        for (sni in ranked) {
            if (sni in cleanCandidates) ordered.add(sni)
        }
        for (raw in candidates) {
            val clean = raw.trim().lowercase(Locale.US)
            if (clean.isNotEmpty()) ordered.add(clean)
        }
        return ordered.toList()
    }

    fun entryCount(): Int = synchronized(lock) {
        ensureLoadedLocked()
        records.size
    }

    fun clearAll() {
        synchronized(lock) {
            loaded = true
            records.clear()
            prefs.edit().remove(KEY_STATE).apply()
        }
    }

    private fun recordOutcome(netKey: String, sni: String, success: Boolean) {
        val cleanNet = netKey.trim()
        val cleanSni = sni.trim().lowercase(Locale.US)
        if (cleanNet.isEmpty() || !SmartSniCandidates.isValidHostname(cleanSni)) return
        val now = clockMs()
        synchronized(lock) {
            ensureLoadedLocked()
            val key = EntryKey(cleanNet, cleanSni)
            val existing = records[key]
            val (baseS, baseF) = if (existing == null) {
                0.0 to 0.0
            } else {
                SniRanker.decayCounts(
                    successes = existing.successes,
                    failures = existing.failures,
                    lastUpdatedMs = existing.lastUpdatedMs,
                    nowMs = now,
                    halfLifeMs = HALF_LIFE_MS,
                )
            }
            records[key] = Record(
                netKey = cleanNet,
                sni = cleanSni,
                successes = if (success) baseS + 1.0 else baseS,
                failures = if (success) baseF else baseF + 1.0,
                lastUpdatedMs = now,
            )
            enforceCapLocked()
            persistLocked()
        }
    }

    private fun enforceCapLocked() {
        if (records.size <= MAX_ENTRIES) return
        val keep = records.values
            .sortedWith(
                compareByDescending<Record> { it.lastUpdatedMs }
                    .thenBy { it.netKey }
                    .thenBy { it.sni },
            )
            .take(MAX_ENTRIES)
        records.clear()
        for (rec in keep) {
            records[EntryKey(rec.netKey, rec.sni)] = rec
        }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        records.clear()
        val raw = prefs.getString(KEY_STATE, null) ?: return
        val parsed = runCatching { decodeStateJson(raw) }.getOrNull() ?: return
        for (rec in parsed) {
            if (rec.netKey.isBlank() || !SmartSniCandidates.isValidHostname(rec.sni)) continue
            records[EntryKey(rec.netKey, rec.sni)] = rec
        }
        enforceCapLocked()
    }

    private fun persistLocked() {
        val encoded = encodeStateJson(records.values)
        prefs.edit().putString(KEY_STATE, encoded).apply()
    }

    companion object {
        const val MAX_ENTRIES = 200
        const val HALF_LIFE_MS = SniRanker.DEFAULT_HALF_LIFE_MS
        private const val PREFS = "uac_pow_sni_learning_v1"
        private const val KEY_STATE = "learning_json"
        private const val JSON_VERSION = 1

        @Volatile
        private var instance: SniLearning? = null

        fun get(context: Context): SniLearning = instance ?: synchronized(this) {
            instance ?: SniLearning(
                context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
            ).also { instance = it }
        }

        private fun encodeStateJson(items: Collection<Record>): String = buildString {
            append("{\"version\":")
            append(JSON_VERSION)
            append(",\"entries\":[")
            items.forEachIndexed { idx, rec ->
                if (idx > 0) append(',')
                append("{\"net\":")
                appendJsonString(rec.netKey)
                append(",\"sni\":")
                appendJsonString(rec.sni)
                append(",\"s\":")
                append(rec.successes)
                append(",\"f\":")
                append(rec.failures)
                append(",\"ts\":")
                append(rec.lastUpdatedMs)
                append('}')
            }
            append("]}")
        }

        private fun StringBuilder.appendJsonString(value: String) {
            append('"')
            for (ch in value) {
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch < ' ') {
                        append("\\u")
                        append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
                }
            }
            append('"')
        }

        private fun decodeStateJson(raw: String): List<Record> {
            val root = SimpleJsonParser(raw).parseValue() as? Map<*, *> ?: return emptyList()
            val entries = root["entries"] as? List<*> ?: return emptyList()
            val out = ArrayList<Record>(entries.size)
            for (item in entries) {
                val obj = item as? Map<*, *> ?: continue
                val net = (obj["net"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val sni = (obj["sni"] as? String)?.trim()?.lowercase(Locale.US)
                    ?.takeIf { it.isNotEmpty() } ?: continue
                val s = (obj["s"] as? Number)?.toDouble()?.coerceAtLeast(0.0) ?: 0.0
                val f = (obj["f"] as? Number)?.toDouble()?.coerceAtLeast(0.0) ?: 0.0
                val ts = (obj["ts"] as? Number)?.toLong() ?: 0L
                out.add(Record(netKey = net, sni = sni, successes = s, failures = f, lastUpdatedMs = ts))
            }
            return out
        }
    }

    private class SimpleJsonParser(private val src: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) error("Unexpected EOF")
            return when (val ch = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> error("Unexpected char '$ch' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> error("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> error("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) error("Unterminated escape")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) error("Short unicode escape")
                                val hex = src.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toInt(16).toChar())
                            }
                            else -> error("Invalid escape '\\$esc'")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            error("Unterminated string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek() == '-') pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLongOrNull() ?: token.toDouble()
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (!src.startsWith(literal, pos)) error("Expected $literal at $pos")
            pos += literal.length
            return value
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun peek(): Char {
            if (pos >= src.length) error("Unexpected EOF")
            return src[pos]
        }

        private fun expect(ch: Char) {
            if (pos >= src.length || src[pos] != ch) error("Expected '$ch' at $pos")
            pos++
        }
    }
}
