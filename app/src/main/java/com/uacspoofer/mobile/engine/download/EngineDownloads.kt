package com.uacspoofer.mobile.engine.download

import android.content.Context
import android.net.ConnectivityManager
import com.uacspoofer.mobile.BuildConfig
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.addon.AddonHosting
import com.uacspoofer.mobile.engine.addon.EngineAddon
import com.uacspoofer.mobile.engine.addon.EngineAddons
import com.uacspoofer.mobile.engine.addon.NativeBins
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** What the user agreed to about downloading engines on mobile data, and the Auto setting. */
object EngineDownloadPrefs {
    private const val PREFS = "engine_downloads"
    private const val KEY_METERED_ALWAYS = "metered_always"
    private const val KEY_AUTO_DOWNLOAD = "auto_download"

    /** Yes for this app session only (forgotten when the process ends). */
    @Volatile var meteredThisSession: Boolean = false

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun meteredAlways(context: Context): Boolean = prefs(context).getBoolean(KEY_METERED_ALWAYS, false)

    fun setMeteredAlways(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_METERED_ALWAYS, value).apply()
    }

    fun meteredAllowed(context: Context): Boolean = meteredThisSession || meteredAlways(context)

    /** Auto may download engines it wants to try (off by default: Auto skips engines not on the phone). */
    fun autoDownload(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_DOWNLOAD, false)

    fun setAutoDownload(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_DOWNLOAD, value).apply()
    }
}

/**
 * In-app engine downloads: the signed manifest, the download queue, consent on mobile data, and
 * what the screens show. Files go to `noBackupFilesDir/engines/<abi>/`; every file is checked
 * against the verified manifest (size + SHA-256) before it is recorded, and again before every
 * start (in the engine host). No install screen, no "unknown apps" permission.
 *
 * One download at a time on a single background worker; progress is published only when the
 * percentage changes; nothing polls.
 */
object EngineDownloads {
    sealed interface Op {
        data object Waiting : Op
        data class Downloading(val bytes: Long, val total: Long) : Op {
            val percent: Int get() = if (total > 0) ((bytes * 100) / total).toInt().coerceIn(0, 100) else 0
        }
        data object Installing : Op
        data class Failed(val reason: EngineDownloadException.Reason, val detail: String? = null) : Op
    }

    sealed interface ManifestState {
        data object Unknown : ManifestState
        data object Loading : ManifestState
        data class Ready(val manifest: EngineManifest) : ManifestState
        data class Error(val reason: EngineDownloadException.Reason) : ManifestState
    }

    /** Asked of the user before downloading on mobile data. */
    data class ConsentRequest(val ids: List<String>, val totalBytes: Long, val connectAfter: Boolean)

    private val signature: ManifestSignature by lazy { ManifestSignature.fromBase64(BuildConfig.ENGINES_PUBKEY) }

    /** False when the build carries no manifest key: in-app downloads are off (add-on APKs still work). */
    val enabled: Boolean get() = signature.enabled

    private val _ops = MutableStateFlow<Map<String, Op>>(emptyMap())
    val ops: StateFlow<Map<String, Op>> = _ops.asStateFlow()

    private val _changes = MutableStateFlow(0)
    /** Bumped when a library is installed or removed. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private val _manifest = MutableStateFlow<ManifestState>(ManifestState.Unknown)
    val manifest: StateFlow<ManifestState> = _manifest.asStateFlow()

    private val _consent = MutableStateFlow<ConsentRequest?>(null)
    val consent: StateFlow<ConsentRequest?> = _consent.asStateFlow()

    private val _connect = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Fires when downloads that were started by picking or connecting an engine all finished. */
    val connectRequests: SharedFlow<Unit> = _connect.asSharedFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val queue = Dispatchers.IO.limitedParallelism(1)

    private val cancelled: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    @Volatile private var storeRef: EngineLibraryStore? = null

