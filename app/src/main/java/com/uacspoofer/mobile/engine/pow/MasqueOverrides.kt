package com.uacspoofer.mobile.engine.pow

import com.uacspoofer.mobile.engine.pow.sni.SmartSniCandidates
import java.util.Locale

/** Mobile operators the MASQUE firewall domain (SNI) can be set for. [OTHER] also serves as the default entry. */
enum class MasqueOperator(val id: String) {
    IRANCELL("irancell"),
    MCI("mci"),
    RIGHTEL("rightel"),
    OTHER("other");

    companion object {
        fun fromId(raw: String?): MasqueOperator? {
            val clean = raw?.trim()?.lowercase(Locale.US) ?: return null
            return entries.firstOrNull { it.id == clean }
        }

        /**
         * MCC-MNC as TelephonyManager reports it ("43235", "432-35", "432035").
         * Iran: 432-11 Hamrah Aval, 432-35 Irancell, 432-20 Rightel; any other Iranian MNC is [OTHER].
         * Null when the code is missing or not Iranian.
         */
        fun fromMccMnc(raw: String?): MasqueOperator? {
            val digits = raw?.filter { it in '0'..'9' }.orEmpty()
            if (digits.length !in 5..6 || !digits.startsWith(IRAN_MCC)) return null
            return when (digits.substring(3).toIntOrNull()) {
                11 -> MCI
                35 -> IRANCELL
                20 -> RIGHTEL
                null -> null
                else -> OTHER
            }
        }

        /** The carrier class the network fingerprint already derives (MCC-MNC or operator name). */
        fun fromCarrierClass(raw: String?): MasqueOperator? = when (raw?.trim()?.lowercase(Locale.US)) {
            "mci" -> MCI
            "irancell" -> IRANCELL
            "rightel" -> RIGHTEL
            else -> null
        }

        /**
         * Which operator's firewall the traffic crosses. On Wi-Fi / Ethernet it is the fixed-line ISP,
         * not the SIM, so the default entry applies. Otherwise the serving network's MCC-MNC wins,
         * then the SIM's, then the class the fingerprint resolver found by name.
         */
        fun classify(
            transport: String?,
            networkOperator: String?,
            simOperator: String?,
            carrierClass: String?,
        ): MasqueOperator {
            val t = transport?.trim()?.lowercase(Locale.US).orEmpty()
            if (t == "wifi" || t == "ethernet") return OTHER
            return fromMccMnc(networkOperator)
                ?: fromMccMnc(simOperator)
                ?: fromCarrierClass(carrierClass)
                ?: OTHER
        }

        private const val IRAN_MCC = "432"
    }
}

/**
 * User overrides for the MASQUE engine: a firewall domain (TLS SNI) per operator and a custom
 * gateway address/port. Every empty value means "use the built-in default", so an untouched
 * install behaves exactly as before.
 */
