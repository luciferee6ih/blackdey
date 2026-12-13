package com.uacspoofer.mobile.engine.download

import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.util.encoders.Base64
import java.security.MessageDigest
import java.security.SecureRandom

/** Throwaway Ed25519 keys made inside the tests; nothing here is a real signing key. */
internal class TestKeys {
    private val pair = Ed25519KeyPairGenerator().apply { init(Ed25519KeyGenerationParameters(SecureRandom())) }.generateKeyPair()
    val private = pair.private as Ed25519PrivateKeyParameters
    val public = pair.public as Ed25519PublicKeyParameters

    val publicBase64: String get() = Base64.toBase64String(public.encoded)

    fun sign(data: ByteArray): ByteArray = Ed25519Signer().run {
        init(true, private)
        update(data, 0, data.size)
        generateSignature()
    }

    fun signBase64(data: ByteArray): ByteArray = Base64.toBase64String(sign(data)).toByteArray(Charsets.US_ASCII)

    companion object {
        fun sha256(bytes: ByteArray): String = FileCheck.hex(MessageDigest.getInstance("SHA-256").digest(bytes))

        fun manifestJson(serial: Long, vararg entries: String): String =
            """{"schema":1,"serial":$serial,"version":"1.0.5","engines":[${entries.joinToString(",")}]}"""

        fun entryJson(
            id: String,
            bytes: ByteArray,
            abi: String = "arm64-v8a",
            version: String = "1.0",
            lib: String = "lib$id.so",
            urls: List<String> = emptyList(),
        ): String =
            """{"id":"$id","version":"$version","abi":"$abi","lib":"$lib","file":"blackdey-engine-$id-$abi-$version.so",""" +
                """"size":${bytes.size},"sha256":"${sha256(bytes)}","urls":[${urls.joinToString(",") { "\"$it\"" }}]}"""
    }
}
