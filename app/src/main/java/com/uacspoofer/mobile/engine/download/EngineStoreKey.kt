package com.uacspoofer.mobile.engine.download

import android.content.Context
import com.uacspoofer.mobile.engine.foxy.CredentialKeys
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * The key downloaded engines are encrypted with ([EngineCipher]): 32 random bytes, stored only
 * wrapped by an AES-GCM key that never leaves the Android Keystore, in
 * `noBackupFilesDir/engines/store.key` (never in a backup). One Keystore operation unwraps it, then
 * the library is decrypted in software in chunks.
 *
 * The app process makes the key on the first download; engine host processes (same UID) only
 * read it. When the Keystore key is gone (backup restored on another phone, Keystore reset) the
 * wrapped key cannot be opened: the app process makes a new key, engines encrypted with the old
 * one fail to decrypt at their next start and are treated as damaged (removed, downloaded again).
 */
object EngineStoreKey {
    /** New alias for this feature only; existing aliases are untouched. */
    private const val ALIAS = "blackdey_engine_store_v1"
    const val FILE = "store.key"
    private const val IV_BYTES = 12

    @Volatile private var cached: ByteArray? = null
    private val lock = Any()

    private fun file(context: Context): File =
        File(File(context.applicationContext.noBackupFilesDir, EngineLibraryStore.DIR), FILE)

    /** The data key; made (and wrapped) when [create] and none exists yet. */
    fun dataKey(context: Context, create: Boolean = true): ByteArray {
        cached?.let { return it.copyOf() }
        synchronized(lock) {
            cached?.let { return it.copyOf() }
            val f = file(context)
            val opened = if (f.isFile) {
                runCatching { unwrap(f.readBytes()) }.getOrElse { error ->
                    // Only the app process (create) starts over; a host never replaces the key.
                    if (!create) throw error
                    f.delete()
                    null
                }
            } else null
            val key = if (opened != null) {
                opened
            } else {
                check(create) { "engine store key missing" }
                val fresh = ByteArray(32).also { SecureRandom().nextBytes(it) }
                f.parentFile?.mkdirs()
                val tmp = File(f.path + ".tmp")
                tmp.writeBytes(wrap(fresh))
                if (!tmp.renameTo(f)) {
                    tmp.delete()
                    throw IllegalStateException("could not save the engine store key")
                }
                fresh
            }
            cached = key
            return key.copyOf()
        }
    }

    /** Forgets an unreadable key (the caller removes the engines it encrypted). */
    fun reset(context: Context) {
        synchronized(lock) {
            cached = null
            file(context).delete()
        }
    }

    private fun wrap(key: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, CredentialKeys.get(ALIAS, create = true))
        return cipher.iv + cipher.doFinal(key)
    }

    private fun unwrap(bytes: ByteArray): ByteArray {
        check(bytes.size > IV_BYTES) { "engine store key file is damaged" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, CredentialKeys.get(ALIAS, create = false), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        val key = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
        check(key.size == 32) { "engine store key has the wrong size" }
        return key
    }
}
