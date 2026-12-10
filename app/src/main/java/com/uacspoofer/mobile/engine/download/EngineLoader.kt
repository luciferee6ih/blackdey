package com.uacspoofer.mobile.engine.download

fun interface NativeLibraryLoader {
    fun loadPath(absolutePath: String)
    fun loadLibrary(libShortName: String) {
        System.loadLibrary(libShortName)
    }
}

object SystemNativeLibraryLoader : NativeLibraryLoader {
    override fun loadPath(absolutePath: String) {
        System.load(absolutePath)
    }

    override fun loadLibrary(libShortName: String) {
        System.loadLibrary(libShortName)
    }
}

sealed class EngineLoadResult {
    data class LoadedDownloaded(val absolutePath: String) : EngineLoadResult()
    data class LoadedBundled(val libShortName: String) : EngineLoadResult()
}

class EngineNotInstalledException(
    val engineId: String,
    val soName: String,
    cause: Throwable? = null,
) : UnsatisfiedLinkError("Engine '$engineId' ($soName) is neither downloaded nor bundled in the APK") {
    init {
        if (cause != null) {
            initCause(cause)
        }
    }
}

class EngineLoader(
    private val availability: EngineAvailability,
    private val downloadableEngineIds: Set<String> = EngineDownloadConfig.downloadableEngineIds,
    private val nativeLoader: NativeLibraryLoader = SystemNativeLibraryLoader,
) {
    fun load(engineId: String, soNameOrLibName: String): EngineLoadResult {
        val shortName = toLibraryShortName(soNameOrLibName)
        if (engineId in downloadableEngineIds) {
            val downloadedFile = availability.installedLibraryFile(engineId)
            if (downloadedFile != null && downloadedFile.isFile) {
                nativeLoader.loadPath(downloadedFile.absolutePath)
                return EngineLoadResult.LoadedDownloaded(downloadedFile.absolutePath)
            }
            return try {
                nativeLoader.loadLibrary(shortName)
                EngineLoadResult.LoadedBundled(shortName)
            } catch (e: UnsatisfiedLinkError) {
                throw EngineNotInstalledException(engineId, soNameOrLibName, e)
            }
        }

        nativeLoader.loadLibrary(shortName)
        return EngineLoadResult.LoadedBundled(shortName)
    }

    companion object {
        fun toLibraryShortName(soNameOrLibName: String): String =
            soNameOrLibName.removePrefix("lib").removeSuffix(".so")
    }
}
