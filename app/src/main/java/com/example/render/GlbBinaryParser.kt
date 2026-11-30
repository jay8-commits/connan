package com.example.render

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class GlbMetadata(
    val isValidGlb: Boolean,
    val magicString: String = "",
    val version: Int = 0,
    val declaredTotalLength: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val meshCount: Int = 0,
    val materialCount: Int = 0,
    val textureCount: Int = 0,
    val animationCount: Int = 0,
    val estimatedTriangles: Long = 0L,
    val extensionsRequired: List<String> = emptyList(),
    val unsupportedExtensionsRequired: List<String> = emptyList(),
    val errorMessage: String? = null
)

object GlbBinaryParser {

    const val GLB_MAGIC = 0x46546C67 // "glTF" little-endian
    const val GLB_VERSION_2 = 2
    const val CHUNK_TYPE_JSON = 0x4E4F534A // "JSON" little-endian
    const val HEADER_BYTES = 12
    const val CHUNK_HEADER_BYTES = 8

    const val WARN_FILE_SIZE_BYTES = 10L * 1024L * 1024L
    const val WARN_SINGLE_MODEL_TRIANGLES = 30_000L
    const val WARN_TOTAL_TRIANGLES = 80_000L

    val UNSUPPORTED_REQUIRED_EXTENSIONS = setOf(
        "KHR_draco_mesh_compression",
        "KHR_texture_basisu",
        "EXT_meshopt_compression"
    )

