package com.uacspoofer.mobile.engine.direct

import java.util.Base64
import kotlin.random.Random

enum class DirectStrategyKind(val id: String, val displayName: String) {
    FRAGMENT_RANDOM("fragment-random", "Fragment Random"),
    MIXED("mixed", "Mixed"),
    TCP_ONLY("tcp-only", "TCP Only"),
    NOISE("noise", "UDP/QUIC Noise"),
    RECORD_SPLIT("record-split", "Record Split");

    companion object {
        val DEFAULT_ORDER: List<DirectStrategyKind> = listOf(
            FRAGMENT_RANDOM,
            MIXED,
            TCP_ONLY,
            NOISE,
            RECORD_SPLIT,
        )

        fun fromId(id: String): DirectStrategyKind? = entries.firstOrNull { it.id == id }
    }
}

sealed class NoisePayload {
    data class Rand(val minBytes: Int, val maxBytes: Int) : NoisePayload() {
        init {
            require(minBytes in MIN_RAND_BYTES..MAX_RAND_BYTES) {
                "minBytes out of range: $minBytes"
            }
            require(maxBytes in minBytes..MAX_RAND_BYTES) {
                "maxBytes out of range: $maxBytes"
            }
        }

        fun toJson(delayMinMs: Int, delayMaxMs: Int): String =
            """{"rand":"$minBytes-$maxBytes","delay":"$delayMinMs-$delayMaxMs"}"""
    }

    data class Base64Payload(val data: String) : NoisePayload() {
        init {
            require(data.isNotBlank()) { "base64 noise payload must not be blank" }
            val decoded = Base64.getDecoder().decode(data)
            require(decoded.size in MIN_B64_BYTES..MAX_B64_BYTES) {
                "decoded base64 size out of range: ${decoded.size}"
            }
        }

        fun toJson(delayMinMs: Int, delayMaxMs: Int): String =
            """{"base64":"$data","delay":"$delayMinMs-$delayMaxMs"}"""
    }

    companion object {
        const val MIN_RAND_BYTES = 32
        const val MAX_RAND_BYTES = 1280
        const val MIN_B64_BYTES = 16
        const val MAX_B64_BYTES = 512
    }
}

data class NoiseEntry(
    val payload: NoisePayload,
    val delayMinMs: Int,
    val delayMaxMs: Int,
) {
    init {
        require(delayMinMs in MIN_DELAY_MS..MAX_DELAY_MS) {
            "noise delayMinMs out of range: $delayMinMs"
        }
        require(delayMaxMs in delayMinMs..MAX_DELAY_MS) {
            "noise delayMaxMs out of range: $delayMaxMs"
        }
    }

    fun toJson(): String = when (payload) {
        is NoisePayload.Rand -> payload.toJson(delayMinMs, delayMaxMs)
        is NoisePayload.Base64Payload -> payload.toJson(delayMinMs, delayMaxMs)
    }

    companion object {
        const val MIN_DELAY_MS = 2
        const val MAX_DELAY_MS = 40
    }
}

sealed class DirectStrategy {
    abstract val kind: DirectStrategyKind
    val id: String get() = kind.id
    abstract val blockQuic: Boolean

    abstract fun buildTcpOutboundJson(tag: String, sockoptJson: String): String
    abstract fun buildUdpOutboundJson(tag: String, sockoptJson: String): String?

    data class FragmentRandom(
        val lengthMin: Int,
        val lengthMax: Int,
        val delayMinMs: Int,
        val delayMaxMs: Int,
        val maxSplit: Int,
        override val blockQuic: Boolean = false,
    ) : DirectStrategy() {
        override val kind: DirectStrategyKind = DirectStrategyKind.FRAGMENT_RANDOM

        init {
            require(lengthMin in LENGTH_MIN_LOW..LENGTH_MIN_HIGH) { "lengthMin out of range: $lengthMin" }
            require(lengthMax in lengthMin..LENGTH_MAX_HIGH) { "lengthMax out of range: $lengthMax" }
            require(delayMinMs in DELAY_MIN_LOW..DELAY_MIN_HIGH) { "delayMinMs out of range: $delayMinMs" }
            require(delayMaxMs in delayMinMs..DELAY_MAX_HIGH) { "delayMaxMs out of range: $delayMaxMs" }
            require(maxSplit in MAX_SPLIT_LOW..MAX_SPLIT_HIGH) { "maxSplit out of range: $maxSplit" }
        }

        override fun buildTcpOutboundJson(tag: String, sockoptJson: String): String {
            val stage = fragmentJson(
                packets = "tlshello",
                lengths = "$lengthMin-$lengthMax",
                delays = "$delayMinMs-$delayMaxMs",
                maxSplit = maxSplit,
            )
            return """{"tag":"$tag","protocol":"freedom","settings":{},"streamSettings":{"finalmask":{"tcp":[$stage]},$sockoptJson}}"""
        }

        override fun buildUdpOutboundJson(tag: String, sockoptJson: String): String? = null

        companion object {
            const val LENGTH_MIN_LOW = 10
            const val LENGTH_MIN_HIGH = 25
            const val LENGTH_MAX_HIGH = 50
            const val DELAY_MIN_LOW = 1
            const val DELAY_MIN_HIGH = 3
            const val DELAY_MAX_HIGH = 5
            const val MAX_SPLIT_LOW = 4
            const val MAX_SPLIT_HIGH = 12
        }
    }

