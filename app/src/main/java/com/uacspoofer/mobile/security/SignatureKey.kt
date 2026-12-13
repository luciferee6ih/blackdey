package com.uacspoofer.mobile.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.uacspoofer.mobile.BuildConfig
import java.security.MessageDigest

/**
 * The app's single root of trust: a 256-bit key derived from the APK's live
 * signing certificate.
 *
 * Why this survives even though the source is open: the source tells an
 * attacker HOW the key is derived, but not the key itself. The input is the
 * SHA-256 of whatever certificate actually signed the running APK. Only the
 * owner holds the private key for the official certificate
 * (BB:0A:4F:E8:DC:...:7E:ED), so a lifted-and-rebuilt copy is signed with a
 * different certificate, derives a different key, and every string it tries to
 * decrypt and every engine it tries to start comes out wrong.
 *
 * At authoring time we derive the same key from the known certificate SHA-256
 * (BuildConfig.SIGNING_CERT_SHA256) and encrypt the secret strings with it;
 * see tools/encrypt_strings.py.
 */
internal object SignatureKey {

    /** Domain-separation tag baked into every key; bump to rotate all ciphertext. */
    private const val STRING_TAG = "Blackdey-str-v1"
    private const val ENGINE_TAG = "Blackdey-eng-v1"

    @Volatile private var runtimeCertHex: String? = null
    @Volatile private var resolved = false

    /**
     * SHA-256 (lowercase hex, no colons) of the certificate that signed the
     * running APK, or the compile-time expected value when the platform query
     * fails (so unit tests and odd OEMs still function). Cached.
     */
    private fun certHex(context: Context): String {
        // Debug builds (and JVM unit tests) are signed with a throwaway key, so
        // bind to the compile-time expected certificate instead — the same value
        // the authoring tool encrypts against. A debuggable *release* can't reach
        // here: IntegrityGuard refuses to run one.
        if (BuildConfig.DEBUG) return expectedHex()
        if (resolved) return runtimeCertHex ?: expectedHex()
        val live = runCatching { liveSigningDigest(context.applicationContext) }.getOrNull()
        runtimeCertHex = live
        resolved = true
        return live ?: expectedHex()
    }

    private fun expectedHex(): String =
        BuildConfig.SIGNING_CERT_SHA256.replace(":", "").lowercase()

    @Suppress("DEPRECATION")
    private fun liveSigningDigest(context: Context): String? {
        val pm = context.packageManager
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signing = info.signingInfo ?: return null
            if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
        } else {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
        } ?: return null
        val md = MessageDigest.getInstance("SHA-256")
        // Use the first certificate; the integrity check already enforces that
        // the expected certificate is present.
        return signatures.firstOrNull()?.let { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }

    /** 32-byte key for string/URL decryption, bound to the live certificate. */
    fun stringKey(context: Context): ByteArray = deriveKey(certHex(context), STRING_TAG)

    /** 32-byte key gating engine startup, bound to the live certificate. */
    fun engineKey(context: Context): ByteArray = deriveKey(certHex(context), ENGINE_TAG)

    private fun deriveKey(certHex: String, tag: String): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(hexToBytes(certHex))
        md.update(tag.toByteArray(Charsets.UTF_8))
        return md.digest()
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
        val n = clean.length / 2
        val out = ByteArray(n)
        for (i in 0 until n) {
            out[i] = ((Character.digit(clean[i * 2], 16) shl 4) +
                Character.digit(clean[i * 2 + 1], 16)).toByte()
        }
        return out
    }
}