data class MasqueOverrides(
    /** [OPERATOR_AUTO] or a [MasqueOperator.id]. */
    val operator: String = OPERATOR_AUTO,
    val sniIrancell: String = "",
    val sniMci: String = "",
    val sniRightel: String = "",
    /** Default entry: other operators, Wi-Fi, and any operator whose own field is empty. */
    val sniOther: String = "",
    val endpointHost: String = "",
    /** 0 = default port ([DEFAULT_PORT]) when a host is set. */
    val endpointPort: Int = 0,
) {
    val hasEndpoint: Boolean get() = endpointHost.isNotEmpty()

    /** A firewall domain is set for at least one operator (or the default entry). */
    val hasSni: Boolean
        get() = sniIrancell.isNotEmpty() || sniMci.isNotEmpty() || sniRightel.isNotEmpty() || sniOther.isNotEmpty()

    val effectivePort: Int get() = if (endpointPort in 1..65535) endpointPort else DEFAULT_PORT

    fun sniFor(op: MasqueOperator): String = when (op) {
        MasqueOperator.IRANCELL -> sniIrancell
        MasqueOperator.MCI -> sniMci
        MasqueOperator.RIGHTEL -> sniRightel
        MasqueOperator.OTHER -> sniOther
    }

    fun withSni(op: MasqueOperator, value: String): MasqueOverrides = when (op) {
        MasqueOperator.IRANCELL -> copy(sniIrancell = value)
        MasqueOperator.MCI -> copy(sniMci = value)
        MasqueOperator.RIGHTEL -> copy(sniRightel = value)
        MasqueOperator.OTHER -> copy(sniOther = value)
    }

    /** The operator's own domain, else the default entry, else null (built-in SNI). */
    fun firewallSniFor(op: MasqueOperator): String? {
        val valid = validated()
        return valid.sniFor(op).ifEmpty { valid.sniOther }.ifEmpty { null }
    }

    fun withoutSnis(): MasqueOverrides =
        copy(operator = OPERATOR_AUTO, sniIrancell = "", sniMci = "", sniRightel = "", sniOther = "")

    fun withoutEndpoint(): MasqueOverrides = copy(endpointHost = "", endpointPort = 0)

    /** Anything that does not pass [MasqueInputs] is dropped back to its default. */
    fun validated(): MasqueOverrides {
        val op = operator.trim().lowercase(Locale.US)
        val host = MasqueInputs.normalizeHost(endpointHost).orEmpty()
        return MasqueOverrides(
            operator = if (op == OPERATOR_AUTO || MasqueOperator.fromId(op) != null) op else OPERATOR_AUTO,
            sniIrancell = MasqueInputs.normalizeSni(sniIrancell).orEmpty(),
            sniMci = MasqueInputs.normalizeSni(sniMci).orEmpty(),
            sniRightel = MasqueInputs.normalizeSni(sniRightel).orEmpty(),
            sniOther = MasqueInputs.normalizeSni(sniOther).orEmpty(),
            endpointHost = host,
            endpointPort = if (host.isNotEmpty() && endpointPort in 1..65535) endpointPort else 0,
        )
    }

    /** Stored as `key=value` lines in one preference; values never hold '=' or line breaks once validated. */
    fun encode(): String {
        val v = validated()
        return listOf(
            "operator" to v.operator,
            "sni_irancell" to v.sniIrancell,
            "sni_mci" to v.sniMci,
            "sni_rightel" to v.sniRightel,
            "sni_other" to v.sniOther,
            "host" to v.endpointHost,
            "port" to v.endpointPort.toString(),
        ).joinToString("\n") { (k, value) -> "$k=$value" }
    }

    companion object {
        const val OPERATOR_AUTO = "auto"
        const val DEFAULT_PORT = 443
        val DEFAULT = MasqueOverrides()

        fun decode(raw: String?): MasqueOverrides {
            if (raw.isNullOrBlank()) return DEFAULT
            val map = raw.lineSequence()
                .mapNotNull { line ->
                    val i = line.indexOf('=')
                    if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
                }
                .toMap()
            return MasqueOverrides(
                operator = map["operator"].orEmpty().ifBlank { OPERATOR_AUTO },
                sniIrancell = map["sni_irancell"].orEmpty(),
                sniMci = map["sni_mci"].orEmpty(),
                sniRightel = map["sni_rightel"].orEmpty(),
                sniOther = map["sni_other"].orEmpty(),
                endpointHost = map["host"].orEmpty(),
                endpointPort = map["port"]?.toIntOrNull() ?: 0,
            ).validated()
        }

        /**
         * Which operator's domain applies: the manual choice in this section, else the
         * existing carrier picker when it is set by hand, else what the phone reports.
         */
        fun resolveOperator(overrideId: String, firewallProfile: String, detected: MasqueOperator): MasqueOperator {
            MasqueOperator.fromId(overrideId)?.let { return it }
            return when (firewallProfile.trim().lowercase(Locale.US)) {
                PowCoreConfig.FIREWALL_MCI -> MasqueOperator.MCI
                PowCoreConfig.FIREWALL_IRANCELL -> MasqueOperator.IRANCELL
                else -> detected
            }
        }

        /** `forced_peer` literal for the core: IPv6 is bracketed. */
        fun peerLiteral(ip: String, port: Int): String =
            if (ip.contains(':')) "[$ip]:$port" else "$ip:$port"

        /**
         * The core's `forced_peer` for these overrides, or null for the built-in gateway search.
         * An IP literal is used as is; a hostname goes through [resolve] (IPv4 first unless
         * [preferV6]). A name that does not resolve gives null so the normal search still runs.
         */
        fun forcedPeerFor(
            overrides: MasqueOverrides,
            preferV6: Boolean = false,
            resolve: (String) -> List<String>,
        ): String? {
            val valid = overrides.validated()
            if (!valid.hasEndpoint) return null
            val host = valid.endpointHost
            val ip = if (MasqueInputs.isIpLiteral(host)) {
                host
            } else {
                val addresses = runCatching { resolve(host) }.getOrDefault(emptyList())
                    .map { it.substringBefore('%') }
                    .filter { MasqueInputs.isIpLiteral(it) }
                val v4 = addresses.firstOrNull { !it.contains(':') }
                val v6 = addresses.firstOrNull { it.contains(':') }
                (if (preferV6) v6 ?: v4 else v4 ?: v6) ?: return null
            }
            return peerLiteral(ip, valid.effectivePort)
        }
    }
}

