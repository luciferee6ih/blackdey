package com.uacspoofer.mobile.security

import android.content.Context
import com.uacspoofer.mobile.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Forced-update gate. On launch the app fetches a tiny JSON from the app's own
 * public repo; if this build's [BuildConfig.BASE_VERSION_CODE] is below the
 * server's `minVersionCode`, the app shows a non-dismissible "update required"
 * screen and refuses to start any engine.
 *
 * Fail-open: a network error (JSON unreachable) leaves the status [UpToDate] so
 * offline users are never bricked. Only a SUCCESSFULLY fetched, strictly higher
 * minimum blocks; a fetched lower/equal minimum never blocks the current build.
 *
 * version.json (hosted at the URL below — the main repo, NOT the mirror account):
 *   { "minVersionCode": 10, "latestVersionCode": 10,
 *     "latestVersionName": "1.0.6",
 *     "url": "https://github.com/luciferee6ih/blackdey/releases/latest" }
 */
internal object UpdateGate {

    // The app's OWN repo. Deliberately not the aboutsg99-png mirror account.
    private const val MANIFEST_URL =
        "https://raw.githubusercontent.com/luciferee6ih/blackdey/main/version.json"

    sealed interface Status {
        /** Not checked yet — treated as allowed (fail-open) until a check resolves. */
        data object Unknown : Status
        data object UpToDate : Status
        /** This build is older than the required minimum; [url] is where to get the new one. */
        data class UpdateRequired(val url: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Unknown)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val started = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** True when an engine must not start: only when we positively know an update is required. */
    fun blocksStart(): Boolean = _status.value is Status.UpdateRequired

    /** Fire the check once per process. Safe to call from onCreate every launch. */
    fun ensureChecked(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        scope.launch { runCatching { check(appContext) } }
    }

    /** Fetches the manifest then applies [evaluate]. */
    fun check(context: Context) {
        _status.value = evaluate(fetch(), BuildConfig.BASE_VERSION_CODE, _status.value)
    }

    /**
     * Pure decision, unit-testable. [body] null means unreachable (fail-open).
     * Never downgrades an already-known UpdateRequired.
     */
    internal fun evaluate(body: String?, currentCode: Int, prior: Status): Status {
        if (prior is Status.UpdateRequired) return prior
        // Unreachable or unparseable → fail-open so offline users aren't bricked.
        val parsed = body?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return Status.UpToDate
        val min = parsed.optInt("minVersionCode", 0)
        val url = parsed.optString("url").ifBlank {
            "https://github.com/luciferee6ih/blackdey/releases/latest"
        }
        return if (currentCode < min) Status.UpdateRequired(url) else Status.UpToDate
    }

    private fun fetch(): String? = runCatching {
        val client = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
        client.newCall(Request.Builder().url(MANIFEST_URL).build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string()
        }
    }.getOrNull()

    /** Test seam: set a status directly without a network call. */
    internal fun forceStatusForTest(status: Status) {
        _status.value = status
    }
}
