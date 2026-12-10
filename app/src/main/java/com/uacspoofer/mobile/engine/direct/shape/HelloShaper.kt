package com.uacspoofer.mobile.engine.direct.shape

import java.io.ByteArrayOutputStream
import kotlin.random.Random

data class ShapedChunk(
    val data: ByteArray,
    val delayBeforeMs: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ShapedChunk) return false
        return delayBeforeMs == other.delayBeforeMs && data.contentEquals(other.data)
    }

    override fun hashCode(): Int = 31 * data.contentHashCode() + delayBeforeMs
}

object HelloShaper {
    private const val RECORD_HEADER_SIZE = 5
    private const val MAX_TLS_RECORD_PAYLOAD = 16_384

    fun shape(
        raw: ByteArray,
        recipe: ShapeRecipe,
        random: Random = Random.Default,
    ): List<ShapedChunk> {
        if (raw.isEmpty()) return emptyList()
        val parsed = HelloParser.parse(raw) ?: return listOf(ShapedChunk(raw.copyOf(), 0))

        val firstRecord = maybePadHello(raw.copyOfRange(0, parsed.totalLength), parsed, recipe)
        val tail = if (raw.size > parsed.totalLength) {
            raw.copyOfRange(parsed.totalLength, raw.size)
        } else {
            ByteArray(0)
        }

        val handshakePayload = firstRecord.copyOfRange(RECORD_HEADER_SIZE, firstRecord.size)
        val sniRelStart = parsed.sniStart?.let { it - RECORD_HEADER_SIZE }
        val sniRelLen = parsed.sniLength

        val framed = fragmentRecords(
            handshakePayload = handshakePayload,
            origVerHi = firstRecord[1],
            origVerLo = firstRecord[2],
            sniRelStart = sniRelStart,
            sniRelLen = sniRelLen,
            recipe = recipe,
        )

        val wireBytes = if (tail.isEmpty()) framed.bytes else framed.bytes + tail
        val cuts = computeTcpCuts(
            totalSize = wireBytes.size,
            sniStartWire = framed.sniStartWire,
            sniMidWire = framed.sniMidWire,
            sniEndWire = framed.sniEndWire,
            recipe = recipe,
            random = random,
        )

        val boundaries = listOf(0) + cuts + listOf(wireBytes.size)
        return List(boundaries.size - 1) { idx ->
            val slice = wireBytes.copyOfRange(boundaries[idx], boundaries[idx + 1])
            val delay = if (idx == 0) 0 else pickDelayMs(recipe.delayMinMs, recipe.delayMaxMs, random)
            ShapedChunk(slice, delay)
        }
    }

    private fun maybePadHello(
        record: ByteArray,
        parsed: ParsedHello,
        recipe: ShapeRecipe,
    ): ByteArray {
        val extLenOffset = parsed.extensionsLengthOffset ?: return record
        if (recipe.paddingBytes <= 0 || parsed.hasPaddingExtension) return record

        val maxExtra = MAX_TLS_RECORD_PAYLOAD - parsed.recordPayloadLength
        if (maxExtra <= 4) return record
        val padLen = minOf(recipe.paddingBytes, maxExtra - 4)
        val delta = 4 + padLen

        val out = ByteArray(record.size + delta)
        val insertAt = parsed.extensionsEndOffset
        System.arraycopy(record, 0, out, 0, insertAt)
        out[insertAt] = 0x00
        out[insertAt + 1] = 0x15
        out[insertAt + 2] = ((padLen shr 8) and 0xFF).toByte()
        out[insertAt + 3] = (padLen and 0xFF).toByte()
        // Zero-filled padding bytes sit at insertAt + 4 .. insertAt + delta - 1
        if (insertAt < record.size) {
            System.arraycopy(record, insertAt, out, insertAt + delta, record.size - insertAt)
        }

        writeU16(out, 3, parsed.recordPayloadLength + delta)
        writeU24(out, 6, parsed.handshakeLength + delta)
        val prevExtLen = ((record[extLenOffset].toInt() and 0xFF) shl 8) or
            (record[extLenOffset + 1].toInt() and 0xFF)
        writeU16(out, extLenOffset, prevExtLen + delta)
        return out
    }

    private data class FramedRecords(
        val bytes: ByteArray,
        val sniStartWire: Int?,
        val sniMidWire: Int?,
        val sniEndWire: Int?,
    )

