package com.example.render

import com.example.data.GlbAssetRepository
import com.example.data.TfAssetUrlMatch
import java.io.File

data class GlbReferencedAssetSummary(
    val filename: String,
    val isValidFilename: Boolean,
    val isImported: Boolean,
    val metadata: GlbMetadata? = null,
    val isRemoteAutoDownload: Boolean = false
)

data class GlbContractValidationResult(
    val referencedModels: List<GlbReferencedAssetSummary> = emptyList(),
    val errors: List<Html3dStaticIssue> = emptyList(),
    val warnings: List<Html3dStaticIssue> = emptyList()
)

/**
 * Read-only pre-flight validator for optional GLB / Three.js GLTFLoader HTML contracts.
 * Never alters the HTML string or any storyboard data.
 */
object HtmlContractValidator {

    private val USES_THREE_GLTF_LOADER_REGEX = Regex("""\bTHREE\s*\.\s*GLTFLoader\b""")
    private val READY_FALSE_REGEX = Regex("""\bwindow\s*\.\s*__toonforgeReady\s*=\s*false\b""")
    private val SKELETON_UTILS_REGEX = Regex("""\bTHREE\s*\.\s*SkeletonUtils\b""")
    private val DRACO_LOADER_REGEX = Regex("""\bDRACOLoader\b""")