    fun store(context: Context): EngineLibraryStore {
        storeRef?.let { return it }
        synchronized(this) {
            storeRef?.let { return it }
            val app = context.applicationContext ?: context
            val s = EngineLibraryStore(File(app.noBackupFilesDir, EngineLibraryStore.DIR), EngineAddons.abi(app)) { EngineStoreKey.dataKey(app) }
            storeRef = s
            return s
        }
    }

    private fun source(context: Context) = EngineManifestSource(OkHttpFetcher { http }, signature, store(context))

    /**
     * In-app engines come from GitHub only (release assets under the `engines` tag), never from a
     * Cloudflare Worker or a user-typed mirror. The files are verified by size, SHA-256 and the
     * signed manifest, so any GitHub copy is safe to use.
     */
    private val ENGINE_FOLDERS: List<String> = listOf(
        "https://github.com/${AddonHosting.REPO}/releases/download/engines/",
        "https://github.com/aboutsg99-png/assets-cache/releases/download/engines/",
    )

    @Suppress("UNUSED_PARAMETER")
    private fun folders(context: Context): List<String> = ENGINE_FOLDERS

    /** The verified cached manifest and the file stamp it was read at (screens ask for it often). */
    @Volatile private var cachedManifest: Pair<Long, EngineManifest?>? = null

    /** The manifest known now (fetched this session or the verified cache); no network. */
    fun known(context: Context): EngineManifest? {
        (_manifest.value as? ManifestState.Ready)?.manifest?.let { return it }
        if (!enabled) return null
        // Reading and verifying the cached pair costs file reads and an Ed25519 check: do it once
        // per change of the file, not on every status call from a screen.
        val file = File(store(context).root, EngineManifest.FILE)
        val stamp = file.lastModified() * 31 + file.length()
        cachedManifest?.let { (s, m) -> if (s == stamp) return m }
        val m = runCatching { source(context).cached() }.getOrNull()
        cachedManifest = stamp to m
        return m
    }

    /** Fetches the manifest (blocking). Null when downloads are off or no manifest is available. */
    fun loadManifest(context: Context): EngineManifest? {
        if (!enabled) {
            _manifest.value = ManifestState.Error(EngineDownloadException.Reason.DISABLED)
            return null
        }
        _manifest.value = ManifestState.Loading
        return try {
            source(context).load(folders(context)).also { _manifest.value = ManifestState.Ready(it) }
        } catch (e: EngineDownloadException) {
            AppLogRepository.warning(LogSource.SERVICE, "[ENGINE] manifest: ${e.message}")
            _manifest.value = ManifestState.Error(e.reason)
            null
        }
    }

    fun refreshManifest(context: Context) {
        val app = context.applicationContext
        if (_manifest.value == ManifestState.Loading) return
        scope.launch { loadManifest(app) }
    }

    fun entryFor(context: Context, addon: EngineAddon): EngineManifest.Entry? =
        known(context)?.entry(addon.id, store(context).abi)

    /** Whether [addon] can come from an in-app download (as far as the known manifest says). */
    fun downloadable(context: Context, addon: EngineAddon): Boolean {
        if (!enabled || !addon.inApp) return false
        val m = known(context) ?: return true // not fetched yet: worth asking the mirrors
        return m.entry(addon.id, store(context).abi) != null
    }

    fun status(context: Context, addon: EngineAddon): EngineLibraryStore.Status =
        store(context).status(addon.id, entryFor(context, addon))

    fun isMetered(context: Context): Boolean = runCatching {
        context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: false
    }.getOrDefault(false)