    data class RecordSplit(
        val lengthMin: Int,
        val lengthMax: Int,
        val delayMinMs: Int,
        val delayMaxMs: Int,
        val maxSplit: Int,
        override val blockQuic: Boolean = false,
    ) : DirectStrategy() {
        override val kind: DirectStrategyKind = DirectStrategyKind.RECORD_SPLIT

        init {
            require(lengthMin in LENGTH_MIN_LOW..LENGTH_MIN_HIGH) { "lengthMin out of range: $lengthMin" }
            require(lengthMax in lengthMin..LENGTH_MAX_HIGH) { "lengthMax out of range: $lengthMax" }
            require(delayMinMs in DELAY_MIN_LOW..DELAY_MIN_HIGH) { "delayMinMs out of range: $delayMinMs" }
            require(delayMaxMs in delayMinMs..DELAY_MAX_HIGH) { "delayMaxMs out of range: $delayMaxMs" }
            require(maxSplit in MAX_SPLIT_LOW..MAX_SPLIT_HIGH) { "maxSplit out of range: $maxSplit" }
        }

        override fun buildTcpOutboundJson(tag: String, sockoptJson: String): String {
            val stage = fragmentJson(
                packets = "1-3",
                lengths = "$lengthMin-$lengthMax",
                delays = "$delayMinMs-$delayMaxMs",
                maxSplit = maxSplit,
            )
            return """{"tag":"$tag","protocol":"freedom","settings":{},"streamSettings":{"finalmask":{"tcp":[$stage]},$sockoptJson}}"""
        }

        override fun buildUdpOutboundJson(tag: String, sockoptJson: String): String? = null

        companion object {
            const val LENGTH_MIN_LOW = 16
            const val LENGTH_MIN_HIGH = 48
            const val LENGTH_MAX_HIGH = 120
            const val DELAY_MIN_LOW = 1
            const val DELAY_MIN_HIGH = 3
            const val DELAY_MAX_HIGH = 5
            const val MAX_SPLIT_LOW = 4
            const val MAX_SPLIT_HIGH = 10
        }
    }

    data class UdpNoise(
        val resetSec: Int,
        val noises: List<NoiseEntry>,
        override val blockQuic: Boolean = false,
    ) : DirectStrategy() {
        override val kind: DirectStrategyKind = DirectStrategyKind.NOISE

        init {
            require(resetSec in RESET_MIN_SEC..RESET_MAX_SEC) { "resetSec out of range: $resetSec" }
            require(noises.size in MIN_ITEMS..MAX_ITEMS) { "noises count out of range: ${noises.size}" }
            require(noises.any { it.payload is NoisePayload.Rand }) { "noises must include rand entry" }
            require(noises.any { it.payload is NoisePayload.Base64Payload }) { "noises must include base64 entry" }
        }

        override fun buildTcpOutboundJson(tag: String, sockoptJson: String): String =
            """{"tag":"$tag","protocol":"freedom","settings":{},"streamSettings":{$sockoptJson}}"""

        override fun buildUdpOutboundJson(tag: String, sockoptJson: String): String =
            noiseOutboundJson(tag, resetSec, noises, sockoptJson)

        companion object {
            const val RESET_MIN_SEC = 18
            const val RESET_MAX_SEC = 45
            const val MIN_ITEMS = 8
            const val MAX_ITEMS = 24
        }
    }

