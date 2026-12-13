package com.uacspoofer.mobile.engine.v2

import android.content.Context
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.addon.NativeBins
import com.uacspoofer.mobile.engine.chain.CoreInputStore
import com.uacspoofer.mobile.engine.chain.InnerAttempt
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The V2 engine's public face: the user's configs (stored encrypted in [CoreInputStore] under
 * [EngineMode.V2]), its settings, which cores this phone has, and what the Servers screen can ask
 * ([supports], [canRun], [parse], [importText], [select]). Running is [V2Runner]; tests are [V2Tester].
 */
object V2Engine {
    val MODE: EngineMode get() = EngineMode.V2

    // ---- configs ----------------------------------------------------------------------------

    fun nodes(context: Context): List<V2Node> = V2Profiles.nodes(CoreInputStore.get(context).of(MODE).items)

    fun settings(context: Context): V2Settings = V2Settings.from(CoreInputStore.get(context).of(MODE).fields)

    fun saveSettings(context: Context, settings: V2Settings) {
        val store = CoreInputStore.get(context)
        settings.toFields().forEach { (k, v) -> store.setField(MODE, k, v) }
    }

    fun update(context: Context, change: (V2Settings) -> V2Settings) = saveSettings(context, change(settings(context)))

    /** Every config in [text] (links, subscription body, Clash YAML, sing-box JSON, WireGuard .conf). */
    fun parse(text: String, fileName: String? = null): V2Profiles.Import = V2Profiles.parseImport(text, fileName)

    /** Adds what [text] holds to the V2 list; returns (new entries, the import's note). */
    fun importText(context: Context, text: String, fileName: String? = null): Pair<Int, String?> {
        val result = parse(text, fileName)
        val added = CoreInputStore.get(context).add(MODE, result.entries)
        return added to result.note
    }

    /** The config the next connect tries first (and turns auto-select off). */
    fun select(context: Context, id: String) = update(context) { it.copy(selectedId = id, autoSelect = false) }

    /** Whether some core of this engine reads [link] (add-ons not checked). For the Servers screen. */
    fun supports(link: String): Boolean = V2Links.parse(link)?.let { V2Cores.anyCore(it) != null } == true

    /** Whether [link] runs on this phone now: parsed, and its core's add-on installed. */
    fun canRun(context: Context, link: String): Boolean {
        val node = V2Links.parse(link) ?: return false
        return V2Cores.route(node, settings(context), caps(context)) != null
    }

    /** The core [node] needs that is not installed; null when it can run. */
    fun missingCore(context: Context, node: V2Node): V2Core? {
        val caps = caps(context)
        if (V2Cores.route(node, settings(context), caps) != null) return null
        if (!caps.box) return V2Core.BOX
        return V2Cores.anyCore(node)?.takeIf { !caps.has(it) }
    }

    /** True when [raw] is set but is not a DNS address the core reads. */
    fun dnsProblem(raw: String): Boolean = raw.isNotBlank() && V2Config.dnsServer(raw, "custom") == null

    // ---- cores ------------------------------------------------------------------------------

    @Volatile private var naiveCache: Pair<String, Boolean>? = null

    fun caps(context: Context): V2Caps {
        val box = NativeBins.resolve(context, V2Core.BOX.lib)
        return V2Caps(
            box = box != null,
            meta = NativeBins.find(context, V2Core.META.lib) != null,
            juicity = NativeBins.find(context, V2Core.JUICITY.lib) != null,
            naive = box != null && hasNaive(box),
        )
    }

    /**
     * Whether the installed sing-box was built with NaiveProxy: its `version` lists the build tags.
     * A downloaded in-app library cannot be exec'd (and is stored encrypted), so the tag found in
     * its plain bytes at install is used instead (Go records the build tags in the binary).
     */
    private fun hasNaive(binary: com.uacspoofer.mobile.engine.addon.EngineBinary): Boolean {
        val bin = binary.file
        val key = "${bin.absolutePath}:${bin.lastModified()}:${bin.length()}"
        naiveCache?.let { (k, v) -> if (k == key) return v }
        if (binary is com.uacspoofer.mobile.engine.addon.EngineBinary.Library) {
            // Stored encrypted: the build tags were read from the plain bytes at install.
            val found = runCatching { "with_naive_outbound" in binary.markers }.getOrDefault(false)
            naiveCache = key to found
            return found
        }
        val v = runCatching {
            val p = ProcessBuilder(com.uacspoofer.mobile.engine.tor.TorExec.argv(bin, listOf("version"))).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().use { it.readText() }
            p.waitFor(3, TimeUnit.SECONDS)
            runCatching { p.destroy() }
            "with_naive_outbound" in out
        }.getOrDefault(false)
        naiveCache = key to v
        return v
    }

    // ---- attempts ---------------------------------------------------------------------------

    /**
     * What a connect tries, in order: the auto-select group of every runnable config (when on),
     * then each config on its own (the selected one first), each under a stable key.
     */
    fun attempts(context: Context): List<InnerAttempt> {
        val s = settings(context)
        val caps = caps(context)
        val runnable = nodes(context).filter { V2Cores.route(it, s, caps) != null }
        if (runnable.isEmpty()) return emptyList()
        val order = V2Tester.ranked(runnable.map { it.id }).withIndex().associate { (i, id) -> id to i }
        val singles = runnable.sortedWith(compareByDescending<V2Node> { it.id == s.selectedId }.thenBy { order[it.id] ?: Int.MAX_VALUE }).map { InnerAttempt(key(it.id), "${it.label} · ${it.name}".take(80)) }
        return if (s.autoSelect && runnable.size > 1) listOf(InnerAttempt(AUTO_KEY, "auto-select · ${runnable.size} configs")) + singles else singles
    }

    fun key(id: String): String = "v2:$id"

    const val AUTO_KEY = "v2:auto"

    /** Nodes an attempt runs: all runnable ones for [AUTO_KEY], else the one it names. */
    fun nodesFor(context: Context, attemptKey: String): List<V2Node> {
        val s = settings(context)
        val caps = caps(context)
        val all = nodes(context).filter { V2Cores.route(it, s, caps) != null }
        return if (attemptKey == AUTO_KEY) all else all.filter { key(it.id) == attemptKey }
    }

    // ---- subscriptions ----------------------------------------------------------------------

    /** Fetches every subscription URL and adds what is new. Returns a Persian summary. */
    suspend fun updateSubscriptions(context: Context): String = withContext(Dispatchers.IO) {
        val urls = settings(context).subscriptions
        if (urls.isEmpty()) return@withContext "نشانی اشتراکی ذخیره نشده"
        val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        var added = 0
        var failed = 0
        urls.forEach { url ->
            runCatching {
                val req = Request.Builder().url(url).header("User-Agent", "clash.meta").build()
                client.newCall(req).execute().use { r ->
                    check(r.isSuccessful) { "HTTP ${r.code}" }
                    val body = r.body?.string().orEmpty().take(MAX_SUB_BYTES)
                    added += importText(context, body).first
                }
            }.onFailure { failed++ }
        }
        buildString {
            append("$added کانفیگ تازه")
            if (failed > 0) append(" · $failed اشتراک دریافت نشد")
        }
    }

    private const val MAX_SUB_BYTES = 4 * 1024 * 1024
}