    /**
     * Downloads [addons] (the ones not on the phone, or with an update when [includeUpdates]) in
     * the background. On mobile data without the user's yes, asks first ([consent]) and waits.
     * [connectAfter]: when all of them finish, [connectRequests] fires so the app connects.
     */
    fun request(context: Context, addons: List<EngineAddon>, connectAfter: Boolean, includeUpdates: Boolean = false) {
        val app = context.applicationContext
        if (!enabled) return
        scope.launch {
            val m = known(app) ?: loadManifest(app)
            val abi = store(app).abi
            val wanted = addons.filter { a ->
                a.inApp && m != null && m.entry(a.id, abi) != null && when (store(app).status(a.id, m.entry(a.id, abi))) {
                    EngineLibraryStore.Status.NOT_DOWNLOADED, EngineLibraryStore.Status.BROKEN -> !NativeBins.isAvailable(app, a) || includeUpdates
                    EngineLibraryStore.Status.UPDATE_AVAILABLE -> includeUpdates
                    EngineLibraryStore.Status.READY -> false
                }
            }
            if (wanted.isEmpty()) {
                addons.firstOrNull()?.let { a ->
                    if (m == null) set(a.id, Op.Failed((_manifest.value as? ManifestState.Error)?.reason ?: EngineDownloadException.Reason.NO_MANIFEST))
                    else if (m.entry(a.id, abi) == null && !NativeBins.isAvailable(app, a)) set(a.id, Op.Failed(EngineDownloadException.Reason.NOT_IN_MANIFEST))
                }
                if (connectAfter && addons.all { NativeBins.isAvailable(app, it) }) _connect.tryEmit(Unit)
                return@launch
            }
            if (isMetered(app) && !EngineDownloadPrefs.meteredAllowed(app)) {
                val total = wanted.sumOf { m!!.entry(it.id, abi)!!.size }
                _consent.value = ConsentRequest(wanted.map { it.id }, total, connectAfter)
                return@launch
            }
            enqueue(app, wanted.map { it.id }, connectAfter)
        }
    }

    /** The user's answer to [consent]. [always]: remember it (Settings can turn it off again). */
    fun answerConsent(context: Context, allow: Boolean, always: Boolean) {
        val req = _consent.value ?: return
        _consent.value = null
        if (!allow) return
        EngineDownloadPrefs.meteredThisSession = true
        if (always) EngineDownloadPrefs.setMeteredAlways(context, true)
        enqueue(context.applicationContext, req.ids, req.connectAfter)
    }

    /** Update one downloaded engine to the manifest's build. */
    fun update(context: Context, addon: EngineAddon) = request(context, listOf(addon), connectAfter = false, includeUpdates = true)

    fun cancel(id: String) {
        cancelled += id
        set(id, null)
    }

    fun delete(context: Context, addon: EngineAddon) {
        val app = context.applicationContext
        cancel(addon.id)
        scope.launch {
            store(app).delete(addon.id)
            _changes.update { it + 1 }
        }
    }

    /** A library failed its check at start: remove it so it is never loaded. */
    fun markBroken(context: Context, libName: String) {
        runCatching { store(context).forgetBroken(libName) }
        _changes.update { it + 1 }
    }

    private fun set(id: String, op: Op?) {
        _ops.update { if (op == null) it - id else it + (id to op) }
    }

    private fun enqueue(app: Context, ids: List<String>, connectAfter: Boolean) {
        val fresh = ids.filter { _ops.value[it].let { op -> op == null || op is Op.Failed } }
        if (fresh.isEmpty()) return
        fresh.forEach {
            cancelled -= it
            set(it, Op.Waiting)
        }
        scope.launch(queue) {
            var allOk = true
            for (id in fresh) {
                if (id in cancelled) {
                    allOk = false
                    continue
                }
                if (!downloadOne(app, id)) allOk = false
            }
            if (connectAfter && allOk) _connect.tryEmit(Unit)
        }
    }

