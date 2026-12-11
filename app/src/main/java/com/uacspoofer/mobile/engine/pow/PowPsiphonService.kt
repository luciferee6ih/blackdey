package com.uacspoofer.mobile.engine.pow

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.RemoteException
import android.util.Log
import ca.psiphon.PsiphonTunnel
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

open class PowPsiphonService : Service() {
    private val worker = HandlerThread("uac-pow-inner", Process.THREAD_PRIORITY_FOREGROUND).apply { start() }
    private val incoming = Messenger(Handler(worker.looper, ::onCommand))
    private val host = Host()
    private val stopRequested = AtomicBoolean(false)

    @Volatile private var callback: Messenger? = null
    @Volatile private var configJson = "{}"
    @Volatile private var servesTun = false
    @Volatile private var tunnel: PsiphonTunnel? = null

    override fun attachBaseContext(newBase: Context) {
        GoJniLoader.forcePowLibrary()
        super.attachBaseContext(newBase)
    }

    override fun onBind(intent: Intent?): IBinder = incoming.binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    /**
     * Stops the tunnel but keeps the process. Killing the process here made the next connect
     * (a reconnect, an inner-only rebuild, a quick disconnect/connect) bind while the old
     * process was still dying or while the system refused to spawn a new one right away
     * (seen on Xiaomi/Android 15): bindService() returned false and every retry failed with
     * "Could not bind ... inner hop". Psiphon restarts cleanly inside the same process (the
     * inner-only rebuild already did that), and an idle cached process is reclaimed by Android.
     */
    override fun onDestroy() {
        stopRequested.set(true)
        runCatching { tunnel?.stop() }
        tunnel = null
        callback = null
        worker.quitSafely()
        super.onDestroy()
    }

    private fun onCommand(message: Message): Boolean {
        when (message.what) {
            PowPsiphonIpc.MSG_START -> {
                callback = message.replyTo
                configJson = message.data.getString(PowPsiphonIpc.KEY_CONFIG) ?: "{}"
                servesTun = message.data.getBoolean(PowPsiphonIpc.KEY_SERVES_TUN, false)
                startTunnel()
            }
            PowPsiphonIpc.MSG_STOP -> {
                stopRequested.set(true)
                runCatching { tunnel?.stop() }
                tunnel = null
                emit(PowPsiphonIpc.MSG_STOPPED)
            }
            PowPsiphonIpc.MSG_PROTECT_RESULT -> Unit
            PowPsiphonIpc.MSG_NETWORK_CHANGED -> {
                // Our gate hides Psiphon's own monitor; this is the real change, passed on.
                if (tunnel != null && !stopRequested.get()) {
                    runCatching { psi.Psi.networkChanged() }
                        .onFailure { Log.w(TAG, "Psiphon networkChanged failed", it) }
                }
            }
        }
        return true
    }

    private fun startTunnel() {
        stopRequested.set(false)
        runCatching { tunnel?.stop() }
        tunnel = null
        try {
            GoJniLoader.forcePowLibrary()
            val serverEntries = readServerEntries()
            // Our own TUN coming up must not reset Psiphon: behind WARP (loopback upstream) and
            // whenever it serves the device TUN. Real network changes come from the app.
            val upstream = runCatching {
                JSONObject(configJson).optString("UpstreamProxyURL").isNotBlank()
            }.getOrDefault(false)
            ca.psiphon.NetworkChangeGate.suppress = PsiphonNetworkGate.suppressOwnMonitor(upstream, servesTun)
            Log.i(TAG, "Psiphon network-change gate suppress=${ca.psiphon.NetworkChangeGate.suppress}")
            val next = PsiphonTunnel.newPsiphonTunnel(host)
            next.setVpnMode(false)
            tunnel = next
            next.startTunneling(serverEntries)
            Log.i(TAG, "Psiphon tunneling started entries=${serverEntries.length}")
        } catch (error: Throwable) {
            tunnel = null
            Log.e(TAG, "Psiphon start failed", error)
            emit(
                PowPsiphonIpc.MSG_START_FAILED,
                Bundle().apply {
                    putString(
                        PowPsiphonIpc.KEY_ERROR,
                        error.message.orEmpty().ifBlank { "Psiphon failed to start" },
                    )
                },
            )
        }
    }

    private fun readServerEntries(): String = runCatching {
        val raw = assets.open(PowPsiphonIpc.ASSET_SERVER_ENTRIES).bufferedReader().use { it.readText().trim() }
        if (!meekOnReachableFronts()) return@runCatching raw
        // Akamai fronts are reset on this carrier. Cloudflare and Fastly are the
        // fronts whose TLS still completes, so the direct meek attempt uses only
        // those server entries.
        val kept = raw.lineSequence()
            .filter { line -> "636c6f7564666c617265" in line || "666173746c79" in line }
            .joinToString("\n")
        if (kept.isBlank()) raw else kept
    }.getOrDefault("")

