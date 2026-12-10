package com.uacspoofer.mobile.engine.direct.shape

data class ParsedHello(
    val totalLength: Int,
    val recordPayloadLength: Int,
    val handshakeLength: Int,
    val extensionsLengthOffset: Int?,
    val extensionsEndOffset: Int,
    val sniStart: Int?,
    val sniLength: Int,
    val sniHost: String?,
    val hasPaddingExtension: Boolean,
)

object HelloParser {
    private const val RECORD_HEADER_SIZE = 5
    private const val HANDSHAKE_HEADER_SIZE = 4
    private const val CONTENT_TYPE_HANDSHAKE = 0x16
    private const val HANDSHAKE_CLIENT_HELLO = 0x01
    private const val EXT_SNI = 0x0000
    private const val EXT_PADDING = 0x0015
    private const val SNI_HOST_NAME = 0x00

    fun parse(data: ByteArray): ParsedHello? {
        if (data.size < RECORD_HEADER_SIZE + HANDSHAKE_HEADER_SIZE + 38) return null
        if (u8(data, 0) != CONTENT_TYPE_HANDSHAKE) return null

        val verMajor = u8(data, 1)
        val verMinor = u8(data, 2)
        if (verMajor != 0x03 || verMinor > 0x04) return null

        val recordLen = u16(data, 3)
        if (recordLen < HANDSHAKE_HEADER_SIZE + 38) return null
        val totalLen = RECORD_HEADER_SIZE + recordLen
        if (totalLen > data.size) return null

        if (u8(data, 5) != HANDSHAKE_CLIENT_HELLO) return null
        val handshakeLen = u24(data, 6)
        if (handshakeLen < 38) return null
        if (HANDSHAKE_HEADER_SIZE + handshakeLen > recordLen) return null

        val bodyEnd = RECORD_HEADER_SIZE + HANDSHAKE_HEADER_SIZE + handshakeLen
        var pos = RECORD_HEADER_SIZE + HANDSHAKE_HEADER_SIZE

        // ClientVersion (2) + Random (32)
        if (pos + 34 > bodyEnd) return null
        pos += 34

        // SessionID
        if (pos + 1 > bodyEnd) return null
        val sessionIdLen = u8(data, pos)
        pos += 1
        if (pos + sessionIdLen > bodyEnd) return null
        pos += sessionIdLen

        // CipherSuites
        if (pos + 2 > bodyEnd) return null
        val cipherSuitesLen = u16(data, pos)
        pos += 2
        if (cipherSuitesLen % 2 != 0 || pos + cipherSuitesLen > bodyEnd) return null
        pos += cipherSuitesLen

        // CompressionMethods
        if (pos + 1 > bodyEnd) return null
        val compLen = u8(data, pos)
        pos += 1
        if (pos + compLen > bodyEnd) return null
        pos += compLen

        if (pos == bodyEnd) {
            return ParsedHello(
                totalLength = totalLen,
                recordPayloadLength = recordLen,
                handshakeLength = handshakeLen,
                extensionsLengthOffset = null,
                extensionsEndOffset = bodyEnd,
                sniStart = null,
                sniLength = 0,
                sniHost = null,
                hasPaddingExtension = false,
            )
        }

        if (pos + 2 > bodyEnd) return null
        val extensionsLenOffset = pos
        val extensionsLen = u16(data, pos)
        pos += 2
        val extensionsEnd = pos + extensionsLen
        if (extensionsEnd > bodyEnd) return null

        var sniStart: Int? = null
        var sniLength = 0
        var sniHost: String? = null
        var hasPadding = false

        var extPos = pos
        while (extPos < extensionsEnd) {
            if (extPos + 4 > extensionsEnd) return null
            val extType = u16(data, extPos)
            val extLen = u16(data, extPos + 2)
            val extDataStart = extPos + 4
            val extDataEnd = extDataStart + extLen
            if (extDataEnd > extensionsEnd) return null

            if (extType == EXT_SNI && sniStart == null) {
                if (extLen < 2) return null
                val listLen = u16(data, extDataStart)
                val listStart = extDataStart + 2
                val listEnd = listStart + listLen
                if (listEnd > extDataEnd) return null

                var itemPos = listStart
                while (itemPos < listEnd) {
                    if (itemPos + 3 > listEnd) return null
                    val nameType = u8(data, itemPos)
                    val nameLen = u16(data, itemPos + 1)
                    val nameStart = itemPos + 3
                    val nameEnd = nameStart + nameLen
                    if (nameEnd > listEnd) return null
                    if (nameType == SNI_HOST_NAME && nameLen > 0 && sniStart == null) {
                        sniStart = nameStart
                        sniLength = nameLen
                        sniHost = String(data, nameStart, nameLen, Charsets.US_ASCII)
                    }
                    itemPos = nameEnd
                }
            } else if (extType == EXT_PADDING) {
                hasPadding = true
            }

            extPos = extDataEnd
        }

        return ParsedHello(
            totalLength = totalLen,
            recordPayloadLength = recordLen,
            handshakeLength = handshakeLen,
            extensionsLengthOffset = extensionsLenOffset,
            extensionsEndOffset = extensionsEnd,
            sniStart = sniStart,
            sniLength = sniLength,
            sniHost = sniHost,
            hasPaddingExtension = hasPadding,
        )
    }

    private fun u8(data: ByteArray, offset: Int): Int = data[offset].toInt() and 0xFF

    private fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    private fun u24(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 16) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            (data[offset + 2].toInt() and 0xFF)
}
