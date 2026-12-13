package com.uacspoofer.mobile.engine.chain.legs

import android.content.Context
import android.net.ConnectivityManager
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.chain.CoreInputStore
import com.uacspoofer.mobile.engine.chain.InnerAttempt
import com.uacspoofer.mobile.engine.chain.InnerLeg
import com.uacspoofer.mobile.engine.dnstt.DnsttSettings
import com.uacspoofer.mobile.engine.firewall.EngineFirewallRuntime
import com.uacspoofer.mobile.engine.firewall.FirewallEngine
import com.uacspoofer.mobile.engine.firewall.ManualFirewallInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * DNS tunnel (engine 18, last resort): dnstt-client (libdnstt.so, core/dnstt) forwards each local
 * TCP stream through DNS queries to the user's dnstt server, which forwards it to a SOCKS5 proxy.
 * Slow by nature; for when nothing but DNS gets out.
 */
internal class DnsttInnerLeg(
    private val context: Context,
    private val log: (String) -> Unit,
) : InnerLeg {
    override val name = "dnstt"
    private var core: CoreProcess? = null
    private val inputs by lazy { CoreInputStore.get(context).of(EngineMode.DNSTT) }

    override fun attempts(): List<InnerAttempt> {
        val d = inputs.field(DnsttSettings.FIELD_DOMAIN)
        if (DnsttSettings.problem(d, inputs.field(DnsttSettings.FIELD_PUBKEY)) != null) return emptyList()
        return listOf(InnerAttempt("dnstt:$d:${inputs.field(DnsttSettings.FIELD_RESOLVER)}", "$d via ${inputs.field(DnsttSettings.FIELD_RESOLVER).ifBlank { "phone DNS" }}"))
    }

    override suspend fun start(attempt: InnerAttempt, upstreamPort: Int, port: Int): Int = withContext(Dispatchers.IO) {
        val domain = inputs.field(DnsttSettings.FIELD_DOMAIN)
        val pubkey = inputs.field(DnsttSettings.FIELD_PUBKEY)
        DnsttSettings.problem(domain, pubkey)?.let { error(it) }
        // Manual firewall (DNS tunnel card): the resolver's address, keeping the scheme the user chose.
        val resolverSetting = EngineFirewallRuntime.applied(context, FirewallEngine.DNSTT, log)
            ?.let { ManualFirewallInject.dnsttResolver(inputs.field(DnsttSettings.FIELD_RESOLVER), it) }
            ?: inputs.field(DnsttSettings.FIELD_RESOLVER)
        val resolver = DnsttSettings.resolverArgs(resolverSetting, systemDns())
            ?: run {
                log("dnstt: no usable resolver (setting \"${inputs.field(DnsttSettings.FIELD_RESOLVER).take(60)}\", phone DNS unknown)")
                error("no DNS resolver to use")
            }
        log("dnstt: tunnel domain $domain, resolver ${resolver.joinToString(" ")}")
        val p = CoreProcess.start(context, LIB, "dnstt", DnsttSettings.args(domain, pubkey, resolver, port)) { line ->
            log("dnstt: ${line.take(160)}")
        }
        core = p
        p.awaitSocks(port, READY_MS)
        port
    }

    private fun systemDns(): String? = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val servers = cm.getLinkProperties(cm.activeNetwork)?.dnsServers.orEmpty()
        // IPv4 first: a link-local IPv6 resolver often does not answer from a child process.
        (servers.firstOrNull { it is java.net.Inet4Address } ?: servers.firstOrNull())?.hostAddress
    }.getOrNull()

    override fun isAlive(): Boolean = core?.isAlive == true

    override suspend fun stop() = withContext(Dispatchers.IO) {
        core?.stop()
        core = null
    }

    companion object {
        const val LIB = "libdnstt.so"
        /** The SOCKS5 greeting itself crosses the tunnel, so it is slow to answer. */
        const val READY_MS = 45_000L
    }
}
