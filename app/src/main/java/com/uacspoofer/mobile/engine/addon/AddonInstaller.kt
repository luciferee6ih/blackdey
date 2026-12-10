package com.uacspoofer.mobile.engine.addon

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** What the add-on screen shows for one add-on while it downloads and installs. */
sealed interface AddonOp {
    data class Downloading(val percent: Int?, val bytes: Long) : AddonOp
    data object Installing : AddonOp
    data object NeedsPermission : AddonOp
    data class Failed(val message: String) : AddonOp
}

/**
 * The user's own add-on mirror and Cloudflare Worker proxy. The built-in mirror list is
 * [AddonHosting.BASES]; these are tried after it.
 */
object AddonPrefs {
    /** First built-in mirror (kept for older callers; the full list is [AddonHosting.BASES]). */
    val DEFAULT_BASE_URL: String = AddonHosting.BASES.first()
    private const val PREFS = "engine_addons"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_WORKER = "worker_proxy"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The user's own mirror folder, or null. */
    fun userMirror(context: Context): String? =
        prefs(context).getString(KEY_BASE_URL, null)?.takeIf { it.isNotBlank() && it != DEFAULT_BASE_URL }

    /** What the mirror field shows: the user's mirror, else the first built-in one. */
    fun baseUrl(context: Context): String = userMirror(context) ?: DEFAULT_BASE_URL

    fun setBaseUrl(context: Context, url: String) {
        val clean = url.trim()
        prefs(context).edit()
            .apply { if (clean.isEmpty() || clean == DEFAULT_BASE_URL) remove(KEY_BASE_URL) else putString(KEY_BASE_URL, clean) }
            .apply()
    }

    /** The Cloudflare Worker proxy (`https://x.workers.dev/` or a template with `{url}`), or "". */
    fun workerProxy(context: Context): String =
        prefs(context).getString(KEY_WORKER, null)?.takeIf { it.isNotBlank() } ?: AddonHosting.DEFAULT_WORKER_PROXY

    fun setWorkerProxy(context: Context, url: String) {
        val clean = url.trim()
        prefs(context).edit().apply { if (clean.isEmpty()) remove(KEY_WORKER) else putString(KEY_WORKER, clean) }.apply()
    }

    fun urlFor(context: Context, addon: EngineAddon, abi: String = EngineAddons.abi(context)): String =
        AddonHosting.folder(baseUrl(context)) + EngineAddons.fileName(addon, abi)

    /** Only https downloads. */
    fun isAllowedUrl(url: String): Boolean {
        val u = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return false
        return u.scheme.equals("https", ignoreCase = true) && !u.host.isNullOrBlank()
    }
}

/** Downloads an add-on APK and hands it to Android's package installer (the user confirms). */
object AddonInstaller {
    private val _ops = MutableStateFlow<Map<String, AddonOp>>(emptyMap())
    val ops: StateFlow<Map<String, AddonOp>> = _ops.asStateFlow()

    /** Bumped whenever an install finishes, so screens re-read what is installed. */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    internal fun set(id: String, op: AddonOp?) {
        _ops.update { if (op == null) it - id else it + (id to op) }
    }

    internal fun notifyChanged() {
        _changes.update { it + 1 }
    }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    /** Opens Android's "install unknown apps" page for this app. */
    fun openInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** Downloads keep running when the add-ons page is closed; they end with the process. */
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private val jobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    /** Starts [downloadAndInstall] in the background (once per add-on at a time). */
    fun enqueue(context: Context, addon: EngineAddon) {
        val app = context.applicationContext
        if (jobs[addon.id]?.isActive == true) return
        jobs[addon.id] = scope.launch { downloadAndInstall(app, addon) }
    }

    /** Stops a running download; the part on disk is kept so the next try resumes. */
    fun cancel(addon: EngineAddon) {
        jobs.remove(addon.id)?.cancel()
        set(addon.id, null)
    }