    data class TcpOnly(
        val lengthMin: Int,
        val lengthMax: Int,
        val delayMinMs: Int,
        val delayMaxMs: Int,
        val maxSplit: Int,
    ) : DirectStrategy() {
        override val kind: DirectStrategyKind = DirectStrategyKind.TCP_ONLY
        override val blockQuic: Boolean = true

        init {
            require(lengthMin in FragmentRandom.LENGTH_MIN_LOW..FragmentRandom.LENGTH_MIN_HIGH) {
                "lengthMin out of range: $lengthMin"
            }
            require(lengthMax in lengthMin..FragmentRandom.LENGTH_MAX_HIGH) {
                "lengthMax out of range: $lengthMax"
            }
            require(delayMinMs in FragmentRandom.DELAY_MIN_LOW..FragmentRandom.DELAY_MIN_HIGH) {
                "delayMinMs out of range: $delayMinMs"
            }
            require(delayMaxMs in delayMinMs..FragmentRandom.DELAY_MAX_HIGH) {
                "delayMaxMs out of range: $delayMaxMs"
            }
            require(maxSplit in FragmentRandom.MAX_SPLIT_LOW..FragmentRandom.MAX_SPLIT_HIGH) {
                "maxSplit out of range: $maxSplit"
            }
        }

        override fun buildTcpOutboundJson(tag: String, sockoptJson: String): String {
            val stage = fragmentJson(
                packets = "tlshello",
                lengths = "$lengthMin-$lengthMax",
                delays = "$delayMinMs-$delayMaxMs",
                maxSplit = maxSplit,
            )
            return """{"tag":"$tag","protocol":"freedom","settings":{},"streamSettings":{"finalmask":{"tcp":[$stage]},$sockoptJson}}"""
        }

        override fun buildUdpOutboundJson(tag: String, sockoptJson: String): String? = null
    }

    data class Mixed(
        val helloLengthMin: Int,
        val helloLengthMax: Int,
        val helloDelayMinMs: Int,
        val helloDelayMaxMs: Int,
        val helloMaxSplit: Int,
        val recordLengthMin: Int,
        val recordLengthMax: Int,
        val recordDelayMinMs: Int,
        val recordDelayMaxMs: Int,
        val recordMaxSplit: Int,
        val resetSec: Int,
        val noises: List<NoiseEntry>,
        override val blockQuic: Boolean = false,
    ) : DirectStrategy() {
        override val kind: DirectStrategyKind = DirectStrategyKind.MIXED

        init {
            require(helloLengthMin in FragmentRandom.LENGTH_MIN_LOW..FragmentRandom.LENGTH_MIN_HIGH) {
                "helloLengthMin out of range: $helloLengthMin"
            }
            require(helloLengthMax in helloLengthMin..FragmentRandom.LENGTH_MAX_HIGH) {
                "helloLengthMax out of range: $helloLengthMax"
            }
            require(helloDelayMinMs in FragmentRandom.DELAY_MIN_LOW..FragmentRandom.DELAY_MIN_HIGH) {
                "helloDelayMinMs out of range: $helloDelayMinMs"
            }
            require(helloDelayMaxMs in helloDelayMinMs..FragmentRandom.DELAY_MAX_HIGH) {
                "helloDelayMaxMs out of range: $helloDelayMaxMs"
            }
            require(helloMaxSplit in FragmentRandom.MAX_SPLIT_LOW..FragmentRandom.MAX_SPLIT_HIGH) {
                "helloMaxSplit out of range: $helloMaxSplit"
            }
            require(recordLengthMin in RecordSplit.LENGTH_MIN_LOW..RecordSplit.LENGTH_MIN_HIGH) {
                "recordLengthMin out of range: $recordLengthMin"
            }
            require(recordLengthMax in recordLengthMin..RecordSplit.LENGTH_MAX_HIGH) {
                "recordLengthMax out of range: $recordLengthMax"
            }
            require(recordDelayMinMs in RecordSplit.DELAY_MIN_LOW..RecordSplit.DELAY_MIN_HIGH) {
                "recordDelayMinMs out of range: $recordDelayMinMs"
            }
            require(recordDelayMaxMs in recordDelayMinMs..RecordSplit.DELAY_MAX_HIGH) {
                "recordDelayMaxMs out of range: $recordDelayMaxMs"
            }
            require(recordMaxSplit in RecordSplit.MAX_SPLIT_LOW..RecordSplit.MAX_SPLIT_HIGH) {
                "recordMaxSplit out of range: $recordMaxSplit"
            }
            require(resetSec in UdpNoise.RESET_MIN_SEC..UdpNoise.RESET_MAX_SEC) {
                "resetSec out of range: $resetSec"
            }
            require(noises.size in UdpNoise.MIN_ITEMS..UdpNoise.MAX_ITEMS) {
                "noises count out of range: ${noises.size}"
            }
            require(noises.any { it.payload is NoisePayload.Rand }) { "noises must include rand entry" }
            require(noises.any { it.payload is NoisePayload.Base64Payload }) { "noises must include base64 entry" }
        }

        override fun buildTcpOutboundJson(tag: String, sockoptJson: String): String {
            val stage1 = fragmentJson(
                packets = "tlshello",
                lengths = "$helloLengthMin-$helloLengthMax",
                delays = "$helloDelayMinMs-$helloDelayMaxMs",
                maxSplit = helloMaxSplit,
            )
            val stage2 = fragmentJson(
                packets = "1-3",
                lengths = "$recordLengthMin-$recordLengthMax",
                delays = "$recordDelayMinMs-$recordDelayMaxMs",
                maxSplit = recordMaxSplit,
            )
            return """{"tag":"$tag","protocol":"freedom","settings":{},"streamSettings":{"finalmask":{"tcp":[$stage1,$stage2]},$sockoptJson}}"""
        }

        override fun buildUdpOutboundJson(tag: String, sockoptJson: String): String =
            noiseOutboundJson(tag, resetSec, noises, sockoptJson)
    }

