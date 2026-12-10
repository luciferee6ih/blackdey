package com.uacspoofer.mobile.engine.download

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

fun interface TunnelClientProvider {
    /**
     * Returns an [OkHttpClient] configured to route traffic through the active tunnel when
     * connected, or `null` when disconnected so [EngineDownloader] falls back to a direct client.
     *
     * TODO: Wire to the active tunnel local proxy / socket factory from UacVpnService when integrating.
     */
    fun activeTunnelClientOrNull(): OkHttpClient?
}

enum class DownloadPhase {
    QUEUED,
    DOWNLOADING,
    VERIFYING,
    COMPLETED,
    FAILED,
}

data class DownloadProgress(
    val engineId: String,
    val version: String,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val phase: DownloadPhase,
    val viaTunnel: Boolean,
    val errorMessage: String? = null,
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

class Sha256MismatchException(
    val expected: String,
    val actual: String,
) : IOException("SHA-256 mismatch: expected $expected, got $actual")

class SizeLimitExceededException(
    val limitBytes: Long,
    val actualBytes: Long,
) : IOException("Download exceeded size cap ($actualBytes > $limitBytes bytes)")

class EngineDownloader(
    filesDir: File,
    private val directClient: OkHttpClient = defaultDirectClient(),
    private val tunnelClientProvider: TunnelClientProvider = TunnelClientProvider { null },
    val availability: EngineAvailability = EngineAvailability(filesDir),
    private val maxArtifactSizeBytes: Long = EngineDownloadConfig.DEFAULT_MAX_ARTIFACT_SIZE_BYTES,
    private val maxManifestSizeBytes: Long = EngineDownloadConfig.DEFAULT_MAX_MANIFEST_SIZE_BYTES,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val progressMap = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<String, DownloadProgress>> = progressMap.asStateFlow()

    private val engineMutexes = ConcurrentHashMap<String, Mutex>()

    fun progressFor(engineId: String): Flow<DownloadProgress?> =
        progress.map { it[engineId] }

    suspend fun fetchManifest(manifestUrl: String = EngineDownloadConfig.MANIFEST_URL): EngineManifest =
        withContext(ioDispatcher) {
            val client = tunnelClientProvider.activeTunnelClientOrNull() ?: directClient
            val request = Request.Builder().url(manifestUrl).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code} fetching manifest from $manifestUrl")
                }
                val body = response.body ?: throw IOException("Empty response body for manifest")
                val contentLength = body.contentLength()
                if (contentLength > maxManifestSizeBytes) {
                    throw SizeLimitExceededException(maxManifestSizeBytes, contentLength)
                }
                val bytes = readCappedBytes(body.byteStream(), maxManifestSizeBytes)
                val parsed = EngineManifestParser.parse(bytes.toString(Charsets.UTF_8))
                availability.updateManifest(parsed)
                parsed
            }
        }

    fun downloadFlow(artifact: EngineArtifact): Flow<DownloadProgress> = callbackFlow {
        val job = launch {
            try {
                downloadInternal(artifact) { snapshot ->
                    trySend(snapshot)
                }
                close()
            } catch (t: Throwable) {
                close(t)
            }
        }
        awaitClose { job.cancel() }
    }

    suspend fun download(artifact: EngineArtifact): File =
        downloadInternal(artifact, onProgress = null)

    private suspend fun downloadInternal(
        artifact: EngineArtifact,
        onProgress: ((DownloadProgress) -> Unit)?,
    ): File {
        val mutex = engineMutexes.getOrPut(artifact.id) { Mutex() }
        return mutex.withLock {
            withContext(ioDispatcher) {
                if (artifact.sizeBytes <= 0L) {
                    throw IllegalArgumentException("Artifact sizeBytes must be positive: ${artifact.sizeBytes}")
                }
                if (artifact.sizeBytes > maxArtifactSizeBytes) {
                    throw SizeLimitExceededException(maxArtifactSizeBytes, artifact.sizeBytes)
                }

                val tunnelClient = tunnelClientProvider.activeTunnelClientOrNull()
                val viaTunnel = tunnelClient != null
                val client = tunnelClient ?: directClient

                fun emitProgress(
                    bytesDownloaded: Long,
                    phase: DownloadPhase,
                    errorMessage: String? = null,
                ) {
                    val snapshot = DownloadProgress(
                        engineId = artifact.id,
                        version = artifact.version,
                        bytesDownloaded = bytesDownloaded.coerceAtLeast(0L),
                        totalBytes = artifact.sizeBytes,
                        phase = phase,
                        viaTunnel = viaTunnel,
                        errorMessage = errorMessage,
                    )
                    progressMap.update { current -> current + (artifact.id to snapshot) }
                    onProgress?.invoke(snapshot)
                }

                val partFile = availability.stagingFile(artifact)
                partFile.parentFile?.let { parent ->
                    if (!parent.exists() && !parent.mkdirs()) {
                        throw IOException("Failed to create staging directory: $parent")
                    }
                }

                var existingBytes = if (partFile.isFile) partFile.length() else 0L
                if (existingBytes > artifact.sizeBytes) {
                    partFile.delete()
                    existingBytes = 0L
                }

                emitProgress(existingBytes, DownloadPhase.QUEUED)

                try {
                    if (existingBytes < artifact.sizeBytes) {
                        downloadToPartFile(
                            client = client,
                            artifact = artifact,
                            partFile = partFile,
                            initialOffset = existingBytes,
                            onBytes = { downloaded -> emitProgress(downloaded, DownloadPhase.DOWNLOADING) },
                        )
                    }

                    emitProgress(artifact.sizeBytes, DownloadPhase.VERIFYING)
                    val actualSha = computeSha256(partFile)
                    if (!actualSha.equals(artifact.sha256, ignoreCase = true)) {
                        partFile.delete()
                        throw Sha256MismatchException(artifact.sha256.lowercase(Locale.US), actualSha)
                    }

                    val promoted = availability.promoteVerifiedFile(artifact, partFile)
                    emitProgress(artifact.sizeBytes, DownloadPhase.COMPLETED)
                    promoted
                } catch (t: Throwable) {
                    emitProgress(
                        bytesDownloaded = if (partFile.isFile) partFile.length().coerceAtMost(artifact.sizeBytes) else 0L,
                        phase = DownloadPhase.FAILED,
                        errorMessage = t.message,
                    )
                    throw t
                }
            }
        }
    }

    private suspend fun downloadToPartFile(
        client: OkHttpClient,
        artifact: EngineArtifact,
        partFile: File,
        initialOffset: Long,
        onBytes: (Long) -> Unit,
    ) {
        var offset = initialOffset
        var retriedFromZero = false

        while (true) {
            coroutineContext.ensureActive()
            val reqBuilder = Request.Builder().url(artifact.url).get()
            if (offset > 0L) {
                reqBuilder.header("Range", "bytes=$offset-")
            }
            val response = client.newCall(reqBuilder.build()).execute()
            response.use { resp ->
                if (resp.code == 416 && offset > 0L && !retriedFromZero) {
                    partFile.delete()
                    offset = 0L
                    retriedFromZero = true
                    return@use
                }

                val append: Boolean
                when (resp.code) {
                    206 -> {
                        validateContentRange(resp, offset)
                        append = offset > 0L
                    }
                    200 -> {
                        offset = 0L
                        append = false
                    }
                    else -> throw IOException("HTTP ${resp.code} downloading ${artifact.url}")
                }

                val body = resp.body ?: throw IOException("Empty response body for ${artifact.url}")
                val contentLength = body.contentLength()
                if (contentLength >= 0L && offset + contentLength > artifact.sizeBytes) {
                    partFile.delete()
                    throw SizeLimitExceededException(artifact.sizeBytes, offset + contentLength)
                }

                var totalWritten = offset
                onBytes(totalWritten)
                body.byteStream().use { input ->
                    FileOutputStream(partFile, append).use { output ->
                        val buffer = ByteArray(BUFFER_SIZE_BYTES)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            if (totalWritten + read > artifact.sizeBytes) {
                                output.flush()
                                throw SizeLimitExceededException(artifact.sizeBytes, totalWritten + read)
                            }
                            output.write(buffer, 0, read)
                            totalWritten += read
                            onBytes(totalWritten)
                        }
                        output.flush()
                    }
                }

                if (totalWritten != artifact.sizeBytes) {
                    throw IOException("Incomplete download for ${artifact.id}: got $totalWritten of ${artifact.sizeBytes} bytes")
                }
                return
            }
        }
    }

    private fun validateContentRange(response: Response, expectedStart: Long) {
        val header = response.header("Content-Range") ?: return
        // Expected format: "bytes <start>-<end>/<total>" or "bytes <start>-<end>/*"
        val trimmed = header.trim()
        if (!trimmed.startsWith("bytes ", ignoreCase = true)) {
            throw IOException("Invalid Content-Range header: $header")
        }
        val rangePart = trimmed.substringAfter(" ").substringBefore("/").trim()
        val startStr = rangePart.substringBefore("-", missingDelimiterValue = "")
        val actualStart = startStr.toLongOrNull()
            ?: throw IOException("Unparseable Content-Range start: $header")
        if (actualStart != expectedStart) {
            throw IOException("Server returned range starting at $actualStart, expected $expectedStart")
        }
    }

    private fun readCappedBytes(input: java.io.InputStream, capBytes: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(BUFFER_SIZE_BYTES)
        var total = 0L
        input.use { stream ->
            while (true) {
                val read = stream.read(buf)
                if (read == -1) break
                total += read
                if (total > capBytes) {
                    throw SizeLimitExceededException(capBytes, total)
                }
                out.write(buf, 0, read)
            }
        }
        return out.toByteArray()
    }

    internal fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(BUFFER_SIZE_BYTES)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
    }

    companion object {
        private const val BUFFER_SIZE_BYTES = 16 * 1024

        fun defaultDirectClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
