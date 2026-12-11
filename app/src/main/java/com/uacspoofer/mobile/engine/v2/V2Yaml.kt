package com.uacspoofer.mobile.engine.v2

/**
 * A small YAML reader for Clash / mihomo subscription files: block maps and sequences, flow maps
 * and lists (`{a: 1, b: [x, y]}`, also spread over several lines), quoted and plain scalars,
 * comments, and `|` / `>` block scalars. Anchors, tags and multi-document streams are not
 * needed for proxy lists and are read as plain text. Values come back as [Map] (insertion
 * ordered), [List], [String], [Long], [Double], [Boolean] or null.
 */
internal object V2Yaml {
    fun parse(text: String): Any? {
        val lines = logicalLines(text)
        if (lines.isEmpty()) return null
        val reader = Reader(lines)
        return reader.block(lines.first().indent)
    }

    private class Line(val indent: Int, val text: String)

    /** Non-empty lines without comments; a flow collection spread over lines is joined into one. */
    private fun logicalLines(text: String): List<Line> {
        val out = ArrayList<Line>()
        val raw = text.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "  ").split('\n')
        var i = 0
        while (i < raw.size) {
            val line = raw[i]
            if (line.trim() == "---" || line.trim() == "...") { i++; continue }
            var body = stripComment(line)
            if (body.isBlank()) { i++; continue }
            val indent = body.length - body.trimStart().length
            // Join a flow collection that does not close on this line.
            var depth = flowDepth(body)
            while (depth > 0 && i + 1 < raw.size) {
                i++
                val next = stripComment(raw[i]).trim()
                body += " $next"
                depth = flowDepth(body)
            }
            // Block scalar: collect the more-indented lines verbatim.
            val trimmed = body.trimEnd()
            val blockHead = BLOCK_SCALAR.find(trimmed)
            if (blockHead != null) {
                val folded = blockHead.groupValues[2] == ">"
                val head = blockHead.groupValues[1]
                val parts = ArrayList<String>()
                var minIndent = -1
                while (i + 1 < raw.size) {
                    val next = raw[i + 1]
                    if (next.isBlank()) { parts.add(""); i++; continue }
                    val ni = next.length - next.trimStart().length
                    if (ni <= indent) break
                    if (minIndent < 0) minIndent = ni
                    parts.add(next.drop(minOf(ni, minIndent)))
                    i++
                }
                val value = parts.dropLastWhile { it.isEmpty() }.joinToString(if (folded) " " else "\n")
                out.add(Line(indent, head.trimStart() + " " + quote(value)))
                i++
                continue
            }
            out.add(Line(indent, body.trim()))
            i++
        }
        return out
    }

    private val BLOCK_SCALAR = Regex("^(.*:)\\s+([|>])[-+]?$")

    private fun quote(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun stripComment(line: String): String {
        var inS = false
        var inD = false
        for (idx in line.indices) {
            val c = line[idx]
            when {
                c == '\'' && !inD -> inS = !inS
                c == '"' && !inS && (idx == 0 || line[idx - 1] != '\\') -> inD = !inD
                c == '#' && !inS && !inD && (idx == 0 || line[idx - 1] == ' ') -> return line.substring(0, idx).trimEnd()
            }
        }
        return line.trimEnd()
    }

    private fun flowDepth(s: String): Int {
        var depth = 0
        var inS = false
        var inD = false
        for (idx in s.indices) {
            val c = s[idx]
            when {
                c == '\'' && !inD -> inS = !inS
                c == '"' && !inS && (idx == 0 || s[idx - 1] != '\\') -> inD = !inD
                inS || inD -> Unit
                c == '{' || c == '[' -> depth++
                c == '}' || c == ']' -> depth--
            }
        }
        return depth
    }

    private class Reader(val lines: List<Line>) {
        var pos = 0

        fun block(indent: Int): Any? {
            if (pos >= lines.size) return null
            val first = lines[pos]
            return if (first.text == "-" || first.text.startsWith("- ")) sequence(first.indent) else mapping(first.indent)
        }

        fun sequence(indent: Int): List<Any?> {
            val list = ArrayList<Any?>()
            while (pos < lines.size) {
                val line = lines[pos]
                if (line.indent != indent || !(line.text == "-" || line.text.startsWith("- "))) break
                val rest = line.text.removePrefix("-").trim()
                pos++
                when {
                    rest.isEmpty() -> list.add(if (pos < lines.size && lines[pos].indent > indent) block(lines[pos].indent) else null)
                    isMapEntry(rest) -> {
                        // A map whose first entry sits on the dash line; the rest is indented to it.
                        val childIndent = indent + (line.text.length - rest.length)
                        val map = LinkedHashMap<String, Any?>()
                        entry(rest, childIndent, map)
                        while (pos < lines.size && lines[pos].indent == childIndent && !lines[pos].text.startsWith("- ") && lines[pos].text != "-") {
                            val l = lines[pos]
                            pos++
                            entry(l.text, childIndent, map)
                        }
                        list.add(map)
                    }
                    else -> list.add(scalarOrFlow(rest))
                }
            }
            return list
        }

        fun mapping(indent: Int): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            while (pos < lines.size) {
                val line = lines[pos]
                if (line.indent != indent) break
                if (line.text == "-" || line.text.startsWith("- ")) break
                if (!isMapEntry(line.text)) { pos++; continue }
                pos++
                entry(line.text, indent, map)
            }
            return map
        }

        /** "key: value" or "key:" with a nested block (deeper, or a sequence at the same indent). */
        fun entry(text: String, indent: Int, into: MutableMap<String, Any?>) {
            val colon = keyColon(text)
            val key = unquote(text.substring(0, colon).trim())
            val rest = text.substring(colon + 1).trim()
            if (rest.isNotEmpty()) {
                into[key] = scalarOrFlow(rest)
                return
            }
            val next = lines.getOrNull(pos)
            into[key] = when {
                next == null -> null
                next.indent > indent -> block(next.indent)
                next.indent == indent && (next.text == "-" || next.text.startsWith("- ")) -> sequence(indent)
                else -> null
            }
        }
    }

    internal fun isMapEntry(text: String): Boolean {
        if (text.startsWith("{") || text.startsWith("[")) return false
        return keyColon(text) >= 0
    }

    /** Index of the colon that ends a map key (followed by a space or the end), outside quotes; -1 if none. */
    internal fun keyColon(text: String): Int {
        var inS = false
        var inD = false
        for (idx in text.indices) {
            val c = text[idx]
            when {
                c == '\'' && !inD -> inS = !inS
                c == '"' && !inS && (idx == 0 || text[idx - 1] != '\\') -> inD = !inD
                inS || inD -> Unit
                c == '{' || c == '[' -> return -1
                c == ':' && (idx + 1 == text.length || text[idx + 1] == ' ') -> return idx
            }
        }
        return -1
    }

    internal fun scalarOrFlow(text: String): Any? {
        val t = text.trim()
        if (t.startsWith("{") || t.startsWith("[")) {
            val p = Flow(t)
            return p.value()
        }
        return scalar(t)
    }

    internal fun scalar(t: String): Any? {
        if (t.length >= 2 && t.startsWith("\"") && t.endsWith("\"")) return unescape(t.substring(1, t.length - 1))
        if (t.length >= 2 && t.startsWith("'") && t.endsWith("'")) return t.substring(1, t.length - 1).replace("''", "'")
        // Anchors / aliases / tags are kept as text without their marker.
        val s = t.removePrefix("!!str ").trim()
        return when (s) {
            "", "~", "null", "Null", "NULL" -> null
            "true", "True", "TRUE" -> true
            "false", "False", "FALSE" -> false
            else -> when {
                INT.matches(s) && (s == "0" || !s.removePrefix("-").startsWith("0")) -> s.toLongOrNull() ?: s
                FLOAT.matches(s) -> s.toDoubleOrNull() ?: s
                else -> s
            }
        }
    }

    private val INT = Regex("-?\\d{1,18}")
    private val FLOAT = Regex("-?\\d+\\.\\d+")

    private fun unquote(s: String): String = scalar(s)?.toString() ?: ""

    private fun unescape(s: String): String {
        if (!s.contains('\\')) return s
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n' -> sb.append('\n')
                    't' -> sb.append('\t')
                    'r' -> sb.append('\r')
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'u' -> if (i + 5 < s.length) {
                        s.substring(i + 2, i + 6).toIntOrNull(16)?.let { sb.append(it.toChar()) }
                        i += 4
                    }
                    else -> sb.append('\\').append(n)
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    /** Flow collections: `{k: v, k2: [a, b]}` and `[a, {b: c}]`. */
    private class Flow(val s: String) {
        var i = 0

        fun value(): Any? {
            ws()
            if (i >= s.length) return null
            return when (s[i]) {
                '{' -> map()
                '[' -> list()
                else -> scalar(token(stopAtColon = false))
            }
        }

        fun map(): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            i++ // {
            while (true) {
                ws()
                if (i >= s.length) break
                if (s[i] == '}') { i++; break }
                if (s[i] == ',') { i++; continue }
                val key = scalar(token(stopAtColon = true))?.toString().orEmpty()
                ws()
                var v: Any? = null
                if (i < s.length && s[i] == ':') {
                    i++
                    ws()
                    v = if (i < s.length && (s[i] == '{' || s[i] == '[')) value() else if (i < s.length && (s[i] == ',' || s[i] == '}')) null else scalar(token(stopAtColon = false))
                }
                out[key] = v
            }
            return out
        }

        fun list(): List<Any?> {
            val out = ArrayList<Any?>()
            i++ // [
            while (true) {
                ws()
                if (i >= s.length) break
                if (s[i] == ']') { i++; break }
                if (s[i] == ',') { i++; continue }
                out.add(value())
            }
            return out
        }

        fun ws() { while (i < s.length && s[i] == ' ') i++ }

        /** A scalar up to `,` `}` `]` (and `: ` for keys), keeping quotes for [scalar]. */
        fun token(stopAtColon: Boolean): String {
            ws()
            if (i < s.length && (s[i] == '"' || s[i] == '\'')) {
                val q = s[i]
                val start = i
                i++
                while (i < s.length) {
                    if (s[i] == '\\' && q == '"') { i += 2; continue }
                    if (s[i] == q) {
                        if (q == '\'' && i + 1 < s.length && s[i + 1] == '\'') { i += 2; continue }
                        i++
                        break
                    }
                    i++
                }
                return s.substring(start, minOf(i, s.length))
            }
            val start = i
            while (i < s.length) {
                val c = s[i]
                if (c == ',' || c == '}' || c == ']') break
                if (stopAtColon && c == ':' && (i + 1 >= s.length || s[i + 1] == ' ' || s[i + 1] == ',' || s[i + 1] == '}')) break
                i++
            }
            return s.substring(start, i).trim()
        }
    }
}
