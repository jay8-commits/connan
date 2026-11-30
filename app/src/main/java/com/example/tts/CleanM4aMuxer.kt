package com.example.tts

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer

/**
 * Zero-FFmpeg metadata-free AAC-LC `.m4a` muxer backed by Android `MediaCodec` + `MediaMuxer`.
 * Creates a brand-new ISO BMFF `.m4a` container with only the clean audio track (no inherited tags).
 */
object CleanM4aMuxer {

    const val DEFAULT_SAMPLE_RATE = 48000
    const val DEFAULT_CHANNELS = 2
    const val DEFAULT_AAC_BITRATE = 192_000
    private const val STREAM_CHUNK_BYTES = 16 * 1024

    fun muxPcm48kStereoFileToM4a(
        pcmFile: File,
        outputM4aFile: File,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        channelCount: Int = DEFAULT_CHANNELS,
        bitrateBps: Int = DEFAULT_AAC_BITRATE
    ): File {
        require(pcmFile.exists() && pcmFile.length() >= 4L) {
            "PCM file missing or empty: ${pcmFile.absolutePath}"
        }
        return pcmFile.inputStream().buffered(STREAM_CHUNK_BYTES).use { stream ->
            muxPcm48kStereoStreamToM4a(
                pcmInput = stream,
                outputM4aFile = outputM4aFile,
                sampleRate = sampleRate,
                channelCount = channelCount,
                bitrateBps = bitrateBps
            )
        }
    }

    fun muxPcm48kStereoBytesToM4a(
        pcmBytes: ByteArray,
        outputM4aFile: File,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        channelCount: Int = DEFAULT_CHANNELS,
        bitrateBps: Int = DEFAULT_AAC_BITRATE
    ): File {
        require(pcmBytes.size >= 4) { "PCM buffer too small to mux into .m4a" }
        return ByteArrayInputStream(pcmBytes).use { stream ->
            muxPcm48kStereoStreamToM4a(
                pcmInput = stream,
                outputM4aFile = outputM4aFile,
                sampleRate = sampleRate,
                channelCount = channelCount,
                bitrateBps = bitrateBps
            )
        }
    }

    fun muxPcm48kStereoStreamToM4a(
        pcmInput: InputStream,
        outputM4aFile: File,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        channelCount: Int = DEFAULT_CHANNELS,
        bitrateBps: Int = DEFAULT_AAC_BITRATE
    ): File {
        outputM4aFile.parentFile?.let { parent ->
            if (!parent.exists()) parent.mkdirs()
        }
        // Delete any pre-existing file so the container starts completely clean with zero stale atoms/metadata.
        if (outputM4aFile.exists()) {
            outputM4aFile.delete()
        }

        val frameStrideBytes = (channelCount.coerceAtLeast(1) * 2)
        val audioFormat = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            sampleRate,
            channelCount
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, STREAM_CHUNK_BYTES * 2)
        }

        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        val pendingPackets = mutableListOf<Pair<ByteArray, MediaCodec.BufferInfo>>()

        try {
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            muxer = MediaMuxer(outputM4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var audioTrackIndex = -1
            var muxerStarted = false

            val readScratch = ByteArray(STREAM_CHUNK_BYTES)
            var scratchLen = 0
            var scratchPos = 0
            var reachedStreamEof = false

            var framesFed = 0L
            var inputDone = false
            var outputDone = false
            val info = MediaCodec.BufferInfo()
            var stallCount = 0

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = encoder.dequeueInputBuffer(5_000)
                    if (inIdx >= 0) {
                        val inBuf = encoder.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        val maxCap = (inBuf.remaining() / frameStrideBytes) * frameStrideBytes

                        if (scratchPos >= scratchLen && !reachedStreamEof) {
                            val read = pcmInput.read(readScratch)
                            if (read < 0) {
                                reachedStreamEof = true
                                scratchLen = 0
                                scratchPos = 0
                            } else {
                                scratchLen = read - (read % frameStrideBytes)
                                scratchPos = 0
                            }
                        }

                        if (scratchPos < scratchLen && maxCap > 0) {
                            val toCopy = minOf(maxCap, scratchLen - scratchPos)
                            val ptsUs = (framesFed * 1_000_000L) / sampleRate
                            inBuf.put(readScratch, scratchPos, toCopy)
                            scratchPos += toCopy
                            framesFed += (toCopy / frameStrideBytes)
                            encoder.queueInputBuffer(inIdx, 0, toCopy, ptsUs, 0)
                        } else if (reachedStreamEof) {
                            val ptsUs = (framesFed * 1_000_000L) / sampleRate
                            encoder.queueInputBuffer(
                                inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        }
                    }
                }

                val outIdx = encoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        stallCount++
                        if (stallCount > 4_000) {
                            throw IllegalStateException("CleanM4aMuxer timed out waiting for AAC-LC encoder output.")
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        stallCount = 0
                        if (audioTrackIndex == -1) {
                            audioTrackIndex = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                            for ((bytes, pktInfo) in pendingPackets) {
                                muxer.writeSampleData(audioTrackIndex, ByteBuffer.wrap(bytes), pktInfo)
                            }
                            pendingPackets.clear()
                        }
                    }
                    outIdx >= 0 -> {
                        stallCount = 0
                        val outBuf = encoder.getOutputBuffer(outIdx)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                            info.size > 0 && outBuf != null
                        ) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            if (muxerStarted) {
                                muxer.writeSampleData(audioTrackIndex, outBuf, info)
                            } else {
                                val copy = ByteArray(info.size)
                                outBuf.get(copy)
                                val infoCopy = MediaCodec.BufferInfo().apply {
                                    set(0, copy.size, info.presentationTimeUs, info.flags)
                                }
                                pendingPackets.add(copy to infoCopy)
                            }
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            if (muxerStarted) {
                muxer.stop()
            }
            require(outputM4aFile.exists() && outputM4aFile.length() > 128L) {
                "CleanM4aMuxer produced an empty .m4a file"
            }
            return outputM4aFile
        } finally {
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { muxer?.release() }
        }
    }
}
