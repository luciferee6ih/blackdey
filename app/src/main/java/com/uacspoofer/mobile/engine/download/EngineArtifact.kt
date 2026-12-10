package com.uacspoofer.mobile.engine.download

import android.os.Build
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

data class EngineArtifact(
    val id: String,
    val abi: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long,
    val soName: String,
    val version: String,
)

data class EngineManifest(
    val schemaVersion: Int = 1,
    val artifacts: List<EngineArtifact>,
) {
    fun findArtifact(id: String, supportedAbis: List<String> = AbiSupport.currentSupportedAbis()): EngineArtifact? {
        val candidates = artifacts.filter { it.id == id }
        if (candidates.isEmpty()) return null
        for (abi in supportedAbis) {
            val match = candidates.firstOrNull { it.abi == abi }
            if (match != null) return match
        }
        return null
    }
}

class ManifestParseException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

object EngineManifestParser {
    private val sha256Regex = Regex("^[0-9a-fA-F]{64}$")

    fun parse(json: String): EngineManifest {
        if (json.isBlank()) {
            throw ManifestParseException("Manifest JSON is empty")
        }
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw ManifestParseException("Invalid manifest JSON", e)
        }

        val schemaVersion = if (root.has("schemaVersion")) {
            val v = root.optInt("schemaVersion", -1)
            if (v <= 0) throw ManifestParseException("Invalid schemaVersion: $v")
            v
        } else {
            1
        }

        val artifactsArray: JSONArray = root.optJSONArray("artifacts")
            ?: throw ManifestParseException("Manifest missing 'artifacts' array")

        val artifacts = ArrayList<EngineArtifact>(artifactsArray.length())
        for (i in 0 until artifactsArray.length()) {
            val obj = artifactsArray.optJSONObject(i)
                ?: throw ManifestParseException("Artifact at index $i is not a JSON object")
            artifacts += parseArtifact(obj, i)
        }
        return EngineManifest(schemaVersion = schemaVersion, artifacts = artifacts)
    }

    private fun parseArtifact(obj: JSONObject, index: Int): EngineArtifact {
        val id = requireSafeSegment(obj, "id", index)
        val abi = requireSafeSegment(obj, "abi", index)
        val url = requireHttpUrl(obj, "url", index)
        val sha256Raw = requireNonBlank(obj, "sha256", index)
        if (!sha256Regex.matches(sha256Raw)) {
            throw ManifestParseException("Invalid sha256 at artifact index $index")
        }
        val sizeBytes = if (obj.has("sizeBytes") && !obj.isNull("sizeBytes")) {
            obj.optLong("sizeBytes", -1L)
        } else {
            -1L
        }
        if (sizeBytes <= 0L) {
            throw ManifestParseException("Invalid sizeBytes at artifact index $index: $sizeBytes")
        }
        val soName = requireSafeSegment(obj, "soName", index)
        if (!soName.endsWith(".so")) {
            throw ManifestParseException("Invalid soName at artifact index $index: $soName")
        }
        val version = requireSafeSegment(obj, "version", index)

        return EngineArtifact(
            id = id,
            abi = abi,
            url = url,
            sha256 = sha256Raw.lowercase(Locale.US),
            sizeBytes = sizeBytes,
            soName = soName,
            version = version,
        )
    }

    private fun requireNonBlank(obj: JSONObject, field: String, index: Int): String {
        if (!obj.has(field) || obj.isNull(field)) {
            throw ManifestParseException("Missing '$field' at artifact index $index")
        }
        val value = obj.optString(field, "")
        if (value.isBlank()) {
            throw ManifestParseException("Blank '$field' at artifact index $index")
        }
        return value
    }

    private fun requireSafeSegment(obj: JSONObject, field: String, index: Int): String {
        val value = requireNonBlank(obj, field, index)
        if (!isSafePathSegment(value)) {
            throw ManifestParseException("Unsafe '$field' at artifact index $index: $value")
        }
        return value
    }

    private fun requireHttpUrl(obj: JSONObject, field: String, index: Int): String {
        val value = requireNonBlank(obj, field, index)
        val lower = value.lowercase(Locale.US)
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            throw ManifestParseException("Unsupported URL scheme for '$field' at artifact index $index")
        }
        return value
    }

    internal fun isSafePathSegment(value: String): Boolean {
        if (value.isBlank() || value == "." || value == "..") return false
        if (value.contains('/') || value.contains('\\') || value.contains('\u0000')) return false
        return true
    }
}

object AbiSupport {
    fun currentSupportedAbis(): List<String> {
        val androidAbis = try {
            Build.SUPPORTED_ABIS?.toList().orEmpty().filter { it.isNotBlank() }
        } catch (_: Throwable) {
            emptyList()
        }
        if (androidAbis.isNotEmpty()) return androidAbis

        val arch = System.getProperty("os.arch").orEmpty().lowercase(Locale.US)
        return when {
            arch.contains("aarch64") || arch.contains("arm64") -> listOf("arm64-v8a", "armeabi-v7a")
            arch.contains("arm") -> listOf("armeabi-v7a")
            arch.contains("x86_64") || arch.contains("amd64") -> listOf("x86_64", "x86")
            arch.contains("86") -> listOf("x86")
            else -> listOf("arm64-v8a", "armeabi-v7a")
        }
    }
}
