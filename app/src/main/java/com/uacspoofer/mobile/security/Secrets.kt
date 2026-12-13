package com.uacspoofer.mobile.security

import android.content.Context
import android.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Runtime decryptor for strings that must not sit readable in the APK
 * (owner-linking URLs, control-plane endpoints, config sources).
 *
 * Ciphertext is produced at authoring time by tools/encrypt_strings.py and
 * stored base64 in [EncryptedStrings]. The key comes from [SignatureKey], i.e.
 * from the APK's live signing certificate, so a re-signed copy decrypts to
 * garbage.
 *
 * Cipher: XOR with a keystream of HMAC-SHA256(key, counterBlock) blocks. It is
 * symmetric (encrypt == decrypt), needs no provider beyond the JDK Mac, works
 * on minSdk 24, and — critically — is keyed, so being open-source does not
 * reveal the plaintext.
 *
 * Decrypted values are cached in memory only, never written back to disk.
 */
internal object Secrets {

    private val cache = HashMap<String, String>()

    /** Decrypt the value registered under [id], or "" if it is missing/undecryptable. */
    fun get(context: Context, id: String): String {
        cache[id]?.let { return it }
        val cipherB64 = EncryptedStrings.TABLE[id] ?: return ""
        val plain = runCatching {
            val cipher = Base64.decode(cipherB64, Base64.NO_WRAP)
            String(xor(cipher, SignatureKey.stringKey(context)), Charsets.UTF_8)
        }.getOrDefault("")
        if (plain.isNotEmpty()) cache[id] = plain
        return plain
    }

    private fun xor(data: ByteArray, key: ByteArray): ByteArray {
        val ks = keystream(key, data.size)
        val out = ByteArray(data.size)
        for (i in data.indices) out[i] = (data[i].toInt() xor ks[i].toInt()).toByte()
        return out
    }

    private fun keystream(key: ByteArray, n: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        val out = ByteArray(n)
        var filled = 0
        var counter = 0L
        val block = ByteArray(8)
        while (filled < n) {
            for (i in 0 until 8) block[i] = (counter ushr (8 * (7 - i))).toByte()
            val digest = mac.doFinal(block)
            val take = minOf(digest.size, n - filled)
            System.arraycopy(digest, 0, out, filled, take)
            filled += take
            counter++
        }
        return out
    }
}
