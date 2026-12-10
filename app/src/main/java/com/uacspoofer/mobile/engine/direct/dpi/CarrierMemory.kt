// Anti-DPI vectors adapted from Alan-RIP-Dpi (AGPL-3.0), used with the author's permission via the owner. Modified.
package com.uacspoofer.mobile.engine.direct.dpi

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class CarrierVectorStat(
    val carrierKey: String,
    val vectorId: String,
    val cleanIp: String = "",
    val successes: Int = 0,
    val failures: Int = 0,
    val avgLatencyMs: Int = 0,
    val lastSuccessMs: Long = 0L,
    val consecutiveFailures: Int = 0,
    val badUntilMs: Long = 0L
) {
    val totalAttempts: Int get() = (successes + failures).coerceAtLeast(1)
    val successRatePct: Int get() = ((successes * 100) / totalAttempts).coerceIn(0, 100)
    val learningScore: Double
        get() {
            val rate = successes.toDouble() / (successes + failures + 1.2)
            val latencyBonus = (450.0 - avgLatencyMs.coerceIn(30, 450)) / 900.0
            val recencyBonus = if (System.currentTimeMillis() - lastSuccessMs < 72L * 3600_000L) 0.15 else 0.0
            return rate * 2.0 + latencyBonus + recencyBonus
        }
}

data class CarrierLearningSummary(
    val currentCarrier: String = "UNKNOWN",
    val carrierDebugTag: String = "",
    val topVectors: List<String> = emptyList(),
    val bestCleanIp: String = "",
    val totalLearnedEntries: Int = 0
)

object CarrierMemory {
    private const val BAD_VECTOR_COOLDOWN_MS = 6L * 3600_000L
    private const val BAD_FAILURE_THRESHOLD = 2

    private val lock = Any()
    private val statsMap = ConcurrentHashMap<String, CarrierVectorStat>()
    @Volatile private var dbFile: File? = null
    @Volatile private var loaded = false

    fun init(context: Context) {
        synchronized(lock) {
            if (loaded) return
            val f = File(context.applicationContext.filesDir, "dpi_carrier_memory.json")
            dbFile = f
            loadFromDiskLocked(f)
            loaded = true
        }
    }

    @Suppress("DEPRECATION")
    private fun detectPhysicalTransport(cm: ConnectivityManager?): String {
        if (cm == null) return "UNKNOWN"
        try {
            val active = cm.activeNetwork
            val activeCaps = if (active != null) cm.getNetworkCapabilities(active) else null
            if (activeCaps != null && !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                if (activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "WIFI"
                if (activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "WIFI"
                if (activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "CELLULAR"
            }

            // When VPN is active, inspect underlying physical networks (excluding TRANSPORT_VPN)
            var foundWifi = false
            var foundCell = false
            for (net in cm.allNetworks) {
                val c = cm.getNetworkCapabilities(net) ?: continue
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                    foundWifi = true
                } else if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                    foundCell = true
                }
            }
            if (foundWifi) return "WIFI"
            if (foundCell) return "CELLULAR"

            // Fallback: active VPN capabilities often mirror underlying transport on Android 10+
            if (activeCaps != null) {
                if (activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "WIFI"
                if (activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "CELLULAR"
            }
        } catch (_: Throwable) {
        }
        return "UNKNOWN"
    }

    private fun mapMccMnc(code: String): String? {
        return when (code.trim()) {
            "43211" -> "MCI"
            "43235", "43219", "43293" -> "IRANCELL"
            "43220" -> "RIGHTEL"
            "43208" -> "SHATEL"
            "43240", "43212" -> "MOBINNET"
            "43232" -> "TALIYA"
            "43214" -> "TKC"
            "43270" -> "TCI"
            else -> null
        }
    }

    private fun mapOperatorName(name: String): String? {
        val low = name.trim().lowercase(Locale.ROOT)
        if (low.isEmpty()) return null
        return when {
            low.contains("irancell") || low.contains("mtn") || low.contains("ایرانسل") -> "IRANCELL"
            low.contains("mci") || low.contains("hamrah") || low.contains("ir-tci") || low.contains("همراه") -> "MCI"
            low.contains("rightel") || low.contains("righ") || low.contains("رایتل") -> "RIGHTEL"
            low.contains("shatel") || low.contains("شاتل") -> "SHATEL"
            low.contains("mobin") || low.contains("مبین") -> "MOBINNET"
            low.contains("samantel") || low.contains("سامانتل") -> "SAMANTEL"
            low.contains("aptel") || low.contains("آپتل") -> "APTEL"
            low.contains("hiweb") || low.contains("های وب") || low.contains("های‌وب") -> "HIWEB"
            low.contains("mokhaberat") || low.contains("مخابرات") -> "TCI"
            else -> null
        }
    }

    private fun detectCarrierWithDebug(context: Context): Pair<String, String> {
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val transport = detectPhysicalTransport(cm)
            if (transport == "WIFI") {
                return "WIFI" to "Wi-Fi"
            }

            val baseTm = context.applicationContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                ?: return "DEFAULT" to "NoTel"

            // Strictly target the active MOBILE DATA SIM on Dual-SIM phones!
            val dataSubId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                SubscriptionManager.getDefaultDataSubscriptionId()
            } else {
                SubscriptionManager.INVALID_SUBSCRIPTION_ID
            }
            val tm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && dataSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                try { baseTm.createForSubscriptionId(dataSubId) } catch (_: Throwable) { baseTm }
            } else {
                baseTm
            }

            val netCode = tm.networkOperator.orEmpty().trim()
            val simCode = tm.simOperator.orEmpty().trim()
            val netName = tm.networkOperatorName.orEmpty().trim()
            val simName = tm.simOperatorName.orEmpty().trim()

            // Priority 1: Exact MCC+MNC of active data network / SIM (100% deterministic!)
            mapMccMnc(netCode)?.let { return it to netCode }
            mapMccMnc(simCode)?.let { return it to simCode }

            // Priority 2: Individual operator display names (netName first, then simName)
            mapOperatorName(netName)?.let { return it to netName }
            mapOperatorName(simName)?.let { return it to simName }

            if (netCode.isNotBlank()) return "CELL_$netCode" to netCode
            if (simCode.isNotBlank()) return "CELL_$simCode" to simCode
            "DEFAULT" to transport
        } catch (_: Throwable) {
            "DEFAULT" to ""
        }
    }