    /** Download, verify and install one engine. Never throws; the result lands in [ops]. */
    private fun downloadOne(app: Context, id: String): Boolean {
        val abi = store(app).abi
        val entry = (known(app) ?: loadManifest(app))?.entry(id, abi)
        if (entry == null) {
            set(id, Op.Failed(EngineDownloadException.Reason.NOT_IN_MANIFEST))
            return false
        }
        val urls = fileUrls(app, entry)
        if (urls.isEmpty()) {
            set(id, Op.Failed(EngineDownloadException.Reason.ALL_MIRRORS_FAILED, "no https URL"))
            return false
        }
        AppLogRepository.info(LogSource.SERVICE, "[ENGINE] $id/$abi ${entry.version}: ${urls.size} mirrors")
        var lastPct = -1
        set(id, Op.Downloading(0, entry.size))
        return try {
            val file = ResumableDownloader(OkHttpFetcher { http }).download(
                urls = urls,
                dest = store(app).downloadTarget(entry),
                expectedSize = entry.size,
                expectedSha256 = entry.sha256,
                onProgress = { got, total ->
                    val pct = if (total > 0) ((got * 100) / total).toInt() else 0
                    if (pct != lastPct) {
                        lastPct = pct
                        set(id, Op.Downloading(got, total))
                    }
                },
                cancelled = { id in cancelled },
            )
            set(id, Op.Installing)
            store(app).install(entry, file)
            set(id, null)
            _changes.update { it + 1 }
            AppLogRepository.info(LogSource.SERVICE, "[ENGINE] $id ${entry.version} installed")
            true
        } catch (e: EngineDownloadException) {
            if (e.reason == EngineDownloadException.Reason.CANCELLED) set(id, null)
            else {
                AppLogRepository.error(LogSource.SERVICE, "[ENGINE] $id: ${e.message}")
                set(id, Op.Failed(e.reason, e.detail))
            }
            false
        } catch (e: Throwable) {
            AppLogRepository.error(LogSource.SERVICE, "[ENGINE] $id: ${e.message}")
            set(id, Op.Failed(EngineDownloadException.Reason.STORAGE, e.message))
            false
        }
    }

    /** The manifest entry's own GitHub URLs, then each GitHub folder. No Worker, no other hosts. */
    private fun fileUrls(context: Context, entry: EngineManifest.Entry): List<String> {
        val fromBases = folders(context).map { it + entry.file }
        return (entry.urls.filter(::isGitHub) + fromBases).filter(EngineManifest::isHttps).distinct()
    }

    private fun isGitHub(url: String): Boolean {
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull() ?: return false
        return host == "github.com" || host.endsWith(".githubusercontent.com")
    }

    // ---- connecting and Auto --------------------------------------------------------------------

    /**
     * Called when the user taps connect. When the chosen engine (not Auto) needs an engine that is
     * not on the phone but can be downloaded, starts that download (asking on mobile data) and
     * returns true: the app connects by itself when it is done ([connectRequests]).
     */
    fun interceptConnect(context: Context, mode: EngineMode?): Boolean {
        if (!enabled || mode == null) return false
        val app = context.applicationContext
        val missing = EngineAddons.forMode(mode).filter { !NativeBins.isAvailable(app, it) }
        if (missing.isEmpty() || missing.any { !downloadable(app, it) }) return false
        request(app, missing, connectAfter = true)
        return true
    }

    /**
     * Auto with "allow auto-download" on: fetch the engines of [modes] that are not on the phone,
     * in the background (on mobile data only with the user's standing yes). Auto still tries only
     * what is on the phone at that moment; the downloaded ones join the next attempts.
     */
    fun prefetchForAuto(context: Context, modes: Collection<EngineMode>) {
        val app = context.applicationContext
        if (!enabled || !EngineDownloadPrefs.autoDownload(app)) return
        if (isMetered(app) && !EngineDownloadPrefs.meteredAllowed(app)) return
        val missing = modes.flatMap { EngineAddons.forMode(it) }.distinct()
            .filter { it.inApp && !NativeBins.isAvailable(app, it) && _ops.value[it.id] == null }
        if (missing.isNotEmpty()) request(app, missing, connectAfter = false)
    }
}