    private fun meekOnReachableFronts(): Boolean {
        val protocols = runCatching {
            JSONObject(configJson).optJSONArray("LimitTunnelProtocols")
        }.getOrNull() ?: return false
        if (protocols.length() == 0) return false
        for (index in 0 until protocols.length()) {
            val name = protocols.optString(index)
            if (!name.startsWith("FRONTED-MEEK")) return false
        }
        return true
    }

    private fun emit(what: Int, extras: Bundle? = null, arg1: Int = 0) {
        val target = callback ?: return
        val message = Message.obtain(null, what).apply {
            this.arg1 = arg1
            if (extras != null) data = extras
        }
        try {
            target.send(message)
        } catch (_: RemoteException) {
            callback = null
        }
    }

    private inner class Host : PsiphonTunnel.HostService {
        override fun getContext() = applicationContext

        override fun getPsiphonConfig(): String = configJson

        override fun loadLibrary(name: String?) {
            GoJniLoader.load()
        }

        override fun bindToDevice(fd: Long) {
            val target = callback ?: throw PsiphonTunnel.Exception("protect callback missing")
            val pfd = ParcelFileDescriptor.fromFd(fd.toInt())
            val result = Handler(Looper.getMainLooper())
            val latch = CountDownLatch(1)
            val ok = AtomicBoolean(false)
            val reply = Messenger(Handler(result.looper) { replyMsg ->
                if (replyMsg.what == PowPsiphonIpc.MSG_PROTECT_RESULT) {
                    ok.set(replyMsg.arg1 == 1)
                    latch.countDown()
                }
                true
            })
            val payload = Bundle().apply {
                putParcelable(PowPsiphonIpc.KEY_FD, pfd)
            }
            val message = Message.obtain(null, PowPsiphonIpc.MSG_PROTECT).apply {
                data = payload
                replyTo = reply
            }
            try {
                target.send(message)
                if (!latch.await(5, TimeUnit.SECONDS)) {
                    throw PsiphonTunnel.Exception("protect(fd=$fd) timed out")
                }
                if (!ok.get()) {
                    throw PsiphonTunnel.Exception("protect(fd=$fd) failed")
                }
            } finally {
                runCatching { pfd.close() }
            }
        }

        override fun onListeningSocksProxyPort(port: Int) {
            emit(PowPsiphonIpc.MSG_SOCKS_PORT, arg1 = port)
        }

        override fun onConnecting() {
            emit(PowPsiphonIpc.MSG_CONNECTING)
        }

        override fun onConnected() {
            emit(PowPsiphonIpc.MSG_CONNECTED)
        }

        override fun onExiting() {
            tunnel = null
            emit(PowPsiphonIpc.MSG_EXITING)
        }

        override fun onDiagnosticMessage(message: String?) {
            val text = message.orEmpty()
            if (text.isBlank()) return
            emit(
                PowPsiphonIpc.MSG_DIAGNOSTIC,
                Bundle().apply { putString(PowPsiphonIpc.KEY_MESSAGE, text) },
            )
        }

        override fun onClientRegion(region: String?) {
            if (region.isNullOrBlank()) return
            emit(
                PowPsiphonIpc.MSG_CLIENT_REGION,
                Bundle().apply { putString(PowPsiphonIpc.KEY_REGION, region) },
            )
        }

        override fun onConnectedServerRegion(region: String?) {
            if (region.isNullOrBlank()) return
            emit(
                PowPsiphonIpc.MSG_SERVER_REGION,
                Bundle().apply { putString(PowPsiphonIpc.KEY_REGION, region) },
            )
        }

        override fun onAvailableEgressRegions(regions: MutableList<String>?) {
            val list = ArrayList(regions?.filterNotNull().orEmpty())
            if (list.isEmpty()) return
            emit(
                PowPsiphonIpc.MSG_EGRESS_REGIONS,
                Bundle().apply { putStringArrayList(PowPsiphonIpc.KEY_REGIONS, ArrayList(list)) },
            )
        }

        override fun onBytesTransferred(sent: Long, received: Long) {
            emit(
                PowPsiphonIpc.MSG_BYTES,
                Bundle().apply {
                    putLong(PowPsiphonIpc.KEY_SENT, sent)
                    putLong(PowPsiphonIpc.KEY_RECEIVED, received)
                },
            )
        }

        override fun onClientAddress(address: String?) {
            if (address.isNullOrBlank()) return
            emit(
                PowPsiphonIpc.MSG_CLIENT_ADDRESS,
                Bundle().apply { putString(PowPsiphonIpc.KEY_ADDRESS, address) },
            )
        }

        override fun onHomepage(homepage: String?) = Unit

        override fun onListeningHttpProxyPort(port: Int) = Unit
    }

    companion object {
        private const val TAG = "SMG-POW-INNER"
    }
}
