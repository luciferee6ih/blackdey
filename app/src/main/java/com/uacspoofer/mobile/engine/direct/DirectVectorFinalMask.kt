package com.uacspoofer.mobile.engine.direct

import com.uacspoofer.mobile.engine.direct.dpi.BypassVector

internal object DirectVectorFinalMask {
    data class Stage(
        val packets: String,
        val lengths: List<String>,
        val delays: List<String>,
        val maxSplit: Int,
    ) {
        fun toJson(): String {
            val lenArr = lengths.joinToString(",") { "\"${q(it)}\"" }
            val delArr = delays.joinToString(",") { "\"${q(it)}\"" }
            return """{"type":"fragment","settings":{"packets":"${q(packets)}","lengths":[$lenArr],"delays":[$delArr],"maxSplit":"$maxSplit"}}"""
        }

        private fun q(v: String) = v.replace("\\", "\\\\").replace("\"", "\\\"")
    }

    fun toStages(vector: BypassVector): List<Stage> {
        if (vector.family.equals("DIRECT", ignoreCase = true) ||
            vector.vectorId.equals("VEC-00", ignoreCase = true)
        ) {
            return emptyList()
        }

        if (vector.fragSliceMin > 0 && vector.fragSliceMax >= vector.fragSliceMin) {
            val len = if (vector.fragSliceMin == vector.fragSliceMax) {
                vector.fragSliceMin.toString()
            } else {
                "${vector.fragSliceMin}-${vector.fragSliceMax}"
            }
            val del = if (vector.fragDelayMinMs == vector.fragDelayMaxMs) {
                vector.fragDelayMinMs.toString()
            } else {
                "${vector.fragDelayMinMs}-${vector.fragDelayMaxMs}"
            }
            return buildList {
                add(Stage("tlshello", listOf(len), listOf(del), if (vector.fragFlights > 1) 16 else 14))
                if (vector.fragFlights > 1) {
                    add(Stage("1-${vector.fragFlights}", listOf(len), listOf(del), 14))
                }
            }
        }

        when (vector.recordEnvelope) {
            "rfc_dot_keyshare_4rec" -> {
                val firstDelay = if (vector.hybridMode == "cwnd_token_bucket") "1-3" else "0"
                val secondLen = if (vector.uplinkMssClamp in 1..1050) "48-112" else "80-160"
                return listOf(
                    Stage("tlshello", listOf("6", "98", "48-96"), listOf(firstDelay), 7),
                    Stage("1-2", listOf(secondLen), listOf("1-2"), 6),
                )
            }
            "sni_dot_3rec" -> {
                return listOf(Stage("tlshello", listOf("16-32", "48-96"), listOf("0"), 6))
            }
            "sni_mid_2rec" -> {
                val delay = if (vector.uplinkOobShield) "1-2" else "0"
                return listOf(Stage("tlshello", listOf("24-48", "48-96"), listOf(delay), 6))
            }
            "fibonacci_7rec" -> {
                return listOf(Stage("tlshello", listOf("8", "13", "21", "34", "55", "89"), listOf("0"), 7))
            }
        }

        if (vector.fragFlights > 1) {
            val firstLen = if (vector.uplinkMssClamp in 1..1000) "12-32" else "16-48"
            val firstDelay = if (vector.coalesceFlight2) "0" else "1-2"
            return listOf(
                Stage("tlshello", listOf(firstLen), listOf(firstDelay), 10),
                Stage("1-${vector.fragFlights}", listOf("48-128"), listOf("1-3"), 8),
            )
        }

        when (vector.hybridMode) {
            "phantom_seam_oob" -> return listOf(Stage("tlshello", listOf("12-24", "48-96"), listOf("1-3"), 8))
            "sni_microcell_pincer" -> return listOf(Stage("tlshello", listOf("8-16", "24-48"), listOf("1-2"), 10))
            "chameleon_interleave" -> return listOf(Stage("tlshello", listOf("16-36", "48-96"), listOf("0"), 8))
        }

        val firstSlice = when (vector.preamble) {
            "2xzero" -> "10"
            "4xzero" -> "20"
            else -> "6"
        }
        val secondSlice = when (vector.urgentMode) {
            "mid_host" -> "112"
            "dual" -> "48"
            "sni_len" -> "88"
            "triple" -> "48"
            "cipher_pivot" -> "36"
            else -> "98"
        }
        val tailSlice = if (vector.forwardCuts.any { it >= 500 }) "64-128" else "40-80"
        val delay = if (vector.coalesceFlight2) "0" else "1-2"
        return listOf(Stage("tlshello", listOf(firstSlice, secondSlice, tailSlice), listOf(delay), 7))
    }

    fun toXrayStages(vector: BypassVector): List<String> = toStages(vector).map { it.toJson() }

    fun toFinalmaskJson(vector: BypassVector): String {
        val stages = toStages(vector)
        if (stages.isEmpty()) return ""
        return """{"tcp":[${stages.joinToString(",") { it.toJson() }}]}"""
    }
}
