package com.uacspoofer.mobile.engine.download

import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.util.encoders.Base64

/**
 * Checks the detached Ed25519 signature of `engines.json` against the public key built into the
 * app (`BuildConfig.ENGINES_PUBKEY`, base64 of the raw 32-byte key). The signature file holds the
 * 64-byte signature as base64 text (what `ci/build-engine-libs.sh sign` writes) or raw bytes.
 *
 * With no key in the build, nothing verifies and in-app engine downloads stay off.
 */
class ManifestSignature private constructor(private val key: Ed25519PublicKeyParameters?) {

    /** False when the build carries no (valid) public key: downloads are disabled. */
    val enabled: Boolean get() = key != null

    /** True only when [signature] is a valid Ed25519 signature of exactly [manifest]. */
    fun verify(manifest: ByteArray, signature: ByteArray): Boolean {
        val k = key ?: return false
        val sig = decodeSignature(signature) ?: return false
        return runCatching {
            val signer = Ed25519Signer()
            signer.init(false, k)
            signer.update(manifest, 0, manifest.size)
            signer.verifySignature(sig)
        }.getOrDefault(false)
    }

    /**
     * Verifies, then parses. Throws [EngineDownloadException] with [EngineDownloadException.Reason.DISABLED]
     * when there is no key and [EngineDownloadException.Reason.BAD_SIGNATURE] for a bad signature or a
     * body that is not a manifest.
     */
    fun verifiedManifest(manifest: ByteArray, signature: ByteArray): EngineManifest {
        if (!enabled) throw EngineDownloadException(EngineDownloadException.Reason.DISABLED)
        if (!verify(manifest, signature)) throw EngineDownloadException(EngineDownloadException.Reason.BAD_SIGNATURE)
        return runCatching { EngineManifest.parse(String(manifest, Charsets.UTF_8)) }
            .getOrElse { throw EngineDownloadException(EngineDownloadException.Reason.BAD_SIGNATURE, it.message) }
    }

    companion object {
        const val SIGNATURE_BYTES = 64
        const val KEY_BYTES = 32

        /** [base64Key]: base64 of the raw 32-byte Ed25519 public key; blank or invalid disables. */
        fun fromBase64(base64Key: String?): ManifestSignature {
            val raw = base64Key?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { Base64.decode(it) }.getOrNull() }
            val key = raw?.takeIf { it.size == KEY_BYTES }?.let { runCatching { Ed25519PublicKeyParameters(it, 0) }.getOrNull() }
            return ManifestSignature(key)
        }

        /** Raw 64 bytes, or base64 text of them (surrounding whitespace ignored). */
        internal fun decodeSignature(bytes: ByteArray): ByteArray? {
            // Base64 text of 64 bytes is 88 characters, so exactly 64 bytes can only be the raw form.
            if (bytes.size == SIGNATURE_BYTES) return bytes
            val text = String(bytes, Charsets.US_ASCII).trim()
            if (text.isEmpty() || text.length > 200) return null
            val decoded = runCatching { Base64.decode(text) }.getOrNull() ?: return null
            return decoded.takeIf { it.size == SIGNATURE_BYTES }
        }
    }
}
