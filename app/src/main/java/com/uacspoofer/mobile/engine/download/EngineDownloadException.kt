package com.uacspoofer.mobile.engine.download

/**
 * A failure of the in-app engine download or check. [reason] is what the screen turns into a
 * sentence (Persian source text, English through the app's i18n table); [detail] is for the log.
 */
class EngineDownloadException(val reason: Reason, val detail: String? = null) :
    Exception(reason.name + (detail?.let { ": $it" } ?: "")) {

    enum class Reason {
        /** The build has no manifest public key: in-app downloads are off. */
        DISABLED,
        /** No mirror served a manifest (and there is no cached one). */
        NO_MANIFEST,
        /** The manifest signature did not verify, or the signed body is not a manifest. */
        BAD_SIGNATURE,
        /** The manifest is older than one already accepted (replay / rollback). */
        STALE_MANIFEST,
        /** The manifest has no library of this engine for this device's ABI. */
        NOT_IN_MANIFEST,
        /** Every mirror answered 404 for the file. */
        NOT_PUBLISHED,
        /** Every mirror failed (network, server errors, block pages). */
        ALL_MIRRORS_FAILED,
        /** The bytes on disk are not the size the manifest gives. */
        SIZE_MISMATCH,
        /** The bytes on disk do not hash to the manifest's SHA-256. */
        HASH_MISMATCH,
        /** The file is larger than allowed. */
        TOO_LARGE,
        /** Could not write the file. */
        STORAGE,
        /** On mobile data and the user has not agreed to download there. */
        NEEDS_CONSENT,
        /** The user stopped it. */
        CANCELLED,
    }
}
