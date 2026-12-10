package com.uacspoofer.mobile.engine.download

object EngineDownloadConfig {
    // TODO: Replace OWNER and REPO placeholders with the repository owner and name hosting the manifest.
    const val MANIFEST_URL: String =
        "https://raw.githubusercontent.com/OWNER/REPO/main/engines/manifest.json"

    const val DEFAULT_MAX_MANIFEST_SIZE_BYTES: Long = 2L * 1024L * 1024L
    const val DEFAULT_MAX_ARTIFACT_SIZE_BYTES: Long = 256L * 1024L * 1024L

    /**
     * Engine IDs marked as downloadable (matching `app/engines-downloadable.gradle.kts`).
     *
     * TODO: Populate with the engine IDs that should be resolved from `filesDir/engines/`
     * before falling back to bundled native libraries.
     */
    val downloadableEngineIds: Set<String> = emptySet()
}