    private fun fragmentRecords(
        handshakePayload: ByteArray,
        origVerHi: Byte,
        origVerLo: Byte,
        sniRelStart: Int?,
        sniRelLen: Int,
        recipe: ShapeRecipe,
    ): FramedRecords {
        val count = recipe.recordFragments.coerceIn(1, handshakePayload.size)
        val cuts = computeRecordCuts(handshakePayload.size, count, sniRelStart, sniRelLen)
        val bounds = listOf(0) + cuts + listOf(handshakePayload.size)

        val out = ByteArrayOutputStream(handshakePayload.size + (bounds.size - 1) * RECORD_HEADER_SIZE)
        val sliceWireOffsets = IntArray(bounds.size - 1)

        for (i in 0 until bounds.size - 1) {
            val start = bounds[i]
            val end = bounds[i + 1]
            val len = end - start
            sliceWireOffsets[i] = out.size()

            val verHi: Byte
            val verLo: Byte
            if (i == 0 && recipe.firstRecordVersion != null) {
                verHi = ((recipe.firstRecordVersion shr 8) and 0xFF).toByte()
                verLo = (recipe.firstRecordVersion and 0xFF).toByte()
            } else {
                verHi = origVerHi
                verLo = origVerLo
            }

            out.write(0x16)
            out.write(verHi.toInt() and 0xFF)
            out.write(verLo.toInt() and 0xFF)
            out.write((len shr 8) and 0xFF)
            out.write(len and 0xFF)
            out.write(handshakePayload, start, len)
        }

        fun mapHsToWire(hsOffset: Int): Int? {
            for (i in 0 until bounds.size - 1) {
                val s = bounds[i]
                val e = bounds[i + 1]
                if (hsOffset in s..e) {
                    return sliceWireOffsets[i] + RECORD_HEADER_SIZE + (hsOffset - s)
                }
            }
            return null
        }

        val sniStartWire = if (sniRelStart != null && sniRelLen > 0) mapHsToWire(sniRelStart) else null
        val sniMidWire = if (sniRelStart != null && sniRelLen > 0) mapHsToWire(sniRelStart + sniRelLen / 2) else null
        val sniEndWire = if (sniRelStart != null && sniRelLen > 0) mapHsToWire(sniRelStart + sniRelLen) else null

        return FramedRecords(out.toByteArray(), sniStartWire, sniMidWire, sniEndWire)
    }

    private fun computeRecordCuts(
        hsSize: Int,
        fragments: Int,
        sniRelStart: Int?,
        sniRelLen: Int,
    ): List<Int> {
        if (fragments <= 1 || hsSize <= 1) return emptyList()
        val chosen = sortedSetOf<Int>()

        if (sniRelStart != null && sniRelLen > 0) {
            val sniMid = (sniRelStart + sniRelLen / 2).coerceIn(1, hsSize - 1)
            val sniStart = sniRelStart.coerceIn(1, hsSize - 1)
            val sniEnd = (sniRelStart + sniRelLen).coerceIn(1, hsSize - 1)
            when (fragments) {
                2 -> chosen += sniMid
                3 -> {
                    chosen += sniStart
                    chosen += sniMid
                    if (chosen.size < 2) chosen += sniEnd
                }
                else -> {
                    chosen += sniStart
                    chosen += sniMid
                    chosen += sniEnd
                }
            }
        }

        var step = 1
        while (chosen.size < fragments - 1 && step < fragments * 2) {
            val pt = ((hsSize.toLong() * step) / fragments).toInt().coerceIn(1, hsSize - 1)
            chosen += pt
            step++
        }
        return chosen.take(fragments - 1)
    }

    private fun computeTcpCuts(
        totalSize: Int,
        sniStartWire: Int?,
        sniMidWire: Int?,
        sniEndWire: Int?,
        recipe: ShapeRecipe,
        random: Random,
    ): List<Int> {
        if (totalSize <= 1) return emptyList()
        val rawCuts = when (recipe.splitMode) {
            SplitMode.NONE -> emptyList()
            SplitMode.SNI_MID -> listOf(sniMidWire ?: (totalSize / 2))
            SplitMode.FIRST_BYTE_PLUS_SNI -> listOf(1, sniMidWire ?: (totalSize / 2))
            SplitMode.SNI_BRACKET -> {
                val base = listOfNotNull(sniStartWire, sniMidWire, sniEndWire)
                base.ifEmpty { listOf(totalSize / 4, totalSize / 2, (totalSize * 3) / 4) }
            }
            SplitMode.SMALL_CHUNKS -> {
                val minB = recipe.chunkMinBytes.coerceAtLeast(1)
                val maxB = recipe.chunkMaxBytes.coerceAtLeast(minB)
                val maxChunks = recipe.maxChunks.coerceAtLeast(2)
                val cuts = mutableListOf<Int>()
                var pos = 0
                while (cuts.size < maxChunks - 1) {
                    val step = if (minB == maxB) minB else random.nextInt(minB, maxB + 1)
                    val next = pos + step
                    if (next >= totalSize) break
                    cuts += next
                    pos = next
                }
                cuts
            }
        }
        return rawCuts.asSequence()
            .filter { it in 1 until totalSize }
            .distinct()
            .sorted()
            .toList()
    }

    private fun pickDelayMs(minMs: Int, maxMs: Int, random: Random): Int {
        if (maxMs <= 0) return 0
        val lo = minMs.coerceAtLeast(0)
        val hi = maxMs.coerceAtLeast(lo)
        return if (lo == hi) lo else random.nextInt(lo, hi + 1)
    }

    private fun writeU16(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = ((value shr 8) and 0xFF).toByte()
        buf[offset + 1] = (value and 0xFF).toByte()
    }

    private fun writeU24(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = ((value shr 16) and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
        buf[offset + 2] = (value and 0xFF).toByte()
    }
}