    companion object {
        fun create(kind: DirectStrategyKind, random: Random = Random.Default): DirectStrategy = when (kind) {
            DirectStrategyKind.FRAGMENT_RANDOM -> {
                val lenMin = random.nextInt(FragmentRandom.LENGTH_MIN_LOW, FragmentRandom.LENGTH_MIN_HIGH + 1)
                val lenMax = random.nextInt(maxOf(lenMin + 5, 25), FragmentRandom.LENGTH_MAX_HIGH + 1)
                val dMin = random.nextInt(FragmentRandom.DELAY_MIN_LOW, FragmentRandom.DELAY_MIN_HIGH + 1)
                val dMax = random.nextInt(dMin + 1, FragmentRandom.DELAY_MAX_HIGH + 1)
                val split = random.nextInt(FragmentRandom.MAX_SPLIT_LOW, FragmentRandom.MAX_SPLIT_HIGH + 1)
                FragmentRandom(lenMin, lenMax, dMin, dMax, split)
            }

            DirectStrategyKind.RECORD_SPLIT -> {
                val lenMin = random.nextInt(RecordSplit.LENGTH_MIN_LOW, RecordSplit.LENGTH_MIN_HIGH + 1)
                val lenMax = random.nextInt(maxOf(lenMin + 8, 40), RecordSplit.LENGTH_MAX_HIGH + 1)
                val dMin = random.nextInt(RecordSplit.DELAY_MIN_LOW, RecordSplit.DELAY_MIN_HIGH + 1)
                val dMax = random.nextInt(dMin + 1, RecordSplit.DELAY_MAX_HIGH + 1)
                val split = random.nextInt(RecordSplit.MAX_SPLIT_LOW, RecordSplit.MAX_SPLIT_HIGH + 1)
                RecordSplit(lenMin, lenMax, dMin, dMax, split)
            }

            DirectStrategyKind.NOISE -> {
                val resetSec = random.nextInt(UdpNoise.RESET_MIN_SEC, UdpNoise.RESET_MAX_SEC + 1)
                val count = random.nextInt(UdpNoise.MIN_ITEMS, UdpNoise.MAX_ITEMS + 1)
                UdpNoise(resetSec, sampleNoises(count, random))
            }

            DirectStrategyKind.TCP_ONLY -> {
                val lenMin = random.nextInt(FragmentRandom.LENGTH_MIN_LOW, FragmentRandom.LENGTH_MIN_HIGH + 1)
                val lenMax = random.nextInt(maxOf(lenMin + 5, 25), FragmentRandom.LENGTH_MAX_HIGH + 1)
                val dMin = random.nextInt(FragmentRandom.DELAY_MIN_LOW, FragmentRandom.DELAY_MIN_HIGH + 1)
                val dMax = random.nextInt(dMin + 1, FragmentRandom.DELAY_MAX_HIGH + 1)
                val split = random.nextInt(FragmentRandom.MAX_SPLIT_LOW, FragmentRandom.MAX_SPLIT_HIGH + 1)
                TcpOnly(lenMin, lenMax, dMin, dMax, split)
            }

            DirectStrategyKind.MIXED -> {
                val hMin = random.nextInt(FragmentRandom.LENGTH_MIN_LOW, FragmentRandom.LENGTH_MIN_HIGH + 1)
                val hMax = random.nextInt(maxOf(hMin + 5, 25), FragmentRandom.LENGTH_MAX_HIGH + 1)
                val hdMin = random.nextInt(FragmentRandom.DELAY_MIN_LOW, FragmentRandom.DELAY_MIN_HIGH + 1)
                val hdMax = random.nextInt(hdMin + 1, FragmentRandom.DELAY_MAX_HIGH + 1)
                val hSplit = random.nextInt(FragmentRandom.MAX_SPLIT_LOW, FragmentRandom.MAX_SPLIT_HIGH + 1)

                val rMin = random.nextInt(RecordSplit.LENGTH_MIN_LOW, RecordSplit.LENGTH_MIN_HIGH + 1)
                val rMax = random.nextInt(maxOf(rMin + 8, 40), RecordSplit.LENGTH_MAX_HIGH + 1)
                val rdMin = random.nextInt(RecordSplit.DELAY_MIN_LOW, RecordSplit.DELAY_MIN_HIGH + 1)
                val rdMax = random.nextInt(rdMin + 1, RecordSplit.DELAY_MAX_HIGH + 1)
                val rSplit = random.nextInt(RecordSplit.MAX_SPLIT_LOW, RecordSplit.MAX_SPLIT_HIGH + 1)

                val resetSec = random.nextInt(UdpNoise.RESET_MIN_SEC, UdpNoise.RESET_MAX_SEC + 1)
                val count = random.nextInt(UdpNoise.MIN_ITEMS, 20 + 1)
                Mixed(
                    helloLengthMin = hMin,
                    helloLengthMax = hMax,
                    helloDelayMinMs = hdMin,
                    helloDelayMaxMs = hdMax,
                    helloMaxSplit = hSplit,
                    recordLengthMin = rMin,
                    recordLengthMax = rMax,
                    recordDelayMinMs = rdMin,
                    recordDelayMaxMs = rdMax,
                    recordMaxSplit = rSplit,
                    resetSec = resetSec,
                    noises = sampleNoises(count, random),
                )
            }
        }

        fun create(id: String, random: Random = Random.Default): DirectStrategy =
            create(DirectStrategyKind.fromId(id) ?: DirectStrategyKind.FRAGMENT_RANDOM, random)

        private fun sampleNoises(count: Int, random: Random): List<NoiseEntry> = buildList {
            for (i in 0 until count) {
                val useBase64 = when (i) {
                    0 -> false
                    1 -> true
                    else -> random.nextBoolean()
                }
                val dMin = random.nextInt(NoiseEntry.MIN_DELAY_MS, 15)
                val dMax = random.nextInt(dMin + 1, NoiseEntry.MAX_DELAY_MS + 1)
                val payload = if (useBase64) {
                    val size = random.nextInt(NoisePayload.MIN_B64_BYTES, 256 + 1)
                    val bytes = ByteArray(size).also { random.nextBytes(it) }
                    NoisePayload.Base64Payload(Base64.getEncoder().encodeToString(bytes))
                } else {
                    val minSize = random.nextInt(NoisePayload.MIN_RAND_BYTES, 400)
                    val maxSize = random.nextInt(minSize + 32, NoisePayload.MAX_RAND_BYTES + 1)
                    NoisePayload.Rand(minSize, maxSize)
                }
                add(NoiseEntry(payload, dMin, dMax))
            }
        }

        private fun fragmentJson(packets: String, lengths: String, delays: String, maxSplit: Int): String =
            """{"type":"fragment","settings":{"packets":"$packets","lengths":["$lengths"],"delays":["$delays"],"maxSplit":"$maxSplit"}}"""

        private fun noiseOutboundJson(
            tag: String,
            resetSec: Int,
            noises: List<NoiseEntry>,
            sockoptJson: String,
        ): String {
            val noiseArray = noises.joinToString(",") { it.toJson() }
            return """{"tag":"$tag","protocol":"freedom","settings":{},"streamSettings":{"finalmask":{"udp":[{"type":"noise","settings":{"reset":"$resetSec","noise":[$noiseArray]}}]},$sockoptJson}}"""
        }
    }
}
