package com.uacspoofer.mobile.engine.foxy.arman

import android.content.Context
import com.uacspoofer.mobile.engine.foxy.AppLogger
import com.uacspoofer.mobile.engine.foxy.FoxyNotSignedInException
import com.uacspoofer.mobile.engine.foxy.FoxyPhase
import com.uacspoofer.mobile.engine.foxy.FoxyUnusableException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow

data class ArmanBackendStatus(
    val running: Boolean,
    val phase: FoxyPhase,
    val statePhase: String,
    val stateCode: String,
    val message: String,
    val socksPort: Int,
    val dashboardPort: Int,
    val upstream: String = "",
    val countryCode: String = "",
    val wakeError: String = "",
    val wakeErrorCode: String = "",
    val connectPending: Boolean = false,
    val connectFailure: String = "",
)

/**
 * Adapter exposing `start(socksPort)`, `stop()`, and `status()` for `FoxyConnectionCoordinator`,
 * backed by the unmodified `arman-vpn-core` sidecar ([ArmanCore]) and its loopback dashboard API ([ArmanApi]).
 *
 * All listeners stay bound strictly to `127.0.0.1`.
 */
internal class ArmanFoxyBackend(context: Context) {
    private val core = ArmanCore(context.applicationContext)
    private val quotaScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.uacspoofer.mobile.logging.SafeCoroutines.handler)
    private val quotaMonitor = ArmanQuotaMonitor(
        scope = quotaScope,
        ioDispatcher = Dispatchers.IO,
        refreshIntervalMs = QUOTA_REFRESH_INTERVAL_MS,
    )
    @Volatile private var api: ArmanApi? = null

    val quotaState: StateFlow<ArmanQuotaState> = quotaMonitor.state

    fun socksPort(): Int = core.socksPort

    fun dashboardPort(): Int = core.dashboardPort

    fun isRunning(): Boolean = core.isRunning()

    fun apiOrNull(): ArmanApi? = api

    fun refreshAccountQuota(accountId: String? = null) {
        quotaMonitor.refreshOnDemand(accountId)
    }

    suspend fun refreshAccountQuotaNow(accountId: String? = null): ArmanQuotaState =
        quotaMonitor.refreshNow(accountId)

    /**
     * Blocking; call from Dispatchers.IO.
     * Starts `libarman.so` bound to `127.0.0.1:<socksPort>`, selects optional [countryCode],
     * turns the proxy on (`POST /api/power`), and waits until the proxy is listening and awake.
     */
    @Synchronized
    fun start(
        socksPort: Int,
        countryCode: String = "",
        readyTimeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS,
    ) {
        require(socksPort in 1024..65535) { "socksPort must be in 1024..65535, got $socksPort" }
        val localApi = core.start(socksPort = socksPort)
        api = localApi

        val initial = localApi.status()
        checkAccountPresent(initial)

        if (countryCode.isNotBlank()) {
            localApi.setLocation(countryCode.trim())
        }

        localApi.setPower(on = true)

        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(readyTimeoutMs)
        while (System.nanoTime() < deadline) {
            if (!core.isRunning()) {
                val tail = core.lastLines().takeLast(200)
                stop()
                throw FoxyUnusableException("Arman core stopped while connecting: $tail")
            }
            val current = localApi.status()
            checkAccountPresent(current)

            if (current.connectFailure.isNotBlank()) {
                val code = current.connectFailure
                stop()
                throw mapFailure(code, current.proxy?.wakeError.orEmpty())
            }
            if (current.state.phase == "error") {
                val msg = current.state.message.ifBlank { current.state.code }
                stop()
                throw FoxyUnusableException("Arman core error: $msg")
            }
            if (current.state.phase == "running" && !current.connectPending && portOpen(socksPort)) {
                quotaMonitor.start(ArmanApiQuotaSource(localApi))
                AppLogger.i(TAG, "Arman backend ready on 127.0.0.1:$socksPort")
                return
            }
            Thread.sleep(POLL_MS)
        }

        stop()
        throw FoxyUnusableException("Arman backend did not become ready on 127.0.0.1:$socksPort in time")
    }

    @Synchronized
    fun stop() {
        quotaMonitor.stop()
        val currentApi = api
        api = null
        if (currentApi != null && core.isRunning()) {
            runCatching { currentApi.setPower(on = false) }
            runCatching { currentApi.exitApp() }
        }
        core.stop()
    }

    fun status(): ArmanBackendStatus {
        val currentApi = api
        if (!core.isRunning() || currentApi == null) {
            return ArmanBackendStatus(
                running = false,
                phase = FoxyPhase.IDLE,
                statePhase = "stopped",
                stateCode = "",
                message = "",
                socksPort = 0,
                dashboardPort = 0,
            )
        }
        val s = runCatching { currentApi.status() }.getOrNull()
            ?: return ArmanBackendStatus(
                running = core.isRunning(),
                phase = FoxyPhase.PREPARING,
                statePhase = "starting",
                stateCode = "",
                message = "",
                socksPort = core.socksPort,
                dashboardPort = core.dashboardPort,
            )
        val mappedPhase = when {
            s.connectPending -> FoxyPhase.TESTING
            s.state.phase == "running" -> FoxyPhase.CONNECTED
            s.state.phase == "starting" -> FoxyPhase.PREPARING
            s.state.phase == "waiting" -> FoxyPhase.PREPARING
            s.state.phase == "error" || s.connectFailure.isNotBlank() -> FoxyPhase.FAILED
            else -> FoxyPhase.IDLE
        }
        return ArmanBackendStatus(
            running = core.isRunning() && s.state.phase == "running",
            phase = mappedPhase,
            statePhase = s.state.phase,
            stateCode = s.state.code,
            message = s.state.message,
            socksPort = core.socksPort,
            dashboardPort = core.dashboardPort,
            upstream = s.proxy?.upstream.orEmpty(),
            countryCode = s.proxy?.countryCode.orEmpty(),
            wakeError = s.proxy?.wakeError.orEmpty(),
            wakeErrorCode = s.proxy?.wakeErrorCode.orEmpty(),
            connectPending = s.connectPending,
            connectFailure = s.connectFailure,
        )
    }

    private fun checkAccountPresent(status: ArmanStatus) {
        when (status.state.code) {
            "no_accounts" -> {
                stop()
                throw FoxyNotSignedInException()
            }
            "no_usable_account" -> {
                val msg = status.state.message.ifBlank { "No usable Firefox account" }
                stop()
                throw FoxyUnusableException(msg)
            }
            "proxy_port_in_use" -> {
                val addr = status.state.address
                stop()
                throw FoxyUnusableException("SOCKS port already in use: $addr")
            }
        }
    }

    private fun mapFailure(code: String, detail: String): FoxyUnusableException = when (code) {
        "sign_in", "no_account" -> FoxyUnusableException("Firefox account sign-in required ($code)")
        "quota" -> FoxyUnusableException("Firefox VPN account quota exhausted")
        "not_entitled" -> FoxyUnusableException("Firefox account is not entitled to VPN")
        else -> FoxyUnusableException(
            "Arman connect failed ($code)" + if (detail.isNotBlank()) ": $detail" else "",
        )
    }

    private fun portOpen(port: Int): Boolean = runCatching {
        Socket(Proxy.NO_PROXY).use {
            it.connect(InetSocketAddress(ArmanCore.LOOPBACK, port), 150)
            true
        }
    }.getOrDefault(false)

    companion object {
        private const val TAG = "ArmanFoxyBackend"
        private const val DEFAULT_CONNECT_TIMEOUT_MS = 60_000L
        private const val POLL_MS = 200L
        private const val QUOTA_REFRESH_INTERVAL_MS = ArmanQuotaMonitor.DEFAULT_REFRESH_INTERVAL_MS
    }
}
