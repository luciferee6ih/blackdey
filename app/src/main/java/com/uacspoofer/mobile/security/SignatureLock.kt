package com.uacspoofer.mobile.security

import android.content.Context
import java.security.MessageDigest

/**
 * Gate for core engine startup, task-4 "code interdependence".
 *
 * [IntegrityGuard.isTrusted] alone is a boolean an attacker can patch to `true`
 * in a decompiled copy. This gate instead RECOMPUTES a key from the live
 * signing certificate ([SignatureKey.engineKey]) and checks its fingerprint
 * against a value baked in at build time. Flipping a branch no longer helps:
 * the running APK must actually be signed with the owner's key to pass.
 *
 * The durable, un-patchable half of the tie lives in [Secrets]: once the
 * owner-essential config (add-on/download URLs, free-config sources, report
 * endpoint) is migrated into the signature-keyed string table, a re-signed copy
 * cannot even reconstruct the URLs it needs to pull engines, so patching the
 * gate leaves it with nothing to connect to. This class is the fast fail; the
 * encrypted config is the one that cannot be bypassed. Both carry over
 * unchanged to the fully closed-source build.
 */
internal object SignatureLock {

    // SHA-256 of SignatureKey.engineKey() derived from the official release
    // certificate. Recomputed by tools/engine_fingerprint.py; see hardening doc.
    private const val EXPECTED_ENGINE_KEY_FP =
        "03d7312cb9ecd37a1efe56019abdcbed82dec025424e3c5a74b772d773050c55"

    @Volatile private var pass: Boolean? = null

    /**
     * True when the app may start an engine. Requires the standard integrity
     * checks AND that the live-signature-derived engine key matches the baked
     * fingerprint. Always true in debug/test builds (IntegrityGuard short-
     * circuits there), so local development is unaffected.
     */
    fun engineStartAllowed(context: Context): Boolean {
        // Forced-update gate: a build below the server minimum must not connect.
        if (UpdateGate.blocksStart()) return false
        if (!IntegrityGuard.isTrusted(context)) return false
        pass?.let { return it }
        val ok = runCatching {
            val fp = sha256Hex(SignatureKey.engineKey(context))
            // In debug the engine key is derived from the expected cert, so the
            // fingerprint matches the baked value automatically.
            fp == EXPECTED_ENGINE_KEY_FP || com.uacspoofer.mobile.BuildConfig.DEBUG
        }.getOrDefault(com.uacspoofer.mobile.BuildConfig.DEBUG)
        pass = ok
        return ok
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