    /** Download + install. Call from a coroutine; never throws (errors land in [ops]). */
    suspend fun downloadAndInstall(context: Context, addon: EngineAddon) {
        val app = context.applicationContext
        if (_ops.value[addon.id].let { it is AddonOp.Downloading || it == AddonOp.Installing }) return
        if (!canInstall(app)) {
            set(addon.id, AddonOp.NeedsPermission)
            openInstallPermission(context)
            return
        }
        set(addon.id, AddonOp.Downloading(null, 0L))
        try {
            val apk = withContext(Dispatchers.IO) { downloadWithRetry(app, addon) }
            withContext(Dispatchers.IO) { verify(app, addon, apk) }
            set(addon.id, AddonOp.Installing)
            withContext(Dispatchers.IO) { install(app, addon, apk) }
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) {
                set(addon.id, null)
                throw e
            }
            AppLogRepository.error(LogSource.SERVICE, "[ADDON] ${addon.id}: ${e.message}")
            set(addon.id, AddonOp.Failed(e.message ?: "دانلود ناموفق بود"))
        }
    }

    /**
     * The add-on manifest: fetched from the mirrors in order (and through the Worker proxy), cached
     * on disk; the cached copy is used when no mirror answers. Null when there has never been one.
     */
    internal fun manifest(context: Context): AddonManifest? {
        val cache = File(context.filesDir, "addons/${AddonHosting.MANIFEST_FILE}")
        val urls = AddonHosting.manifestUrls(AddonPrefs.userMirror(context), AddonPrefs.workerProxy(context))
        for (url in urls) {
            val text = runCatching {
                http.newCall(Request.Builder().url(url).header("User-Agent", "Blackdey-Android-Addons").build()).execute().use { r ->
                    if (!r.isSuccessful) null else r.body?.string()?.takeIf { it.length < 1_000_000 }
                }
            }.getOrNull() ?: continue
            val parsed = runCatching { AddonManifest.parse(text) }.getOrNull() ?: continue
            runCatching { cache.parentFile?.mkdirs(); cache.writeText(text) }
            return parsed
        }
        return runCatching { AddonManifest.parse(cache.readText()) }.getOrNull()
    }

    /** One whole pass over every mirror, and one more after a pause if the first pass failed. */
    private fun downloadWithRetry(context: Context, addon: EngineAddon): File {
        var last: Throwable? = null
        repeat(2) { pass ->
            if (pass > 0) Thread.sleep(4_000L)
            try {
                return download(context, addon)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: AddonDownloadException) {
                last = e
                if (e.message?.contains("404") == true) throw e // nothing published: retrying will not help
            }
        }
        throw last ?: AddonDownloadException("دانلود ناموفق بود")
    }

    private fun download(context: Context, addon: EngineAddon): File {
        val abi = EngineAddons.abi(context)
        val fileName = EngineAddons.fileName(addon, abi)
        val dir = File(context.cacheDir, "addons").apply { mkdirs() }
        // Old copies of this add-on, but never the part being resumed.
        dir.listFiles()?.filter { it.name.startsWith("blackdey-addon-${addon.id}-") && !it.name.startsWith(fileName) }?.forEach { it.delete() }
        val entry = manifest(context)?.entry(addon.id, abi)
        val urls = AddonHosting.fileUrls(entry?.file ?: fileName, entry, AddonPrefs.userMirror(context), AddonPrefs.workerProxy(context))
        if (urls.isEmpty()) throw AddonDownloadException("نشانی دانلود باید با https شروع شود")
        AppLogRepository.info(LogSource.SERVICE, "[ADDON] ${addon.id}/$abi: ${urls.size} mirrors, manifest=${entry != null}")
        val job = jobs[addon.id]
        var lastPct = -2
        return AddonDownloader({ http }).download(
            urls = urls,
            dest = File(dir, fileName),
            expectedSize = entry?.size ?: 0L,
            expectedSha256 = entry?.sha256,
            onProgress = { got, total ->
                val pct = if (total > 0) ((got * 100) / total).toInt() else null
                if ((pct ?: -1) != lastPct || pct == null) {
                    lastPct = pct ?: -1
                    set(addon.id, AddonOp.Downloading(pct, got))
                }
            },
            cancelled = { job?.isCancelled == true },
        )
    }

    /** The file must be the expected add-on package, signed with this app's key. */
    private fun verify(context: Context, addon: EngineAddon, apk: File) {
        val pm = context.packageManager
        val expected = EngineAddons.packageName(context, addon)
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: error("فایل دانلودشده بستهٔ نصبی معتبر نیست")
        if (archive.packageName != expected) error("فایل دانلودشده افزونهٔ درست نیست (${archive.packageName})")
        val own = runCatching { certDigests(pm.getPackageInfo(context.packageName, flags)) }.getOrDefault(emptySet())
        val theirs = certDigests(archive)
        if (own.isNotEmpty() && theirs.isNotEmpty() && own.intersect(theirs).isEmpty()) {
            apk.delete()
            error("امضای افزونه با برنامه یکی نیست؛ نصب نشد")
        }
    }

    private fun certDigests(info: PackageInfo): Set<String> {
        val raw: List<ByteArray> = if (Build.VERSION.SDK_INT >= 28) {
            val si = info.signingInfo ?: return emptySet()
            val sigs = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            sigs.orEmpty().map { it.toByteArray() }
        } else {
            @Suppress("DEPRECATION")
            info.signatures.orEmpty().map { it.toByteArray() }
        }
        val md = MessageDigest.getInstance("SHA-256")
        return raw.map { b -> md.digest(b).joinToString("") { "%02x".format(it) } }.toSet()
    }

    private fun install(context: Context, addon: EngineAddon, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(EngineAddons.packageName(context, addon))
            setSize(apk.length())
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("addon.apk", 0, apk.length()).use { out ->
                        input.copyTo(out, 64 * 1024)
                        session.fsync(out)
                    }
                }
                val intent = Intent(context, AddonInstallReceiver::class.java)
                    .setPackage(context.packageName)
                    .putExtra(AddonInstallReceiver.EXTRA_ADDON, addon.id)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
                session.commit(pending.intentSender)
            }
        } catch (e: Throwable) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
    }

    /** An add-on is uninstalled like any app, from Android's app info page. */
    fun openAppInfo(context: Context, addon: EngineAddon) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${EngineAddons.packageName(context, addon)}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

}