    fun detectCurrentCarrier(context: Context): String = detectCarrierWithDebug(context).first

    fun carrierPersianLabel(key: String): String = when (key.uppercase(Locale.US)) {
        "MCI" -> "همراه اول (MCI)"
        "IRANCELL" -> "ایرانسل (MTN)"
        "RIGHTEL" -> "رایتل (Rightel)"
        "SHATEL" -> "شاتل موبایل"
        "MOBINNET" -> "مبین‌نت / های‌وب"
        "SAMANTEL" -> "سامانتل"
        "APTEL" -> "آپتل"
        "HIWEB" -> "های‌وب"
        "TALIYA" -> "تالیا"
        "TCI" -> "مخابرات"
        "WIFI" -> "وای‌فای (Wi-Fi)"
        else -> key
    }

    fun recordSuccess(context: Context, vectorId: String, latencyMs: Int, cleanIp: String = "") {
        if (vectorId.isBlank() || vectorId.equals("AUTO", true)) return
        init(context)
        val carrier = detectCurrentCarrier(context)
        val ip = cleanIp.trim()
        val key = "$carrier|$vectorId"
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val prev = statsMap[key]
            val newSucc = (prev?.successes ?: 0) + 1
            val newAvg = if (prev == null || prev.avgLatencyMs <= 0) {
                latencyMs.coerceAtLeast(1)
            } else {
                ((prev.avgLatencyMs * 3 + latencyMs.coerceAtLeast(1)) / 4)
            }
            statsMap[key] = CarrierVectorStat(
                carrierKey = carrier,
                vectorId = vectorId,
                cleanIp = ip.ifBlank { prev?.cleanIp.orEmpty() },
                successes = newSucc,
                failures = prev?.failures ?: 0,
                avgLatencyMs = newAvg,
                lastSuccessMs = now,
                consecutiveFailures = 0,
                badUntilMs = 0L
            )
            saveToDiskLocked()
        }
    }

    fun recordFailure(context: Context, vectorId: String) {
        if (vectorId.isBlank() || vectorId.equals("AUTO", true)) return
        init(context)
        val carrier = detectCurrentCarrier(context)
        val key = "$carrier|$vectorId"
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val prev = statsMap[key]
            val nextConsecutive = (prev?.consecutiveFailures ?: 0) + 1
            val nextBadUntil = if (nextConsecutive >= BAD_FAILURE_THRESHOLD) {
                now + BAD_VECTOR_COOLDOWN_MS
            } else {
                prev?.badUntilMs ?: 0L
            }
            statsMap[key] = CarrierVectorStat(
                carrierKey = carrier,
                vectorId = vectorId,
                cleanIp = prev?.cleanIp.orEmpty(),
                successes = prev?.successes ?: 0,
                failures = (prev?.failures ?: 0) + 1,
                avgLatencyMs = prev?.avgLatencyMs ?: 0,
                lastSuccessMs = prev?.lastSuccessMs ?: 0L,
                consecutiveFailures = nextConsecutive,
                badUntilMs = nextBadUntil
            )
            saveToDiskLocked()
        }
    }

    fun markVectorBad(context: Context, vectorId: String) {
        if (vectorId.isBlank() || vectorId.equals("AUTO", true)) return
        init(context)
        val carrier = detectCurrentCarrier(context)
        val key = "$carrier|$vectorId"
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val prev = statsMap[key]
            statsMap[key] = CarrierVectorStat(
                carrierKey = carrier,
                vectorId = vectorId,
                cleanIp = prev?.cleanIp.orEmpty(),
                successes = prev?.successes ?: 0,
                failures = (prev?.failures ?: 0).coerceAtLeast(BAD_FAILURE_THRESHOLD),
                avgLatencyMs = prev?.avgLatencyMs ?: 0,
                lastSuccessMs = prev?.lastSuccessMs ?: 0L,
                consecutiveFailures = (prev?.consecutiveFailures ?: 0).coerceAtLeast(BAD_FAILURE_THRESHOLD),
                badUntilMs = now + BAD_VECTOR_COOLDOWN_MS
            )
            saveToDiskLocked()
        }
    }

    fun isVectorBadForCarrier(
        carrier: String,
        vectorId: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val stat = statsMap["$carrier|$vectorId"] ?: return false
        return stat.badUntilMs > nowMs
    }

    fun getTopVectorIdsForCarrier(carrier: String, limit: Int = 5): List<String> {
        val now = System.currentTimeMillis()
        return statsMap.values
            .filter { it.carrierKey == carrier && it.successes > 0 && it.badUntilMs <= now }
            .sortedByDescending { it.learningScore }
            .take(limit)
            .map { it.vectorId }
    }

    fun getBestCleanIpForCarrier(carrier: String): String {
        val now = System.currentTimeMillis()
        return statsMap.values
            .filter { it.carrierKey == carrier && it.successes > 0 && it.badUntilMs <= now && it.cleanIp.isNotBlank() }
            .sortedByDescending { it.learningScore }
            .firstOrNull()
            ?.cleanIp
            .orEmpty()
    }

    fun getSummary(context: Context): CarrierLearningSummary {
        init(context)
        val (carrier, dbg) = detectCarrierWithDebug(context)
        val now = System.currentTimeMillis()
        val ranked = statsMap.values
            .filter { it.carrierKey == carrier && it.successes > 0 && it.badUntilMs <= now }
            .sortedByDescending { it.learningScore }
        val topLabels = ranked.take(3).map {
            "${it.vectorId} (${it.successRatePct}% • ${it.avgLatencyMs}ms)"
        }
        val bestIp = ranked.firstOrNull { it.cleanIp.isNotBlank() }?.cleanIp.orEmpty()
        return CarrierLearningSummary(
            currentCarrier = carrier,
            carrierDebugTag = dbg,
            topVectors = topLabels,
            bestCleanIp = bestIp,
            totalLearnedEntries = statsMap.size
        )
    }

    fun exportJsonArray(): JSONArray {
        val arr = JSONArray()
        synchronized(lock) {
            statsMap.values.sortedByDescending { it.lastSuccessMs }.take(120).forEach { st ->
                arr.put(
                    JSONObject().apply {
                        put("c", st.carrierKey)
                        put("v", st.vectorId)
                        put("ip", st.cleanIp)
                        put("s", st.successes)
                        put("f", st.failures)
                        put("ms", st.avgLatencyMs)
                        put("t", st.lastSuccessMs)
                        put("cf", st.consecutiveFailures)
                        put("bu", st.badUntilMs)
                    }
                )
            }
        }
        return arr
    }

    fun importJsonArray(context: Context, arr: JSONArray): Int {
        init(context)
        var imported = 0
        synchronized(lock) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val c = o.optString("c", "")
                val v = o.optString("v", "")
                if (c.isBlank() || v.isBlank()) continue
                statsMap["$c|$v"] = CarrierVectorStat(
                    carrierKey = c,
                    vectorId = v,
                    cleanIp = o.optString("ip", ""),
                    successes = o.optInt("s", 0),
                    failures = o.optInt("f", 0),
                    avgLatencyMs = o.optInt("ms", 0),
                    lastSuccessMs = o.optLong("t", 0L),
                    consecutiveFailures = o.optInt("cf", 0),
                    badUntilMs = o.optLong("bu", 0L)
                )
                imported++
            }
            if (imported > 0) saveToDiskLocked()
        }
        return imported
    }

    private fun loadFromDiskLocked(file: File) {
        if (!file.exists()) return
        try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val c = o.optString("c", "")
                val v = o.optString("v", "")
                if (c.isBlank() || v.isBlank()) continue
                statsMap["$c|$v"] = CarrierVectorStat(
                    carrierKey = c,
                    vectorId = v,
                    cleanIp = o.optString("ip", ""),
                    successes = o.optInt("s", 0),
                    failures = o.optInt("f", 0),
                    avgLatencyMs = o.optInt("ms", 0),
                    lastSuccessMs = o.optLong("t", 0L),
                    consecutiveFailures = o.optInt("cf", 0),
                    badUntilMs = o.optLong("bu", 0L)
                )
            }
        } catch (_: Throwable) {
        }
    }

    private fun saveToDiskLocked() {
        val f = dbFile ?: return
        try {
            val arr = JSONArray()
            statsMap.values
                .sortedByDescending { it.lastSuccessMs }
                .take(120)
                .forEach { st ->
                    arr.put(
                        JSONObject().apply {
                            put("c", st.carrierKey)
                            put("v", st.vectorId)
                            put("ip", st.cleanIp)
                            put("s", st.successes)
                            put("f", st.failures)
                            put("ms", st.avgLatencyMs)
                            put("t", st.lastSuccessMs)
                            put("cf", st.consecutiveFailures)
                            put("bu", st.badUntilMs)
                        }
                    )
                }
            f.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Throwable) {
        }
    }
}