    fun parseFile(file: File): GlbMetadata {
        if (!file.exists() || !file.isFile) {
            return GlbMetadata(
                isValidGlb = false,
                errorMessage = "Model file does not exist."
            )
        }
        val fileLen = file.length()
        if (fileLen < HEADER_BYTES + CHUNK_HEADER_BYTES) {
            return GlbMetadata(
                isValidGlb = false,
                fileSizeBytes = fileLen,
                errorMessage = "File is too small ($fileLen bytes) to be a valid GLB."
            )
        }
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val header = ByteArray(HEADER_BYTES + CHUNK_HEADER_BYTES)
                raf.readFully(header)
                val headerBuf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                val magic = headerBuf.getInt()
                val version = headerBuf.getInt()
                val declaredLength = headerBuf.getInt().toLong() and 0xFFFFFFFFL
                val chunkLength = headerBuf.getInt().toLong() and 0xFFFFFFFFL
                val chunkType = headerBuf.getInt()

                val magicStr = formatMagic(magic)
                val headerErr = validateHeaderAndChunkHeader(
                    magic = magic,
                    magicStr = magicStr,
                    version = version,
                    declaredLength = declaredLength,
                    actualSizeBytes = fileLen,
                    chunkLength = chunkLength,
                    chunkType = chunkType
                )
                if (headerErr != null) {
                    return@use GlbMetadata(
                        isValidGlb = false,
                        magicString = magicStr,
                        version = version,
                        declaredTotalLength = declaredLength,
                        fileSizeBytes = fileLen,
                        errorMessage = headerErr
                    )
                }

                // Cap JSON chunk read to remaining file bytes (and sane 32MB JSON limit)
                if (chunkLength > 32L * 1024L * 1024L) {
                    return@use GlbMetadata(
                        isValidGlb = false,
                        magicString = magicStr,
                        version = version,
                        declaredTotalLength = declaredLength,
                        fileSizeBytes = fileLen,
                        errorMessage = "GLB JSON chunk exceeds 32 MB safety limit."
                    )
                }

                val jsonBytes = ByteArray(chunkLength.toInt())
                raf.readFully(jsonBytes)
                parseJsonChunk(
                    jsonString = String(jsonBytes, Charsets.UTF_8),
                    magicStr = magicStr,
                    version = version,
                    declaredLength = declaredLength,
                    fileSizeBytes = fileLen
                )
            }
        }.getOrElse { err ->
            GlbMetadata(
                isValidGlb = false,
                fileSizeBytes = fileLen,
                errorMessage = "Failed to read GLB binary: ${err.message ?: err.javaClass.simpleName}"
            )
        }
    }

    fun parseBytes(bytes: ByteArray): GlbMetadata {
        val totalLen = bytes.size.toLong()
        if (bytes.size < HEADER_BYTES + CHUNK_HEADER_BYTES) {
            return GlbMetadata(
                isValidGlb = false,
                fileSizeBytes = totalLen,
                errorMessage = "Data is too small (${bytes.size} bytes) to be a valid GLB."
            )
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.getInt()
        val version = buf.getInt()
        val declaredLength = buf.getInt().toLong() and 0xFFFFFFFFL
        val chunkLength = buf.getInt().toLong() and 0xFFFFFFFFL
        val chunkType = buf.getInt()

        val magicStr = formatMagic(magic)
        val headerErr = validateHeaderAndChunkHeader(
            magic = magic,
            magicStr = magicStr,
            version = version,
            declaredLength = declaredLength,
            actualSizeBytes = totalLen,
            chunkLength = chunkLength,
            chunkType = chunkType
        )
        if (headerErr != null) {
            return GlbMetadata(
                isValidGlb = false,
                magicString = magicStr,
                version = version,
                declaredTotalLength = declaredLength,
                fileSizeBytes = totalLen,
                errorMessage = headerErr
            )
        }

        val jsonStart = HEADER_BYTES + CHUNK_HEADER_BYTES
        val jsonStr = String(bytes, jsonStart, chunkLength.toInt(), Charsets.UTF_8)
        return parseJsonChunk(
            jsonString = jsonStr,
            magicStr = magicStr,
            version = version,
            declaredLength = declaredLength,
            fileSizeBytes = totalLen
        )
    }

    private fun validateHeaderAndChunkHeader(
        magic: Int,
        magicStr: String,
        version: Int,
        declaredLength: Long,
        actualSizeBytes: Long,
        chunkLength: Long,
        chunkType: Int
    ): String? {
        if (magic != GLB_MAGIC) {
            return "Invalid GLB magic '$magicStr' (expected 'glTF')."
        }
        if (version != GLB_VERSION_2) {
            return "Unsupported GLB version $version (only glTF 2.0 is supported)."
        }
        if (declaredLength < HEADER_BYTES + CHUNK_HEADER_BYTES || declaredLength > actualSizeBytes) {
            return "Invalid or truncated GLB length ($declaredLength bytes declared vs $actualSizeBytes bytes on disk)."
        }
        if (chunkType != CHUNK_TYPE_JSON) {
            return "First GLB chunk is not JSON (chunkType=0x${chunkType.toUInt().toString(16)})."
        }
        if (HEADER_BYTES + CHUNK_HEADER_BYTES + chunkLength > actualSizeBytes) {
            return "GLB JSON chunk ($chunkLength bytes) exceeds file size ($actualSizeBytes bytes)."
        }
        return null
    }

    private fun parseJsonChunk(
        jsonString: String,
        magicStr: String,
        version: Int,
        declaredLength: Long,
        fileSizeBytes: Long
    ): GlbMetadata {
        return runCatching {
            val root = JSONObject(jsonString.trimEnd('\u0000', ' '))
            val meshes = root.optJSONArray("meshes")
            val materials = root.optJSONArray("materials")
            val textures = root.optJSONArray("textures")
            val animations = root.optJSONArray("animations")
            val accessors = root.optJSONArray("accessors")
            val extRequiredArr = root.optJSONArray("extensionsRequired")

            val extensionsRequired = buildList {
                if (extRequiredArr != null) {
                    for (i in 0 until extRequiredArr.length()) {
                        val name = extRequiredArr.optString(i, "").trim()
                        if (name.isNotEmpty()) add(name)
                    }
                }
            }
            val unsupportedExts = extensionsRequired.filter { it in UNSUPPORTED_REQUIRED_EXTENSIONS }

            val estimatedTriangles = estimateTriangles(meshes, accessors)

            GlbMetadata(
                isValidGlb = true,
                magicString = magicStr,
                version = version,
                declaredTotalLength = declaredLength,
                fileSizeBytes = fileSizeBytes,
                meshCount = meshes?.length() ?: 0,
                materialCount = materials?.length() ?: 0,
                textureCount = textures?.length() ?: 0,
                animationCount = animations?.length() ?: 0,
                estimatedTriangles = estimatedTriangles,
                extensionsRequired = extensionsRequired,
                unsupportedExtensionsRequired = unsupportedExts,
                errorMessage = null
            )
        }.getOrElse { err ->
            GlbMetadata(
                isValidGlb = false,
                magicString = magicStr,
                version = version,
                declaredTotalLength = declaredLength,
                fileSizeBytes = fileSizeBytes,
                errorMessage = "Corrupt GLB JSON metadata: ${err.message ?: err.javaClass.simpleName}"
            )
        }
    }

    private fun estimateTriangles(meshes: JSONArray?, accessors: JSONArray?): Long {
        if (meshes == null || accessors == null) return 0L
        var totalTris = 0L
        for (mIdx in 0 until meshes.length()) {
            val meshObj = meshes.optJSONObject(mIdx) ?: continue
            val primitives = meshObj.optJSONArray("primitives") ?: continue
            for (pIdx in 0 until primitives.length()) {
                val prim = primitives.optJSONObject(pIdx) ?: continue
                val count: Long = if (prim.has("indices") && !prim.isNull("indices")) {
                    val accIdx = prim.optInt("indices", -1)
                    if (accIdx in 0 until accessors.length()) {
                        accessors.optJSONObject(accIdx)?.optLong("count", 0L) ?: 0L
                    } else {
                        0L
                    }
                } else {
                    val attrs = prim.optJSONObject("attributes")
                    val posAccIdx = attrs?.optInt("POSITION", -1) ?: -1
                    if (posAccIdx in 0 until accessors.length()) {
                        accessors.optJSONObject(posAccIdx)?.optLong("count", 0L) ?: 0L
                    } else {
                        0L
                    }
                }
                if (count > 0L) {
                    totalTris += count / 3L
                }
            }
        }
        return totalTris
    }

    private fun formatMagic(magic: Int): String {
        val bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(magic).array()
        val printable = bytes.all { b -> val c = b.toInt() and 0xFF; c in 32..126 }
        return if (printable) {
            String(bytes, Charsets.US_ASCII)
        } else {
            "0x${magic.toUInt().toString(16)}"
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(java.util.Locale.US, "%.2f MB", mb)
    }
}
