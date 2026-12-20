package com.mediax.downloader.data

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import java.io.File
import java.nio.ByteBuffer

sealed class AudioExtractionOutcome {
    data class Extracted(
        val file: File,
        val containerExt: String,
        val audioCodec: String?,
        val fileSizeBytes: Long
    ) : AudioExtractionOutcome()

    data class LinkedAudioFallback(
        val reason: String
    ) : AudioExtractionOutcome()
}

object AudioLibraryExtractor {

    private const val DEFAULT_BUFFER_BYTES = 1024 * 1024

    /**
     * Returns only visible items for the main Library tab, excluding extracted/linked audio copies
     * that belong strictly inside the dedicated Audio Library tab.
     */
    fun filterMainLibraryItems(allItems: List<MediaLibraryEntity>): List<MediaLibraryEntity> {
        return allItems.filter { item ->
            !item.isHidden &&
                !(item.mediaType == LibraryMediaType.AUDIO.name && !item.sourceMediaId.isNullOrBlank())
        }
    }

    /**
     * Returns only unlocked, visible AUDIO entries whose parent video (if extracted/linked)
     * is also unlocked and visible. Locked/hidden media are strictly excluded.
     */
    fun filterUnlockedAudioLibrary(allItems: List<MediaLibraryEntity>): List<MediaLibraryEntity> {
        val protectedIds = allItems
            .filter { it.isLocked || it.isHidden }
            .mapTo(hashSetOf()) { it.id }
        return allItems.filter { item ->
            item.mediaType == LibraryMediaType.AUDIO.name &&
                !item.isLocked &&
                !item.isHidden &&
                (item.sourceMediaId == null || item.sourceMediaId !in protectedIds)
        }
    }

    /**
     * Returns unlocked, visible VIDEO items that do not yet have an entry in the Audio Library.
     */
    fun filterExtractableUnlockedVideos(allItems: List<MediaLibraryEntity>): List<MediaLibraryEntity> {
        val existingSourceIds = existingAudioSourceIds(allItems)
        return allItems.filter { item ->
            item.mediaType == LibraryMediaType.VIDEO.name &&
                !item.isLocked &&
                !item.isHidden &&
                item.id !in existingSourceIds
        }
    }

    fun existingAudioSourceIds(allItems: List<MediaLibraryEntity>): Set<String> {
        return allItems
            .filter { it.mediaType == LibraryMediaType.AUDIO.name }
            .mapNotNullTo(hashSetOf()) { item -> item.sourceMediaId?.takeIf { it.isNotBlank() } }
    }

    fun isLinkedAudioCopy(item: MediaLibraryEntity, allItems: List<MediaLibraryEntity>): Boolean {
        if (item.mediaType != LibraryMediaType.AUDIO.name || item.sourceMediaId.isNullOrBlank()) return false
        return allItems.any { other ->
            other.id != item.id && other.filePath == item.filePath
        }
    }

    /**
     * Performs lossless on-device audio extraction using Android MediaExtractor + MediaMuxer
     * without touching the original video file. Falls back cleanly to a linked audio-only
     * entry when a container/codec cannot be remuxed directly by MediaMuxer.
     */
    fun extractAudioFromVideo(
        storage: PrivateMediaStorage,
        videoItem: MediaLibraryEntity
    ): AudioExtractionOutcome {
        val sourceFile = File(videoItem.filePath)
        if (!sourceFile.exists() || !sourceFile.isFile || sourceFile.length() <= 0L) {
            return AudioExtractionOutcome.LinkedAudioFallback("Source file unavailable for extraction")
        }

        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var outputFile: File? = null

        return try {
            extractor.setDataSource(sourceFile.absolutePath)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) {
                return AudioExtractionOutcome.LinkedAudioFallback("No extractable audio track detected")
            }

            val mime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty().lowercase()
            val (muxFormat, ext, codecLabel) = when {
                mime == MediaFormat.MIMETYPE_AUDIO_AAC || mime.contains("mp4a") ->
                    Triple(MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4, "m4a", "aac")
                (mime == MediaFormat.MIMETYPE_AUDIO_OPUS || mime == MediaFormat.MIMETYPE_AUDIO_VORBIS) &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP ->
                    Triple(
                        MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM,
                        "webm",
                        if (mime.contains("opus")) "opus" else "vorbis"
                    )
                else -> {
                    return AudioExtractionOutcome.LinkedAudioFallback(
                        "Codec ($mime) linked in audio-only mode"
                    )
                }
            }

            outputFile = storage.createDestinationFile(
                taskId = "aud_${videoItem.id}",
                title = videoItem.title,
                extension = ext
            )
            if (outputFile.exists()) {
                outputFile.delete()
            }

            extractor.selectTrack(audioTrackIndex)
            muxer = MediaMuxer(outputFile.absolutePath, muxFormat)
            val muxTrackIndex = muxer.addTrack(audioFormat)
            muxer.start()

            val maxInputSize = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(64 * 1024)
            } else {
                DEFAULT_BUFFER_BYTES
            }
            val buffer = ByteBuffer.allocate(maxInputSize)
            val bufferInfo = MediaCodec.BufferInfo()
            var wroteSample = false

            while (true) {
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs < 0L) {
                    extractor.advance()
                    continue
                }
                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = sampleTimeUs
                bufferInfo.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer.writeSampleData(muxTrackIndex, buffer, bufferInfo)
                wroteSample = true
                extractor.advance()
            }

            muxer.stop()
            muxer.release()
            muxer = null

            if (!wroteSample || !outputFile.exists() || outputFile.length() <= 0L) {
                outputFile.delete()
                AudioExtractionOutcome.LinkedAudioFallback("Extraction produced no audio samples")
            } else {
                AudioExtractionOutcome.Extracted(
                    file = outputFile,
                    containerExt = ext,
                    audioCodec = codecLabel,
                    fileSizeBytes = outputFile.length()
                )
            }
        } catch (e: Exception) {
            runCatching { muxer?.release() }
            runCatching { outputFile?.delete() }
            AudioExtractionOutcome.LinkedAudioFallback(e.message ?: "Linked in audio-only mode")
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }
}
