package com.uacspoofer.mobile.engine.download

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class EngineAvailability(
    filesDir: File,
    private val supportedAbisProvider: () -> List<String> = { AbiSupport.currentSupportedAbis() },
    initialManifest: EngineManifest? = null,
) {
    private val enginesRootDir: File = File(filesDir, ENGINES_DIR_NAME)
    @Volatile
    private var manifest: EngineManifest? = initialManifest

    fun updateManifest(newManifest: EngineManifest) {
        manifest = newManifest
    }

    fun isInstalled(id: String): Boolean = installedLibraryFile(id) != null

    fun installedVersion(id: String): String? {
        val resolved = resolveInstalledEntry(id) ?: return null
        return resolved.first
    }

    fun installedLibraryFile(id: String): File? {
        val resolved = resolveInstalledEntry(id) ?: return null
        return resolved.second
    }

    fun requiredDownloadSize(id: String): Long? {
        if (!EngineManifestParser.isSafePathSegment(id)) return null
        val currentManifest = manifest
        val artifact = currentManifest?.findArtifact(id, supportedAbisProvider())
        if (artifact == null) {
            return if (isInstalled(id)) 0L else null
        }
        if (installedVersion(id) == artifact.version && installedLibraryFile(id) != null) {
            return 0L
        }
        val partFile = stagingFile(artifact)
        val existingBytes = if (partFile.isFile) {
            val len = partFile.length()
            if (len in 0L..artifact.sizeBytes) len else 0L
        } else {
            0L
        }
        return (artifact.sizeBytes - existingBytes).coerceAtLeast(0L)
    }

    fun uninstall(id: String): Boolean {
        if (!EngineManifestParser.isSafePathSegment(id)) return false
        val root = engineRootDir(id)
        if (!root.exists()) return false
        return root.deleteRecursively()
    }

    internal fun engineRootDir(id: String): File {
        require(EngineManifestParser.isSafePathSegment(id)) { "Unsafe engine id: $id" }
        return File(enginesRootDir, id)
    }

    internal fun versionDir(id: String, version: String): File {
        require(EngineManifestParser.isSafePathSegment(version)) { "Unsafe version: $version" }
        return File(engineRootDir(id), version)
    }

    internal fun targetLibraryFile(artifact: EngineArtifact): File {
        require(EngineManifestParser.isSafePathSegment(artifact.soName)) { "Unsafe soName: ${artifact.soName}" }
        return File(versionDir(artifact.id, artifact.version), artifact.soName)
    }

    internal fun stagingFile(artifact: EngineArtifact): File {
        require(EngineManifestParser.isSafePathSegment(artifact.soName)) { "Unsafe soName: ${artifact.soName}" }
        val tmpVersionDir = File(File(engineRootDir(artifact.id), TMP_DIR_NAME), artifact.version)
        return File(tmpVersionDir, "${artifact.soName}.part")
    }

    internal fun promoteVerifiedFile(artifact: EngineArtifact, verifiedPartFile: File): File {
        require(verifiedPartFile.isFile) { "Verified part file does not exist: $verifiedPartFile" }
        val engineDir = engineRootDir(artifact.id)
        val destDir = versionDir(artifact.id, artifact.version)
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw IOException("Failed to create engine version directory: $destDir")
        }
        val destFile = targetLibraryFile(artifact)
        moveAtomicallyOrReplace(verifiedPartFile, destFile)

        // Update active_version marker atomically before removing older versions.
        val activeVersionTmp = File(engineDir, ".active_version.tmp")
        val activeVersionFile = File(engineDir, ACTIVE_VERSION_FILE)
        activeVersionTmp.writeText(artifact.version, Charsets.UTF_8)
        moveAtomicallyOrReplace(activeVersionTmp, activeVersionFile)

        // Clean up older version directories and staging directory for this version.
        engineDir.listFiles()?.forEach { child ->
            if (child.isDirectory && child.name != artifact.version && child.name != TMP_DIR_NAME) {
                child.deleteRecursively()
            }
        }
        File(File(engineDir, TMP_DIR_NAME), artifact.version).deleteRecursively()
        val tmpRoot = File(engineDir, TMP_DIR_NAME)
        if (tmpRoot.isDirectory && tmpRoot.list().isNullOrEmpty()) {
            tmpRoot.delete()
        }
        return destFile
    }

    private fun resolveInstalledEntry(id: String): Pair<String, File>? {
        if (!EngineManifestParser.isSafePathSegment(id)) return null
        val engineDir = File(enginesRootDir, id)
        if (!engineDir.isDirectory) return null

        val activeMarker = File(engineDir, ACTIVE_VERSION_FILE)
        if (activeMarker.isFile) {
            val activeVersion = activeMarker.readText(Charsets.UTF_8).trim()
            if (EngineManifestParser.isSafePathSegment(activeVersion)) {
                val activeSo = findSoInVersionDir(File(engineDir, activeVersion))
                if (activeSo != null) {
                    return activeVersion to activeSo
                }
            }
        }

        val versionDirs = engineDir.listFiles()
            ?.filter { it.isDirectory && it.name != TMP_DIR_NAME && !it.name.startsWith(".") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        for (dir in versionDirs) {
            val so = findSoInVersionDir(dir)
            if (so != null) {
                return dir.name to so
            }
        }
        return null
    }

    private fun findSoInVersionDir(dir: File): File? {
        if (!dir.isDirectory) return null
        return dir.listFiles()
            ?.firstOrNull { it.isFile && it.name.endsWith(".so") && it.length() > 0L }
    }

    private fun moveAtomicallyOrReplace(source: File, target: File) {
        val srcPath = source.toPath()
        val dstPath = target.toPath()
        try {
            Files.move(srcPath, dstPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(srcPath, dstPath, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        private const val ENGINES_DIR_NAME = "engines"
        private const val TMP_DIR_NAME = ".tmp"
        private const val ACTIVE_VERSION_FILE = "active_version"
    }
}
