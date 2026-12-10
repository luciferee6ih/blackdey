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

/** Base URL of the add-on APKs (a preference so a mirror can be used). */
object AddonPrefs {
    const val DEFAULT_BASE_URL = "https://github.com/luciferee6ih/blackdey/releases/download/addons/"
    private const val PREFS = "engine_addons"
    private const val KEY_BASE_URL = "base_url"

    fun baseUrl(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_BASE_URL, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_BASE_URL

    fun setBaseUrl(context: Context, url: String) {
        val clean = url.trim()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .apply { if (clean.isEmpty() || clean == DEFAULT_BASE_URL) remove(KEY_BASE_URL) else putString(KEY_BASE_URL, clean) }
            .apply()
    }

    fun urlFor(context: Context, addon: EngineAddon, abi: String = EngineAddons.abi(context)): String {
        val base = baseUrl(context).let { if (it.endsWith("/")) it else "$it/" }
        return base + EngineAddons.fileName(addon, abi)
    }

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
            .readTimeout(60, TimeUnit.SECONDS)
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

    /** Download + install. Call from a coroutine; never throws (errors land in [ops]). */
    suspend fun downloadAndInstall(context: Context, addon: EngineAddon) {
        val app = context.applicationContext
        if (_ops.value[addon.id].let { it is AddonOp.Downloading || it == AddonOp.Installing }) return
        if (!canInstall(app)) {
            set(addon.id, AddonOp.NeedsPermission)
            openInstallPermission(context)
            return
        }
        val url = AddonPrefs.urlFor(app, addon)
        if (!AddonPrefs.isAllowedUrl(url)) {
            set(addon.id, AddonOp.Failed("نشانی دانلود باید با https شروع شود"))
            return
        }
        set(addon.id, AddonOp.Downloading(null, 0L))
        try {
            val apk = withContext(Dispatchers.IO) { download(app, addon, url) }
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

    private fun download(context: Context, addon: EngineAddon, url: String): File {
        val dir = File(context.cacheDir, "addons").apply { mkdirs() }
        dir.listFiles()?.filter { it.name.startsWith("blackdey-addon-${addon.id}-") }?.forEach { it.delete() }
        val out = File(dir, EngineAddons.fileName(addon, EngineAddons.abi(context)))
        val part = File(dir, out.name + ".part")
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (resp.code == 404) error("این افزونه هنوز منتشر نشده است (404)")
            if (!resp.isSuccessful) error("دانلود ناموفق بود (HTTP ${resp.code})")
            val body = resp.body ?: error("پاسخ خالی بود")
            val total = body.contentLength()
            if (total > MAX_BYTES) error("فایل افزونه بیش از حد بزرگ است")
            var read = 0L
            var lastPct = -1
            body.byteStream().use { input ->
                part.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        read += n
                        if (read > MAX_BYTES) error("فایل افزونه بیش از حد بزرگ است")
                        val pct = if (total > 0) ((read * 100) / total).toInt() else null
                        if (pct == null || pct != lastPct) {
                            lastPct = pct ?: lastPct
                            set(addon.id, AddonOp.Downloading(pct, read))
                        }
                    }
                }
            }
        }
        if (!part.renameTo(out)) error("فایل دانلودشده ذخیره نشد")
        return out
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

    private const val MAX_BYTES = 200L * 1024 * 1024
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
