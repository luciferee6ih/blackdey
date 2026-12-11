package com.uacspoofer.mobile.ui.i18n

import android.content.Context
import androidx.compose.ui.unit.LayoutDirection
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * App language. Persian is the source text everywhere; when English is chosen, every visible string
 * passes through [tr], which looks it up in `assets/i18n/en.json` (exact strings, then templates with
 * changing parts such as counts and names). A string with no entry stays as it is.
 */
object I18n {
    @Volatile var english: Boolean = false
        private set

    private val exact = HashMap<String, String>()
    private val patterns = ArrayList<Pair<Regex, String>>()
    private val cache = ConcurrentHashMap<String, String>()
    @Volatile private var loaded = false

    val dir: LayoutDirection get() = if (english) LayoutDirection.Ltr else LayoutDirection.Rtl

    fun setEnglish(context: Context, value: Boolean) {
        if (value) load(context)
        if (english != value) cache.clear()
        english = value
    }

    @Synchronized
    private fun load(context: Context) {
        if (loaded) return
        // en.json is the generated table; smaller en-*.json files (one per area of the app, kept
        // separate so parallel work does not edit one huge line) add to it.
        val files = runCatching { context.applicationContext.assets.list("i18n")?.toList().orEmpty() }.getOrDefault(emptyList())
        val extra = files.filter { it.startsWith("en-") && it.endsWith(".json") }.sorted()
        // An area file is written for its own screens, so its patterns are tried before the
        // generated table's broader ones (and its exact strings replace the table's).
        val areaPatterns = ArrayList<Pair<Regex, String>>()
        val tablePatterns = ArrayList<Pair<Regex, String>>()
        (listOf("en.json") + extra).forEach { name ->
            runCatching {
                val text = context.applicationContext.assets.open("i18n/$name").use { String(it.readBytes(), Charsets.UTF_8) }
                val root = JSONObject(text)
                root.optJSONObject("exact")?.let { o -> o.keys().forEach { k -> exact[k] = o.getString(k) } }
                val into = if (name == "en.json") tablePatterns else areaPatterns
                root.optJSONArray("patterns")?.let { a ->
                    for (i in 0 until a.length()) {
                        val p = a.getJSONArray(i)
                        runCatching { into += Regex(p.getString(0), RegexOption.DOT_MATCHES_ALL) to p.getString(1) }
                    }
                }
            }
        }
        patterns += areaPatterns
        patterns += tablePatterns
        loaded = true
    }

    private fun hasPersian(s: String): Boolean = s.any { it in '\u0600'..'\u06FF' }

    /** The English text for a Persian [s] when English is on; [s] otherwise. */
    fun tr(s: String): String {
        if (!english || s.isEmpty() || !hasPersian(s)) return s
        cache[s]?.let { return it }
        val out = latinDigits(exact[s] ?: matchPattern(s) ?: translateLines(s) ?: s)
        if (cache.size < 4_000) cache[s] = out
        return out
    }

    private fun latinDigits(s: String): String = buildString(s.length) {
        s.forEach { c ->
            append(
                when (c) {
                    in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                    in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                    '\u060C' -> ','
                    '\u061B' -> ';'
                    '\u061F' -> '?'
                    '\u066B' -> '.'
                    else -> c
                },
            )
        }
    }

    private fun matchPattern(s: String): String? {
        for ((re, tpl) in patterns) {
            val m = re.matchEntire(s) ?: continue
            var out = tpl
            m.groupValues.drop(1).forEachIndexed { i, v -> out = out.replace("{$i}", tr(v)) }
            return out
        }
        return null
    }

    /** Text joined from several known lines (a footer built from two strings). */
    private fun translateLines(s: String): String? {
        if (!s.contains('\n')) return null
        val parts = s.split('\n')
        val tr = parts.map { p -> if (p.isBlank() || !hasPersian(p)) p else exact[p] ?: matchPattern(p) ?: return null }
        return tr.joinToString("\n")
    }
}

/** Shorthand for [I18n.tr]. */
fun tr(s: String): String = I18n.tr(s)
