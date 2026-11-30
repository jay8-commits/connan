package com.example.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.view.Surface
import com.example.data.VideoGalleryRepository
import com.example.model.ActorRole
import com.example.model.AnimationStyle
import com.example.model.CaptionStylePreset
import com.example.model.ProductionMode
import com.example.model.TimelineScene
import com.example.service.CheckpointSegment
import com.example.service.DiagnosticLogBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil

class ThermalCheckpointStopException(message: String) : RuntimeException(message)

data class ExportResult(
    val mediaStoreUri: Uri,
    val displayName: String,
    val durationMs: Long,
    val coverFilePath: String? = null
)

class DeterministicVideoExporter(
    private val galleryRepository: VideoGalleryRepository
) {
    companion object {
        const val VIDEO_WIDTH = 1080
        const val VIDEO_HEIGHT = 1920
        const val VIDEO_FPS = 30
        const val VIDEO_BITRATE = 12_000_000
        const val FRAME_DURATION_NS = 33_333_333L
        const val FRAME_DURATION_US = 33_333L
        const val AUDIO_SAMPLE_RATE = 44100
        const val AUDIO_CHANNELS = 1
        const val AUDIO_BITRATE = 128_000
        const val MASTER_AUDIO_SAMPLE_RATE = 48000
        const val MASTER_AUDIO_CHANNELS = 2
        const val MASTER_AUDIO_BITRATE = 192_000

        fun shouldDrawCustomFrameCaptions(
            overlayCaptionsOnCustomFrames: Boolean,
            burnCaptionsEnabled: Boolean,
            hasScenes: Boolean
        ): Boolean = overlayCaptionsOnCustomFrames && burnCaptionsEnabled && hasScenes

        /**
         * Immediately cleans temporary frame PNG buffers, `frames/` directories, temporary
         * `render_*.mp4` files, `toonforge_work_*` directories, and stale/consumed
         * `toonforge_batch_*.json` files from cache storage.
         */
        fun cleanupTemporaryCacheBuffers(
            cacheDir: File,
            activeWorkDir: File? = null,
            deleteBatchJsonOlderThanMs: Long = 0L
        ) {
            if (!cacheDir.exists() || !cacheDir.isDirectory) return
            val nowMs = System.currentTimeMillis()
            val activePath = runCatching { activeWorkDir?.canonicalPath }.getOrNull()
            cacheDir.listFiles()?.forEach { entry ->
                val name = entry.name
                when {
                    entry.isDirectory && name == "frames" -> {
                        runCatching { entry.deleteRecursively() }
                    }
                    entry.isDirectory && name.startsWith("toonforge_work_") -> {
                        val entryPath = runCatching { entry.canonicalPath }.getOrNull()
                        if (activePath == null || entryPath != activePath) {
                            runCatching { entry.deleteRecursively() }
                        }
                    }
                    entry.isFile && name.endsWith(".png", ignoreCase = true) -> {
                        runCatching { entry.delete() }
                    }
                    entry.isFile && name.startsWith("render_") && name.endsWith(".mp4", ignoreCase = true) -> {
                        runCatching { entry.delete() }
                    }
                    entry.isFile && name.startsWith("toonforge_batch_") && name.endsWith(".json", ignoreCase = true) -> {
                        val ageMs = (nowMs - entry.lastModified()).coerceAtLeast(0L)
                        if (deleteBatchJsonOlderThanMs <= 0L || ageMs >= deleteBatchJsonOlderThanMs) {
                            runCatching { entry.delete() }
                        }
                    }
                }
            }
        }
    }

    private class PendingPacket(
        val data: ByteArray,
        val info: MediaCodec.BufferInfo
    )

    suspend fun exportToMediaStore(
        scenes: List<TimelineScene>,
        unifiedPcm44100Mono: ByteArray,
        totalDurationMs: Double,
        style: AnimationStyle,
        displayName: String,
        tempCacheDir: File,
        onRenderProgress: (Float, String) -> Unit,
        onMuxProgress: (String) -> Unit,
        productionMode: ProductionMode = ProductionMode.FULL_AI_STORY,
        customSprites: Map<ActorRole, Bitmap> = emptyMap(),
        externalClipFrameSource: ExternalClipFrameSource? = null,
        frameBitmapProvider: (suspend (frameIndex: Int, currentMs: Double, targetBitmap: Bitmap) -> Boolean)? = null,
        captureCoverAtMs: Double = 1200.0,
        overlayCaptionsOnCustomFrames: Boolean = false,
        videoBitrate: Int = VIDEO_BITRATE,
        videoWidth: Int = VIDEO_WIDTH,
        videoHeight: Int = VIDEO_HEIGHT,
        startFrameIndex: Int = 0,
        existingSegments: List<CheckpointSegment> = emptyList(),
        checkpointDir: File? = null,
        onSegmentCommitted: (suspend (CheckpointSegment, lastFrameIdx: Int, width: Int, height: Int, bitrate: Int) -> Unit)? = null,
        onWarning: ((String) -> Unit)? = null,
        sceneStartMs: List<Double> = emptyList(),
        sceneEndMs: List<Double> = emptyList(),
        captionStyle: CaptionStylePreset = CaptionStylePreset.CLASSIC_DARK,
        isWebGlScene: Boolean = false,
        onThermalCheck: (suspend (framesProcessedInRun: Int) -> Unit)? = null,
        audioPcmFile: File? = null,
        preMuxedM4aFile: File? = null,
        audioSampleRate: Int = AUDIO_SAMPLE_RATE,
        audioChannels: Int = AUDIO_CHANNELS,
        burnCaptionsEnabled: Boolean = true
    ): ExportResult = withContext(Dispatchers.Default) {
        val totalFrames = ceil((totalDurationMs / 1000.0) * VIDEO_FPS).toInt().coerceAtLeast(30)
        val segmentStorageDir = checkpointDir ?: tempCacheDir
        if (!segmentStorageDir.exists()) segmentStorageDir.mkdirs()

        val finalTempMp4File = File(tempCacheDir, "render_${UUID.randomUUID()}.mp4")
        val targetCoverFrame = ((minOf(captureCoverAtMs, totalDurationMs * 0.5) / 1000.0) * VIDEO_FPS)
            .toInt()
            .coerceIn(0, totalFrames - 1)

        val codecCeiling = RenderHealthUtils.queryAvcCodecCeiling(videoWidth, videoHeight)
        val attemptPlan = RenderHealthUtils.buildVideoEncoderAttemptPlan(
            requestedWidth = videoWidth,
            requestedHeight = videoHeight,
            requestedBitrate = videoBitrate,
            codecMaxWidth = codecCeiling.maxWidth,
            codecMaxHeight = codecCeiling.maxHeight,
            codecMaxBitrate = codecCeiling.maxBitrateBps,
            requestedSizeSupported = codecCeiling.supportsRequested1080p
        )

        var capturedCoverBitmap: Bitmap? = null
        val fallbackBackdropCache = mutableMapOf<Int, Bitmap>()
        val completedSegments = mutableListOf<CheckpointSegment>()
        var currentStartFrame = startFrameIndex.coerceIn(0, totalFrames)
        if (currentStartFrame > 0 && existingSegments.isNotEmpty()) {
            completedSegments.addAll(existingSegments)
        } else {
            currentStartFrame = 0
        }

        try {
            var encodedSuccess = false
            var lastCodecError: Exception? = null

            for ((attemptIdx, profile) in attemptPlan.withIndex()) {
                coroutineContext.ensureActive()
                if (profile.isFallback && !profile.reason.isNullOrBlank()) {
                    onWarning?.invoke(profile.reason)
                }

                // If encoder profile fell back to a different resolution during resume, restart frames at compatible resolution
                if (currentStartFrame > 0 && (profile.width != videoWidth || profile.height != videoHeight)) {
                    completedSegments.forEach { seg ->
                        runCatching { File(segmentStorageDir, seg.fileName).delete() }
                    }
                    completedSegments.clear()
                    currentStartFrame = 0
                }

                try {
                    val cover = renderVideoSegmentsWithProfile(
                        scenes = scenes,
                        totalFrames = totalFrames,
                        startFrameIndex = currentStartFrame,
                        targetCoverFrame = targetCoverFrame,
                        existingCover = capturedCoverBitmap,
                        style = style,
                        productionMode = productionMode,
                        customSprites = customSprites,
                        externalClipFrameSource = externalClipFrameSource,
                        frameBitmapProvider = frameBitmapProvider,
                        fallbackBackdropCache = fallbackBackdropCache,
                        overlayCaptionsOnCustomFrames = overlayCaptionsOnCustomFrames,
                        encodeWidth = profile.width,
                        encodeHeight = profile.height,
                        encodeBitrate = profile.bitrateBps,
                        sourceCanvasWidth = videoWidth,
                        sourceCanvasHeight = videoHeight,
                        segmentStorageDir = segmentStorageDir,
                        completedSegmentsOut = completedSegments,
                        onRenderProgress = onRenderProgress,
                        onSegmentCommitted = onSegmentCommitted,
                        onWarning = onWarning,
                        sceneStartMs = sceneStartMs,
                        sceneEndMs = sceneEndMs,
                        captionStyle = captionStyle,
                        burnCaptionsEnabled = burnCaptionsEnabled,
                        isWebGlScene = isWebGlScene,
                        onThermalCheck = onThermalCheck
                    )
                    if (cover != null) {
                        capturedCoverBitmap = cover
                    }
                    encodedSuccess = true
                    break
                } catch (ce: CancellationException) {
                    throw ce
                } catch (thermalStop: ThermalCheckpointStopException) {
                    throw thermalStop
                } catch (wvWebGlErr: WebViewWebGlFailureException) {
                    throw wvWebGlErr
                } catch (wvErr: WebViewRenderProcessGoneException) {
                    throw wvErr
                } catch (wvJsErr: WebViewJsException) {
                    throw wvJsErr
                } catch (wvTimeoutErr: WebViewFrameTimeoutException) {
                    throw wvTimeoutErr
                } catch (codecErr: Exception) {
                    lastCodecError = codecErr
                    val isCodecOrEncoderIssue = codecErr is MediaCodec.CodecException ||
                        codecErr is IllegalStateException ||
                        codecErr is IllegalArgumentException ||
                        codecErr is RuntimeException
                    if (!isCodecOrEncoderIssue || attemptIdx >= attemptPlan.lastIndex) {
                        throw IllegalStateException(
                            "Nag-error ang H.264 encoder (${profile.width}x${profile.height} @ ${profile.bitrateBps / 1_000_000} Mbps): ${codecErr.message ?: codecErr.javaClass.simpleName}",
                            codecErr
                        )
                    }
                    val nextProfile = attemptPlan[attemptIdx + 1]
                    onWarning?.invoke(
                        nextProfile.reason
                            ?: "Nag-error ang ${profile.width}x${profile.height} encoder; sinusubukan ang ${nextProfile.width}x${nextProfile.height}."
                    )
                    // Restart cleanly at next profile if failed mid-attempt
                    completedSegments.forEach { seg ->
                        runCatching { File(segmentStorageDir, seg.fileName).delete() }
                    }
                    completedSegments.clear()
                    currentStartFrame = 0
                }
            }

            if (!encodedSuccess || completedSegments.isEmpty()) {
                throw lastCodecError ?: IllegalStateException("Walang nabuong video segment mula sa encoder.")
            }

            coroutineContext.ensureActive()
            onMuxProgress("Finalizing H.264 + AAC MP4 muxing...")

            muxVideoSegmentsAndAudio(
                segments = completedSegments,
                segmentDir = segmentStorageDir,
                unifiedPcm44100Mono = unifiedPcm44100Mono,
                outputMp4File = finalTempMp4File,
                audioPcmFile = audioPcmFile,
                preMuxedM4aFile = preMuxedM4aFile,
                audioSampleRate = audioSampleRate,
                audioChannels = audioChannels
            )

            coroutineContext.ensureActive()
            onMuxProgress("Verifying exported MP4 file...")
            verifyMuxedMp4(finalTempMp4File, totalDurationMs.toLong(), onWarning = onWarning)

            coroutineContext.ensureActive()
            onMuxProgress("Saving MP4 to Gallery (MediaStore)...")
            val savedUri = try {
                galleryRepository.saveMp4ToMediaStore(
                    tempMp4File = finalTempMp4File,
                    displayName = displayName,
                    durationMs = totalDurationMs.toLong()
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (msErr: Exception) {
                throw IllegalStateException(
                    "Hindi ma-save ang MP4 sa Gallery/MediaStore: ${msErr.message ?: msErr.javaClass.simpleName}",
                    msErr
                )
            }

            val savedCoverFile = capturedCoverBitmap?.let { bmp ->
                runCatching { galleryRepository.saveCoverThumbnail(bmp, displayName) }.getOrNull()
            }
            ExportResult(
                mediaStoreUri = savedUri,
                displayName = displayName,
                durationMs = totalDurationMs.toLong(),
                coverFilePath = savedCoverFile?.absolutePath
            )
        } finally {
            runCatching { capturedCoverBitmap?.recycle() }
            fallbackBackdropCache.values.forEach { bmp ->
                runCatching { if (!bmp.isRecycled) bmp.recycle() }
            }
            fallbackBackdropCache.clear()
            runCatching { if (finalTempMp4File.exists()) finalTempMp4File.delete() }
            if (checkpointDir == null) {
                runCatching { cleanupTemporaryCacheBuffers(tempCacheDir) }
            }
        }
    }

    private suspend fun renderVideoSegmentsWithProfile(
        scenes: List<TimelineScene>,
        totalFrames: Int,
        startFrameIndex: Int,
        targetCoverFrame: Int,
        existingCover: Bitmap?,
        style: AnimationStyle,
        productionMode: ProductionMode,
        customSprites: Map<ActorRole, Bitmap>,
        externalClipFrameSource: ExternalClipFrameSource?,
        frameBitmapProvider: (suspend (frameIndex: Int, currentMs: Double, targetBitmap: Bitmap) -> Boolean)?,
        fallbackBackdropCache: MutableMap<Int, Bitmap>,
        overlayCaptionsOnCustomFrames: Boolean,
        encodeWidth: Int,
        encodeHeight: Int,
        encodeBitrate: Int,
        sourceCanvasWidth: Int,
        sourceCanvasHeight: Int,
        segmentStorageDir: File,
        completedSegmentsOut: MutableList<CheckpointSegment>,
        onRenderProgress: (Float, String) -> Unit,
        onSegmentCommitted: (suspend (CheckpointSegment, lastFrameIdx: Int, width: Int, height: Int, bitrate: Int) -> Unit)?,
        onWarning: ((String) -> Unit)?,
        sceneStartMs: List<Double>,
        sceneEndMs: List<Double>,
        captionStyle: CaptionStylePreset,
        burnCaptionsEnabled: Boolean,
        isWebGlScene: Boolean,
        onThermalCheck: (suspend (framesProcessedInRun: Int) -> Unit)?
    ): Bitmap? {
        var coverBitmap = existingCover
        val anomalyTracker = FrameAnomalyTracker(
            sampleStepFrames = 3,
            fps = VIDEO_FPS,
            warningStreakSeconds = 3.0
        )
        var framesProcessedInRun = 0
        var consecutiveWebGlBlankSamples = 0

        val frameBitmap = Bitmap.createBitmap(sourceCanvasWidth, sourceCanvasHeight, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBitmap)

        try {
            var segStartFrame = startFrameIndex
            while (segStartFrame < totalFrames) {
                coroutineContext.ensureActive()
                val segEndTarget = minOf(totalFrames - 1, segStartFrame + RenderHealthUtils.SEGMENT_FRAME_COUNT - 1)
                val segFileName = "seg_${String.format(java.util.Locale.US, "%05d", segStartFrame)}_${encodeWidth}x${encodeHeight}.mp4"
                val segFile = File(segmentStorageDir, segFileName)
                if (segFile.exists()) segFile.delete()

                var videoEncoder: MediaCodec? = null
                var segMuxer: MediaMuxer? = null
                var inputSurface: Surface? = null
                var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
                var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
                var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
                var glProgram = 0
                var glTextureId = 0
                var lastSuccessFrameInSeg = segStartFrame - 1
                var segmentFinalizedCleanly = false

                try {
                    val videoFormat = MediaFormat.createVideoFormat(
                        MediaFormat.MIMETYPE_VIDEO_AVC,
                        encodeWidth,
                        encodeHeight
                    ).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        setInteger(MediaFormat.KEY_BIT_RATE, encodeBitrate)
                        setInteger(MediaFormat.KEY_FRAME_RATE, VIDEO_FPS)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    }
                    videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    videoEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    inputSurface = videoEncoder.createInputSurface()
                    videoEncoder.start()

                    segMuxer = MediaMuxer(segFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    var videoTrackIndex = -1
                    var muxerStarted = false
                    val pendingVideo = mutableListOf<PendingPacket>()
                    val videoBufferInfo = MediaCodec.BufferInfo()

                    fun drainSegVideo(endOfStream: Boolean) {
                        val enc = videoEncoder ?: return
                        val mux = segMuxer ?: return
                        var stallLoops = 0
                        while (true) {
                            val outIdx = enc.dequeueOutputBuffer(
                                videoBufferInfo,
                                if (endOfStream) 10_000 else 0
                            )
                            when {
                                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                    if (!endOfStream) break
                                    stallLoops++
                                    if (stallLoops > 250) break
                                }
                                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                    stallLoops = 0
                                    if (videoTrackIndex == -1) {
                                        videoTrackIndex = mux.addTrack(enc.outputFormat)
                                        mux.start()
                                        muxerStarted = true
                                        for (pkt in pendingVideo) {
                                            mux.writeSampleData(videoTrackIndex, ByteBuffer.wrap(pkt.data), pkt.info)
                                        }
                                        pendingVideo.clear()
                                    }
                                }
                                outIdx >= 0 -> {
                                    stallLoops = 0
                                    val outBuf = enc.getOutputBuffer(outIdx)
                                    if ((videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                        videoBufferInfo.size > 0 && outBuf != null
                                    ) {
                                        outBuf.position(videoBufferInfo.offset)
                                        outBuf.limit(videoBufferInfo.offset + videoBufferInfo.size)
                                        if (muxerStarted) {
                                            mux.writeSampleData(videoTrackIndex, outBuf, videoBufferInfo)
                                        } else {
                                            val copy = ByteArray(videoBufferInfo.size)
                                            outBuf.get(copy)
                                            val infoCopy = MediaCodec.BufferInfo().apply {
                                                set(0, copy.size, videoBufferInfo.presentationTimeUs, videoBufferInfo.flags)
                                            }
                                            pendingVideo.add(PendingPacket(copy, infoCopy))
                                        }
                                    }
                                    enc.releaseOutputBuffer(outIdx, false)
                                    if ((videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                        break
                                    }
                                }
                            }
                        }
                    }

                    val eglSetup = setupEgl14(inputSurface)
                    eglDisplay = eglSetup.display
                    eglContext = eglSetup.context
                    eglSurface = eglSetup.surface

                    val glSetup = setupGlQuad()
                    glProgram = glSetup.program
                    glTextureId = glSetup.textureId

                    try {
                        for (frameIndex in segStartFrame..segEndTarget) {
                            coroutineContext.ensureActive()

                            val currentMs = frameIndex * (1000.0 / VIDEO_FPS.toDouble())
                            frameBitmap.eraseColor(android.graphics.Color.BLACK)
                            val renderedCustom = frameBitmapProvider?.invoke(frameIndex, currentMs, frameBitmap) == true

                            if (isWebGlScene && renderedCustom && frameIndex % 3 == 0) {
                                val rawWebGlSamples = RenderHealthUtils.sampleBitmapPixels(frameBitmap)
                                if (Safe3dSupport.isFrameBlankOrUniform(rawWebGlSamples)) {
                                    consecutiveWebGlBlankSamples++
                                    if (consecutiveWebGlBlankSamples >= 8) {
                                        val sceneNum = RenderHealthUtils.findSceneNumberForTimeMs(
                                            currentMs = currentMs,
                                            sceneStartMs = sceneStartMs,
                                            sceneEndMs = sceneEndMs
                                        )
                                        throw WebViewWebGlFailureException(
                                            timeSec = currentMs / 1000.0,
                                            recentErrors = emptyList(),
                                            blankFrames = true,
                                            message = "Blank/itim ang 3D WebGL frames nang tuloy-tuloy sa Scene $sceneNum (t=${String.format(Locale.US, "%.1f", currentMs / 1000.0)}s)."
                                        )
                                    }
                                } else {
                                    consecutiveWebGlBlankSamples = 0
                                }
                            }

                            if (!renderedCustom) {
                                SceneCompositor.drawFrame(
                                    canvas = frameCanvas,
                                    width = sourceCanvasWidth.toFloat(),
                                    height = sourceCanvasHeight.toFloat(),
                                    scenes = scenes,
                                    style = style,
                                    currentMs = currentMs,
                                    fallbackBackdropCache = fallbackBackdropCache,
                                    productionMode = productionMode,
                                    customSprites = customSprites,
                                    externalClipFrameProvider = externalClipFrameSource?.let { source ->
                                        { sceneIdx, localMs -> source.getFrameBitmap(sceneIdx, localMs) }
                                    },
                                    captionStyle = captionStyle,
                                    burnCaptionsEnabled = burnCaptionsEnabled
                                )
                            } else if (shouldDrawCustomFrameCaptions(
                                    overlayCaptionsOnCustomFrames = overlayCaptionsOnCustomFrames,
                                    burnCaptionsEnabled = burnCaptionsEnabled,
                                    hasScenes = scenes.isNotEmpty()
                                )
                            ) {
                                val activeScene = scenes.lastOrNull { currentMs >= it.startMs } ?: scenes.first()
                                WorldFxAndCaptionRenderer.drawKaraokeCaptions(
                                    canvas = frameCanvas,
                                    w = sourceCanvasWidth.toFloat(),
                                    h = sourceCanvasHeight.toFloat(),
                                    style = style,
                                    wordTimings = activeScene.wordTimings,
                                    fallbackNarration = activeScene.scene.tagalogNarration,
                                    currentMs = currentMs,
                                    captionStyle = captionStyle
                                )
                            }

                            if (frameIndex % 3 == 0) {
                                val sceneNum = RenderHealthUtils.findSceneNumberForTimeMs(
                                    currentMs = currentMs,
                                    sceneStartMs = sceneStartMs,
                                    sceneEndMs = sceneEndMs
                                )
                                val warning = anomalyTracker.inspectSampledPixels(
                                    sampledArgb = RenderHealthUtils.sampleBitmapPixels(frameBitmap),
                                    frameIndex = frameIndex,
                                    timeSec = currentMs / 1000.0,
                                    sceneNumber = sceneNum
                                )
                                if (warning != null) {
                                    onWarning?.invoke(warning.message)
                                }
                            }

                            if (frameIndex == targetCoverFrame && coverBitmap == null) {
                                coverBitmap = frameBitmap.copy(Bitmap.Config.ARGB_8888, false)
                            }

                            GLES20.glViewport(0, 0, encodeWidth, encodeHeight)
                            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                            GLES20.glUseProgram(glProgram)
                            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTextureId)
                            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, frameBitmap, 0)
                            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                            val localFrameOffset = frameIndex - segStartFrame
                            val ptsNs = localFrameOffset * FRAME_DURATION_NS
                            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsNs)
                            EGL14.eglSwapBuffers(eglDisplay, eglSurface)

                            drainSegVideo(endOfStream = false)
                            lastSuccessFrameInSeg = frameIndex
                            framesProcessedInRun++
                            onThermalCheck?.invoke(framesProcessedInRun)

                            if (frameIndex % 15 == 0 || frameIndex == totalFrames - 1) {
                                val pct = (frameIndex + 1).toFloat() / totalFrames.toFloat()
                                onRenderProgress(
                                    pct,
                                    "Rendering frame ${frameIndex + 1}/$totalFrames (${encodeWidth}x${encodeHeight} @ 30fps)"
                                )
                            }
                        }

                        // Segment finished normally
                        videoEncoder.signalEndOfInputStream()
                        drainSegVideo(endOfStream = true)
                        if (muxerStarted) {
                            segMuxer.stop()
                            segmentFinalizedCleanly = true
                        } else {
                            throw IllegalStateException("MediaMuxer failed to receive H.264 output format.")
                        }
                    } catch (interrupt: Exception) {
                        // On graceful interruption (onRenderProcessGone, thermal checkpoint, or coroutine timeout), salvage rendered frames in this segment for Resume
                        val shouldFlushPartial = interrupt is WebViewRenderProcessGoneException ||
                            interrupt is ThermalCheckpointStopException ||
                            interrupt is CancellationException
                        if (shouldFlushPartial && lastSuccessFrameInSeg >= segStartFrame) {
                            withContext(NonCancellable) {
                                runCatching {
                                    videoEncoder.signalEndOfInputStream()
                                    drainSegVideo(endOfStream = true)
                                    if (muxerStarted) {
                                        segMuxer.stop()
                                        segmentFinalizedCleanly = true
                                        val seg = CheckpointSegment(
                                            fileName = segFileName,
                                            startFrame = segStartFrame,
                                            endFrame = lastSuccessFrameInSeg
                                        )
                                        completedSegmentsOut.add(seg)
                                        onSegmentCommitted?.invoke(
                                            seg,
                                            lastSuccessFrameInSeg,
                                            encodeWidth,
                                            encodeHeight,
                                            encodeBitrate
                                        )
                                    }
                                }
                            }
                        }
                        throw interrupt
                    }

                    if (segmentFinalizedCleanly) {
                        val seg = CheckpointSegment(
                            fileName = segFileName,
                            startFrame = segStartFrame,
                            endFrame = lastSuccessFrameInSeg
                        )
                        completedSegmentsOut.add(seg)
                        onSegmentCommitted?.invoke(
                            seg,
                            lastSuccessFrameInSeg,
                            encodeWidth,
                            encodeHeight,
                            encodeBitrate
                        )
                    }
                    segStartFrame = lastSuccessFrameInSeg + 1
                } finally {
                    if (!segmentFinalizedCleanly) {
                        runCatching { if (segFile.exists()) segFile.delete() }
                    }
                    if (glTextureId != 0) {
                        runCatching { GLES20.glDeleteTextures(1, intArrayOf(glTextureId), 0) }
                    }
                    if (glProgram != 0) {
                        runCatching { GLES20.glDeleteProgram(glProgram) }
                    }
                    if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
                        runCatching {
                            EGL14.eglMakeCurrent(
                                eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
                            )
                        }
                        if (eglSurface !== EGL14.EGL_NO_SURFACE) {
                            runCatching { EGL14.eglDestroySurface(eglDisplay, eglSurface) }
                        }
                        if (eglContext !== EGL14.EGL_NO_CONTEXT) {
                            runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
                        }
                        runCatching { EGL14.eglTerminate(eglDisplay) }
                    }
                    runCatching { inputSurface?.release() }
                    runCatching { videoEncoder?.stop() }
                    runCatching { videoEncoder?.release() }
                    runCatching { segMuxer?.release() }
                }
            }
            return coverBitmap
        } finally {
            runCatching { frameBitmap.recycle() }
        }
    }

    private suspend fun muxVideoSegmentsAndAudio(
        segments: List<CheckpointSegment>,
        segmentDir: File,
        unifiedPcm44100Mono: ByteArray,
        outputMp4File: File,
        audioPcmFile: File? = null,
        preMuxedM4aFile: File? = null,
        audioSampleRate: Int = AUDIO_SAMPLE_RATE,
        audioChannels: Int = AUDIO_CHANNELS
    ) {
        val firstSegFile = File(segmentDir, segments.first().fileName)
        var probeExtractor: MediaExtractor? = null
        var m4aAudioExtractor: MediaExtractor? = null
        var audioEncoder: MediaCodec? = null
        var finalMuxer: MediaMuxer? = null

        try {
            probeExtractor = MediaExtractor().apply {
                setDataSource(firstSegFile.absolutePath)
            }
            var videoFormat: MediaFormat? = null
            for (i in 0 until probeExtractor.trackCount) {
                val fmt = probeExtractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    videoFormat = fmt
                    break
                }
            }
            probeExtractor.release()
            probeExtractor = null

            val safeVideoFormat = videoFormat
                ?: throw IllegalStateException("Walang video track sa segment ${firstSegFile.name}.")

            val usePreMuxedM4a = preMuxedM4aFile != null && preMuxedM4aFile.exists() && preMuxedM4aFile.length() > 128L
            finalMuxer = MediaMuxer(outputMp4File.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val videoTrackIndex = finalMuxer.addTrack(safeVideoFormat)

            if (usePreMuxedM4a) {
                m4aAudioExtractor = MediaExtractor().apply {
                    setDataSource(preMuxedM4aFile!!.absolutePath)
                }
                var m4aTrackIdx = -1
                var m4aFormat: MediaFormat? = null
                for (i in 0 until m4aAudioExtractor.trackCount) {
                    val fmt = m4aAudioExtractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        m4aTrackIdx = i
                        m4aFormat = fmt
                        break
                    }
                }
                if (m4aTrackIdx < 0 || m4aFormat == null) {
                    throw IllegalStateException("Walang audio track sa CleanM4aMuxer output.")
                }
                m4aAudioExtractor.selectTrack(m4aTrackIdx)
                val audioTrackIndex = finalMuxer.addTrack(m4aFormat)
                finalMuxer.start()

                val sampleBuf = ByteBuffer.allocateDirect(2 * 1024 * 1024)
                val muxInfo = MediaCodec.BufferInfo()
                var lastWrittenVideoPtsUs = -1L

                for (seg in segments) {
                    coroutineContext.ensureActive()
                    val segFile = File(segmentDir, seg.fileName)
                    val extractor = MediaExtractor()
                    try {
                        extractor.setDataSource(segFile.absolutePath)
                        var segTrack = -1
                        for (t in 0 until extractor.trackCount) {
                            val mime = extractor.getTrackFormat(t).getString(MediaFormat.KEY_MIME).orEmpty()
                            if (mime.startsWith("video/")) {
                                segTrack = t
                                break
                            }
                        }
                        if (segTrack < 0) continue
                        extractor.selectTrack(segTrack)

                        val basePtsUs = seg.startFrame.toLong() * FRAME_DURATION_US
                        while (true) {
                            coroutineContext.ensureActive()
                            sampleBuf.clear()
                            val sampleSize = extractor.readSampleData(sampleBuf, 0)
                            if (sampleSize < 0) break
                            val rawSamplePtsUs = extractor.sampleTime.coerceAtLeast(0L)
                            var globalPtsUs = basePtsUs + rawSamplePtsUs
                            if (globalPtsUs <= lastWrittenVideoPtsUs) {
                                globalPtsUs = lastWrittenVideoPtsUs + FRAME_DURATION_US
                            }
                            lastWrittenVideoPtsUs = globalPtsUs
                            val sampleFlags = extractor.sampleFlags
                            val codecFlags = if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                                MediaCodec.BUFFER_FLAG_KEY_FRAME
                            } else {
                                0
                            }
                            muxInfo.set(0, sampleSize, globalPtsUs, codecFlags)
                            finalMuxer.writeSampleData(videoTrackIndex, sampleBuf, muxInfo)
                            extractor.advance()
                        }
                    } finally {
                        runCatching { extractor.release() }
                    }
                }

                // Stream clean AAC-LC packets from CleanM4aMuxer output
                val audioSampleBuf = ByteBuffer.allocateDirect(512 * 1024)
                var lastWrittenAudioPtsUs = -1L
                while (true) {
                    coroutineContext.ensureActive()
                    audioSampleBuf.clear()
                    val sampleSize = m4aAudioExtractor.readSampleData(audioSampleBuf, 0)
                    if (sampleSize < 0) break
                    var ptsUs = m4aAudioExtractor.sampleTime.coerceAtLeast(0L)
                    if (ptsUs <= lastWrittenAudioPtsUs) {
                        ptsUs = lastWrittenAudioPtsUs + 1L
                    }
                    lastWrittenAudioPtsUs = ptsUs
                    val aFlags = m4aAudioExtractor.sampleFlags
                    val codecFlags = if ((aFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else 0
                    muxInfo.set(0, sampleSize, ptsUs, codecFlags)
                    finalMuxer.writeSampleData(audioTrackIndex, audioSampleBuf, muxInfo)
                    m4aAudioExtractor.advance()
                }

                finalMuxer.stop()
                return
            }

            // Fallback / direct PCM encoding path (supports both 44.1k mono ByteArray and streaming 48k stereo File)
            val safeSampleRate = audioSampleRate.coerceAtLeast(8000)
            val safeChannels = audioChannels.coerceIn(1, 2)
            val frameStrideBytes = safeChannels * 2
            val bitrate = if (safeChannels >= 2 || safeSampleRate >= 48000) MASTER_AUDIO_BITRATE else AUDIO_BITRATE

            val pcmBytesToEncode: ByteArray = if (audioPcmFile != null && audioPcmFile.exists()) {
                audioPcmFile.readBytes()
            } else {
                unifiedPcm44100Mono
            }

            val audioFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                safeSampleRate,
                safeChannels
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32768)
            }
            audioEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            audioEncoder.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            audioEncoder.start()

            var audioTrackIndex = -1
            var muxerStarted = false
            val pendingAudio = mutableListOf<PendingPacket>()

            var pcmOffset = 0
            var audioFramesFed = 0L
            var audioInputDone = false
            var audioOutputDone = false
            val audioBufferInfo = MediaCodec.BufferInfo()

            fun feedAudioStep(allowEos: Boolean) {
                if (audioInputDone) return
                if (!allowEos && pcmOffset >= pcmBytesToEncode.size) return
                val inIdx = audioEncoder.dequeueInputBuffer(5_000)
                if (inIdx >= 0) {
                    val inBuf = audioEncoder.getInputBuffer(inIdx)!!
                    inBuf.clear()
                    if (pcmOffset >= pcmBytesToEncode.size) {
                        val ptsUs = (audioFramesFed * 1_000_000L) / safeSampleRate
                        audioEncoder.queueInputBuffer(
                            inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        audioInputDone = true
                    } else {
                        val rawCap = minOf(inBuf.remaining(), pcmBytesToEncode.size - pcmOffset)
                        val toCopy = (rawCap / frameStrideBytes) * frameStrideBytes
                        if (toCopy <= 0) {
                            val ptsUs = (audioFramesFed * 1_000_000L) / safeSampleRate
                            audioEncoder.queueInputBuffer(
                                inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            audioInputDone = true
                        } else {
                            inBuf.put(pcmBytesToEncode, pcmOffset, toCopy)
                            val ptsUs = (audioFramesFed * 1_000_000L) / safeSampleRate
                            pcmOffset += toCopy
                            audioFramesFed += (toCopy / frameStrideBytes)
                            audioEncoder.queueInputBuffer(inIdx, 0, toCopy, ptsUs, 0)
                        }
                    }
                }
            }

            fun drainAudioStep(blockingTimeoutUs: Long) {
                while (!audioOutputDone) {
                    val outIdx = audioEncoder.dequeueOutputBuffer(audioBufferInfo, blockingTimeoutUs)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (audioTrackIndex == -1) {
                                audioTrackIndex = finalMuxer.addTrack(audioEncoder.outputFormat)
                                finalMuxer.start()
                                muxerStarted = true
                                for (pkt in pendingAudio) {
                                    finalMuxer.writeSampleData(audioTrackIndex, ByteBuffer.wrap(pkt.data), pkt.info)
                                }
                                pendingAudio.clear()
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = audioEncoder.getOutputBuffer(outIdx)
                            if ((audioBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                audioBufferInfo.size > 0 && outBuf != null
                            ) {
                                outBuf.position(audioBufferInfo.offset)
                                outBuf.limit(audioBufferInfo.offset + audioBufferInfo.size)
                                if (muxerStarted) {
                                    finalMuxer.writeSampleData(audioTrackIndex, outBuf, audioBufferInfo)
                                } else {
                                    val copy = ByteArray(audioBufferInfo.size)
                                    outBuf.get(copy)
                                    val infoCopy = MediaCodec.BufferInfo().apply {
                                        set(0, copy.size, audioBufferInfo.presentationTimeUs, audioBufferInfo.flags)
                                    }
                                    pendingAudio.add(PendingPacket(copy, infoCopy))
                                }
                            }
                            audioEncoder.releaseOutputBuffer(outIdx, false)
                            if ((audioBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                audioOutputDone = true
                            }
                        }
                    }
                }
            }

            // Prime AAC format before streaming video samples
            var primeTries = 0
            while (audioTrackIndex == -1 && primeTries < 60) {
                coroutineContext.ensureActive()
                if (pcmOffset < pcmBytesToEncode.size) {
                    feedAudioStep(allowEos = false)
                } else {
                    feedAudioStep(allowEos = true)
                }
                drainAudioStep(5_000)
                primeTries++
            }
            if (!muxerStarted) {
                throw IllegalStateException("Hindi nakapaglabas ng AAC audio format ang MediaCodec.")
            }

            // Stream all encoded H.264 video segments into the final MP4 with exact monotonic PTS
            val sampleBufSize = 2 * 1024 * 1024
            val sampleBuf = ByteBuffer.allocateDirect(sampleBufSize)
            val muxInfo = MediaCodec.BufferInfo()
            var lastWrittenVideoPtsUs = -1L

            for (seg in segments) {
                coroutineContext.ensureActive()
                val segFile = File(segmentDir, seg.fileName)
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(segFile.absolutePath)
                    var segTrack = -1
                    for (t in 0 until extractor.trackCount) {
                        val mime = extractor.getTrackFormat(t).getString(MediaFormat.KEY_MIME).orEmpty()
                        if (mime.startsWith("video/")) {
                            segTrack = t
                            break
                        }
                    }
                    if (segTrack < 0) continue
                    extractor.selectTrack(segTrack)

                    val basePtsUs = seg.startFrame.toLong() * FRAME_DURATION_US
                    while (true) {
                        coroutineContext.ensureActive()
                        sampleBuf.clear()
                        val sampleSize = extractor.readSampleData(sampleBuf, 0)
                        if (sampleSize < 0) break
                        val rawSamplePtsUs = extractor.sampleTime.coerceAtLeast(0L)
                        var globalPtsUs = basePtsUs + rawSamplePtsUs
                        if (globalPtsUs <= lastWrittenVideoPtsUs) {
                            globalPtsUs = lastWrittenVideoPtsUs + FRAME_DURATION_US
                        }
                        lastWrittenVideoPtsUs = globalPtsUs
                        val sampleFlags = extractor.sampleFlags
                        val codecFlags = if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else {
                            0
                        }
                        muxInfo.set(0, sampleSize, globalPtsUs, codecFlags)
                        finalMuxer.writeSampleData(videoTrackIndex, sampleBuf, muxInfo)
                        extractor.advance()
                    }
                } finally {
                    runCatching { extractor.release() }
                }
            }

            // Encode & drain remaining AAC audio
            var audioStalls = 0
            while (!audioOutputDone) {
                coroutineContext.ensureActive()
                if (!audioInputDone) {
                    feedAudioStep(allowEos = pcmOffset >= pcmBytesToEncode.size)
                }
                drainAudioStep(10_000)
                audioStalls++
                if (audioStalls > 10_000) {
                    throw IllegalStateException("Nag-timeout ang AAC audio encoding habang nagmu-mux.")
                }
            }

            finalMuxer.stop()
        } finally {
            runCatching { probeExtractor?.release() }
            runCatching { m4aAudioExtractor?.release() }
            runCatching { audioEncoder?.stop() }
            runCatching { audioEncoder?.release() }
            runCatching { finalMuxer?.release() }
        }
    }

    private fun verifyMuxedMp4(
        mp4File: File,
        expectedDurationMs: Long,
        onWarning: ((String) -> Unit)? = null
    ) {
        if (!mp4File.exists() || mp4File.length() < 1024L) {
            throw IllegalStateException("Walang laman o kulang ang nabuong MP4 file.")
        }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(mp4File.absolutePath)
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
                .equals("yes", ignoreCase = true)
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                .equals("yes", ignoreCase = true)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val err = RenderHealthUtils.validateMuxedMediaMetadata(
                hasVideo = hasVideo,
                hasAudio = hasAudio,
                muxedDurationMs = durationMs,
                expectedDurationMs = expectedDurationMs
            )
            if (err != null) {
                throw IllegalStateException(err)
            }

            // Requirement 8: Extract 8 frames evenly spread via MediaMetadataRetriever & check black/identical anomalies
            val safeDurUs = (durationMs.coerceAtLeast(500L)) * 1000L
            val sampledFrames = mutableListOf<IntArray>()
            for (idx in 0 until 8) {
                val frac = (idx + 0.5) / 8.0
                val targetUs = (safeDurUs * frac).toLong().coerceIn(0L, safeDurUs)
                val bmp = runCatching {
                    retriever.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull()
                if (bmp != null) {
                    try {
                        sampledFrames.add(RenderHealthUtils.sampleBitmapPixels(bmp, gridSize = 12))
                    } finally {
                        runCatching { bmp.recycle() }
                    }
                }
            }
            val postMuxWarn = Safe3dSupport.evaluatePostMuxSampleFrames(sampledFrames)
            if (postMuxWarn != null) {
                DiagnosticLogBuffer.record("POST_MUX", postMuxWarn, isError = false)
                onWarning?.invoke(postMuxWarn)
            } else if (sampledFrames.isNotEmpty()) {
                DiagnosticLogBuffer.record(
                    "POST_MUX",
                    "Post-mux verification passed (${sampledFrames.size} sampled frames across ${durationMs}ms)."
                )
            }
        } finally {
            runCatching { retriever.release() }
        }
    }

    private data class EglHolder(
        val display: EGLDisplay,
        val context: EGLContext,
        val surface: EGLSurface
    )

    private data class GlHolder(
        val program: Int,
        val textureId: Int
    )

    private fun setupEgl14(surface: Surface): EglHolder {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display === EGL14.EGL_NO_DISPLAY) {
            throw RuntimeException("Unable to get EGL14 display")
        }
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            throw RuntimeException("Unable to initialize EGL14")
        }

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            0x3142, 1, // EGL_RECORDABLE_ANDROID
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
            throw RuntimeException("Unable to find RGB888+recordable EGL config")
        }

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE
        )
        val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        if (context === EGL14.EGL_NO_CONTEXT) {
            throw RuntimeException("Failed to create EGL14 context")
        }

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        val eglSurface = EGL14.eglCreateWindowSurface(display, configs[0], surface, surfaceAttribs, 0)
        if (eglSurface === EGL14.EGL_NO_SURFACE) {
            throw RuntimeException("Failed to create EGL window surface")
        }

        if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) {
            throw RuntimeException("eglMakeCurrent failed")
        }

        return EglHolder(display, context, eglSurface)
    }

    private fun setupGlQuad(): GlHolder {
        val vertexShaderCode = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = aTexCoord;
            }
        """.trimIndent()

        val fragmentShaderCode = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            void main() {
                gl_FragColor = texture2D(uTexture, vTexCoord);
            }
        """.trimIndent()

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexShaderCode)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentShaderCode)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)

        GLES20.glUseProgram(program)

        val quadVertices = floatArrayOf(
            // X, Y, U, V
            -1f, -1f, 0f, 1f,
             1f, -1f, 1f, 1f,
            -1f,  1f, 0f, 0f,
             1f,  1f, 1f, 0f
        )
        val vb: FloatBuffer = ByteBuffer.allocateDirect(quadVertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(quadVertices)
        vb.position(0)

        val posLoc = GLES20.glGetAttribLocation(program, "aPosition")
        val texLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
        val stride = 4 * 4

        vb.position(0)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, stride, vb)

        vb.position(2)
        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, stride, vb)

        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        val texId = textures[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val samplerLoc = GLES20.glGetUniformLocation(program, "uTexture")
        GLES20.glUniform1i(samplerLoc, 0)

        return GlHolder(program, texId)
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        return shader
    }
}