/** Result of a package-installer session for an add-on. */
class AddonInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ADDON) ?: return
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm == null) {
                    AddonInstaller.set(id, AddonOp.Failed("نصب‌کنندهٔ اندروید باز نشد"))
                    return
                }
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { AddonInstaller.set(id, AddonOp.Failed("نصب‌کنندهٔ اندروید باز نشد")) }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                AddonInstaller.set(id, null)
                AddonInstaller.notifyChanged()
                File(context.cacheDir, "addons").listFiles()?.filter { it.name.startsWith("blackdey-addon-$id-") }?.forEach { it.delete() }
                AppLogRepository.info(LogSource.SERVICE, "[ADDON] $id installed")
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                AddonInstaller.set(id, null)
                AddonInstaller.notifyChanged()
            }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                AppLogRepository.error(LogSource.SERVICE, "[ADDON] $id install failed ($status) $msg")
                AddonInstaller.set(
                    id,
                    AddonOp.Failed(
                        if (status == PackageInstaller.STATUS_FAILURE_CONFLICT) "نسخهٔ نصب‌شده با امضای دیگری است؛ اول آن را حذف کنید"
                        else "نصب انجام نشد ($status)",
                    ),
                )
                AddonInstaller.notifyChanged()
            }
        }
    }

    companion object {
        const val EXTRA_ADDON = "addon_id"
    }
}