    fun validateGlbHtmlContracts(
        htmlDocument: String,
        tfAssetsDir: File? = null
    ): GlbContractValidationResult {
        if (htmlDocument.isBlank()) return GlbContractValidationResult()

        val errors = mutableListOf<Html3dStaticIssue>()
        val warnings = mutableListOf<Html3dStaticIssue>()
        val summaries = mutableListOf<GlbReferencedAssetSummary>()

        val usesThreeGltfLoader = USES_THREE_GLTF_LOADER_REGEX.containsMatchIn(htmlDocument)
        if (usesThreeGltfLoader && !READY_FALSE_REGEX.containsMatchIn(htmlDocument)) {
            warnings.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.WARN,
                    "GLTF_MISSING_READY_FALSE",
                    "HTML uses THREE.GLTFLoader without setting window.__toonforgeReady = false; capture may begin before async GLB models finish loading."
                )
            )
        }

        if (SKELETON_UTILS_REGEX.containsMatchIn(htmlDocument)) {
            warnings.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.WARN,
                    "GLTF_SKELETON_UTILS",
                    "THREE.SkeletonUtils is not bundled with Three.js r128 core; cloned skinned meshes may fail unless SkeletonUtils is included."
                )
            )
        }

        if (DRACO_LOADER_REGEX.containsMatchIn(htmlDocument)) {
            warnings.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.WARN,
                    "GLTF_DRACO_LOADER",
                    "DRACOLoader is not bundled offline; export GLB models without Draco mesh compression."
                )
            )
        }

        val rawUrls = GlbAssetRepository.extractTfAssetUrlsFromHtml(htmlDocument)
        var totalTriangles = 0L

        fun validateParsedMetadata(name: String, meta: GlbMetadata) {
            if (!meta.isValidGlb) {
                errors.add(
                    Html3dStaticIssue(
                        StaticCheckSeverity.ERROR,
                        "GLB_INVALID",
                        "Imported model '$name' is not a valid glTF 2.0 GLB: ${meta.errorMessage ?: "Invalid binary"}."
                    )
                )
                return
            }
            if (meta.unsupportedExtensionsRequired.isNotEmpty()) {
                errors.add(
                    Html3dStaticIssue(
                        StaticCheckSeverity.ERROR,
                        "GLB_UNSUPPORTED_EXTENSION",
                        "Model '$name' requires unsupported extension(s): ${meta.unsupportedExtensionsRequired.joinToString(", ")}. Re-export without Draco/BasisU/Meshopt compression."
                    )
                )
            }
            if (meta.fileSizeBytes > GlbBinaryParser.WARN_FILE_SIZE_BYTES) {
                warnings.add(
                    Html3dStaticIssue(
                        StaticCheckSeverity.WARN,
                        "GLB_LARGE_FILE",
                        "Model '$name' is ${GlbBinaryParser.formatBytes(meta.fileSizeBytes)} (> 10 MB); large GLB files may strain mobile WebView memory."
                    )
                )
            }
            if (meta.estimatedTriangles > GlbBinaryParser.WARN_SINGLE_MODEL_TRIANGLES) {
                warnings.add(
                    Html3dStaticIssue(
                        StaticCheckSeverity.WARN,
                        "GLB_HIGH_TRIANGLES",
                        "Model '$name' has ~${meta.estimatedTriangles} triangles (> 30,000); consider simplifying geometry."
                    )
                )
            }
            totalTriangles += meta.estimatedTriangles
        }

        for (rawUrl in rawUrls) {
            when (val match = GlbAssetRepository.parseTfAssetRequestUrl(rawUrl)) {
                TfAssetUrlMatch.NotTfAsset -> Unit
                is TfAssetUrlMatch.Invalid -> {
                    summaries.add(
                        GlbReferencedAssetSummary(
                            filename = match.rawName.ifBlank { rawUrl },
                            isValidFilename = false,
                            isImported = false,
                            metadata = null
                        )
                    )
                    errors.add(
                        Html3dStaticIssue(
                            StaticCheckSeverity.ERROR,
                            "TF_ASSET_INVALID_NAME",
                            "Invalid tf-asset model name '${match.rawName}': ${match.reason}."
                        )
                    )
                }
                is TfAssetUrlMatch.Valid -> {
                    val file = tfAssetsDir?.let { GlbAssetRepository.resolveAssetFile(it, match.filename) }
                    if (tfAssetsDir == null) {
                        summaries.add(
                            GlbReferencedAssetSummary(
                                filename = match.filename,
                                isValidFilename = true,
                                isImported = false,
                                metadata = null
                            )
                        )
                    } else if (file == null || !file.isFile) {
                        summaries.add(
                            GlbReferencedAssetSummary(
                                filename = match.filename,
                                isValidFilename = true,
                                isImported = false,
                                metadata = null
                            )
                        )
                        errors.add(
                            Html3dStaticIssue(
                                StaticCheckSeverity.ERROR,
                                "TF_ASSET_MISSING",
                                "Referenced GLB model '${match.filename}' is not imported. Open the Models tab and import '${match.filename}'."
                            )
                        )
                    } else {
                        val meta = GlbBinaryParser.parseFile(file)
                        summaries.add(
                            GlbReferencedAssetSummary(
                                filename = match.filename,
                                isValidFilename = true,
                                isImported = true,
                                metadata = meta
                            )
                        )
                        validateParsedMetadata(match.filename, meta)
                    }
                }
            }
        }

        // Also inspect remote https:// .glb URLs (allowed without local import; validate if cached)
        val remoteGlbUrls = GlbAssetRepository.extractRemoteGlbUrlsFromHtml(htmlDocument)
        for (remoteUrl in remoteGlbUrls) {
            val cacheFilename = GlbAssetRepository.computeRemoteCacheFilename(remoteUrl)
            val cachedFile = tfAssetsDir?.let { GlbAssetRepository.resolveAssetFile(it, cacheFilename) }
            if (cachedFile != null && cachedFile.isFile) {
                val meta = GlbBinaryParser.parseFile(cachedFile)
                summaries.add(
                    GlbReferencedAssetSummary(
                        filename = cacheFilename,
                        isValidFilename = true,
                        isImported = true,
                        metadata = meta,
                        isRemoteAutoDownload = true
                    )
                )
                validateParsedMetadata(cacheFilename, meta)
            } else {
                summaries.add(
                    GlbReferencedAssetSummary(
                        filename = cacheFilename,
                        isValidFilename = true,
                        isImported = false,
                        metadata = null,
                        isRemoteAutoDownload = true
                    )
                )
            }
        }

        if (totalTriangles > GlbBinaryParser.WARN_TOTAL_TRIANGLES) {
            warnings.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.WARN,
                    "GLB_TOTAL_TRIANGLES",
                    "Total referenced GLB triangle estimate is ~$totalTriangles (> 80,000 across models); capture may be slow on mobile GPUs."
                )
            )
        }

        return GlbContractValidationResult(
            referencedModels = summaries,
            errors = errors,
            warnings = warnings
        )
    }
}