/** Field problems the settings screen turns into Persian / English messages. */
enum class MasqueInputError {
    SNI_INVALID,
    HOST_INVALID,
    HOST_HAS_PORT,
    PORT_INVALID,
    PORT_WITHOUT_HOST,
}

/** Pure parsing and validation for the MASQUE override fields (no Android types, unit tested). */
object MasqueInputs {
    /** "" for an empty field, the clean domain for a valid one, null when invalid. */
    fun normalizeSni(raw: String?): String? {
        val text = stripUrl(raw) ?: return ""
        return text.takeIf { SmartSniCandidates.isValidHostname(it) }
    }

    fun sniError(raw: String?): MasqueInputError? =
        if (normalizeSni(raw) == null) MasqueInputError.SNI_INVALID else null

    /** "" for an empty field, the clean host (IPv4, IPv6 or domain) for a valid one, null when invalid. */
    fun normalizeHost(raw: String?): String? {
        val text = stripUrl(raw) ?: return ""
        val unbracketed = if (text.startsWith("[") && text.endsWith("]")) text.substring(1, text.length - 1) else text
        return when {
            isIpv4(unbracketed) -> unbracketed
            isIpv6(unbracketed) -> unbracketed
            SmartSniCandidates.isValidHostname(unbracketed) -> unbracketed
            else -> null
        }
    }

    /** 0 for an empty field (default port), the port for a valid one, null when invalid. */
    fun parsePort(raw: String?): Int? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return 0
        if (text.length > 5 || text.any { it !in '0'..'9' }) return null
        return text.toIntOrNull()?.takeIf { it in 1..65535 }
    }

    /** First problem with the address/port pair, or null when it can be saved. */
    fun endpointError(hostRaw: String?, portRaw: String?): MasqueInputError? {
        val hostText = hostRaw?.trim().orEmpty()
        val host = normalizeHost(hostText)
        if (host == null) {
            return if (looksLikeHostWithPort(hostText)) MasqueInputError.HOST_HAS_PORT else MasqueInputError.HOST_INVALID
        }
        val port = parsePort(portRaw) ?: return MasqueInputError.PORT_INVALID
        if (host.isEmpty() && port != 0) return MasqueInputError.PORT_WITHOUT_HOST
        return null
    }

    fun isIpLiteral(value: String): Boolean = isIpv4(value) || isIpv6(value)

    fun isIpv4(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size != 4) return false
        return parts.all { p ->
            p.length in 1..3 && p.all { it in '0'..'9' } && (p.length == 1 || p[0] != '0') && p.toInt() <= 255
        }
    }

    fun isIpv6(value: String): Boolean {
        if (!value.contains(':') || value.length > 45) return false
        if (value.any { !(it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.') }) return false
        val doubles = Regex("::").findAll(value).count()
        if (doubles > 1 || value.contains(":::")) return false
        var text = value
        var groupsFromV4 = 0
        val lastColon = text.lastIndexOf(':')
        val tail = text.substring(lastColon + 1)
        if (tail.contains('.')) {
            if (!isIpv4(tail)) return false
            groupsFromV4 = 2
            text = text.substring(0, lastColon + 1) + "0"
        }
        if (text.contains('.')) return false
        val compressed = doubles == 1
        if (!compressed && (text.startsWith(":") || text.endsWith(":"))) return false
        val groups = text.split("::").flatMap { half -> if (half.isEmpty()) emptyList() else half.split(':') }
        if (groups.any { it.isEmpty() || it.length > 4 }) return false
        val count = groups.size - (if (groupsFromV4 > 0) 1 else 0) + groupsFromV4
        return if (compressed) count <= 7 else count == 8
    }

    /** Trims and lowercases; drops a leading scheme and a trailing slash. Null for an empty field. */
    private fun stripUrl(raw: String?): String? {
        var text = raw?.trim()?.lowercase(Locale.US).orEmpty()
        if (text.isEmpty()) return null
        text = text.removePrefix("https://").removePrefix("http://")
        text = text.trimEnd('/')
        return text.ifEmpty { null }
    }

    private fun looksLikeHostWithPort(text: String): Boolean {
        val clean = text.trim().lowercase(Locale.US).removePrefix("https://").removePrefix("http://").trimEnd('/')
        if (clean.startsWith("[")) {
            val close = clean.indexOf("]:")
            return close > 0 && isIpv6(clean.substring(1, close)) && parsePort(clean.substring(close + 2)) != null
        }
        val i = clean.lastIndexOf(':')
        if (i <= 0 || clean.count { it == ':' } != 1) return false
        val host = clean.substring(0, i)
        return (isIpv4(host) || SmartSniCandidates.isValidHostname(host)) && parsePort(clean.substring(i + 1)) != null
    }
}
