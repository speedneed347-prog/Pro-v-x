package com.mediax.downloader.domain

enum class ResolutionOption(val label: String, val targetHeight: Int?) {
    P144("144p", 144),
    P240("240p", 240),
    P360("360p", 360),
    P480("480p", 480),
    P540("540p", 540),
    P720("720p", 720),
    P1080("1080p", 1080),
    P1440("2K (1440p)", 1440),
    P2160("4K (2160p)", 2160),
    BEST_AVAILABLE("Best Available", null);

    companion object {
        val standardResolutions: List<ResolutionOption> = listOf(
            P144, P240, P360, P480, P540, P720, P1080, P1440, P2160
        )

        fun fromHeight(height: Int?): ResolutionOption? {
            if (height == null || height <= 0) return null
            return standardResolutions.minByOrNull { kotlin.math.abs((it.targetHeight ?: 0) - height) }
                ?.takeIf { kotlin.math.abs((it.targetHeight ?: 0) - height) <= 40 }
        }
    }
}

enum class StreamMode(val label: String) {
    VIDEO_AUDIO("Video + Audio"),
    VIDEO_ONLY("Video Only"),
    AUDIO_ONLY("Audio Only")
}

enum class OutputContainer(val extension: String, val label: String, val isAudioOnly: Boolean) {
    MP4("mp4", "MP4", false),
    MKV("mkv", "MKV", false),
    WEBM("webm", "WebM", false),
    MP3("mp3", "MP3", true),
    M4A("m4a", "M4A", true);

    companion object {
        val videoContainers = listOf(MP4, MKV, WEBM)
        val audioContainers = listOf(MP3, M4A)
    }
}

data class MediaFormatOption(
    val formatId: String,
    val ext: String,
    val width: Int? = null,
    val height: Int? = null,
    val fps: Double? = null,
    val vcodec: String? = null,
    val acodec: String? = null,
    val tbrKbps: Double? = null,
    val abrKbps: Double? = null,
    val fileSizeBytes: Long? = null,
    val formatNote: String? = null,
    val protocol: String? = null,
    val directStreamUrl: String? = null
) {
    val isHls: Boolean get() = protocol?.contains("m3u8", ignoreCase = true) == true
    val isDash: Boolean get() = protocol?.contains("dash", ignoreCase = true) == true || protocol?.contains("mpd", ignoreCase = true) == true

    val hasVideo: Boolean
        get() {
            val cleanV = vcodec?.trim()?.lowercase()
            if (cleanV == "none") return false
            if (!cleanV.isNullOrBlank()) return true
            val extLower = ext.trim().lowercase()
            if (extLower in AUDIO_ONLY_EXTENSIONS) return false
            return height != null || width != null || extLower in VIDEO_EXTENSIONS || isHls || isDash
        }

    val hasAudio: Boolean
        get() {
            val cleanA = acodec?.trim()?.lowercase()
            if (cleanA == "none") return false
            if (!cleanA.isNullOrBlank()) return true
            val extLower = ext.trim().lowercase()
            return extLower in AUDIO_ONLY_EXTENSIONS ||
                (vcodec?.trim()?.lowercase() != "none" && (extLower in MUXED_VIDEO_EXTENSIONS || isHls || isDash))
        }

    val isMuxed: Boolean get() = hasVideo && hasAudio

    val resolutionLabel: String
        get() = when {
            height != null && height > 0 -> "${height}p"
            !formatNote.isNullOrBlank() -> formatNote
            hasAudio && !hasVideo -> "Audio"
            else -> ext.uppercase()
        }

    val summaryLabel: String
        get() = buildString {
            append(formatId)
            append(" • ")
            append(resolutionLabel)
            if (fps != null && fps > 0) append(" ${fps.toInt()}fps")
            append(" ")
            append(ext.uppercase())
            if (hasVideo && !hasAudio) append(" (Video)")
            else if (hasAudio && !hasVideo) append(" (Audio)")
            else if (isMuxed) append(" (Muxed)")
            fileSizeBytes?.let { bytes ->
                if (bytes > 0) {
                    val mb = bytes / (1024.0 * 1024.0)
                    append(String.format(" • %.1f MB", mb))
                }
            }
        }

    companion object {
        private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "ts", "3gp", "ogv", "m3u8")
        private val MUXED_VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "ts", "3gp", "ogv")
        private val AUDIO_ONLY_EXTENSIONS = setOf("mp3", "m4a", "aac", "opus", "ogg", "wav", "flac", "weba")
    }
}

data class DiscoveredMediaItem(
    val entryId: String,
    val indexInPlaylist: Int,
    val title: String,
    val webpageUrl: String,
    val extractor: String,
    val durationSeconds: Long?,
    val thumbnailUrl: String?,
    val uploader: String?,
    val isLive: Boolean,
    val formats: List<MediaFormatOption>,
    val availableResolutions: List<ResolutionOption>,
    val hasAudioStreams: Boolean,
    val hasVideoStreams: Boolean,
    val streamProtocolSummary: String
) {
    val isAudioOnlySource: Boolean get() = !hasVideoStreams && hasAudioStreams
}

data class VideoDownloadConfig(
    val entryId: String,
    val selectedResolution: ResolutionOption,
    val streamMode: StreamMode = StreamMode.VIDEO_AUDIO,
    val container: OutputContainer = OutputContainer.MP4,
    val customFormatId: String? = null
)

sealed class ExtractionResult {
    data class Success(
        val sourceUrl: String,
        val collectionTitle: String?,
        val isPlaylist: Boolean,
        val items: List<DiscoveredMediaItem>,
        val rawStdout: String
    ) : ExtractionResult()

    data class Failure(
        val sourceUrl: String,
        val error: MediaXError,
        val rawStdout: String = "",
        val rawStderr: String = ""
    ) : ExtractionResult()
}

sealed class UrlValidationResult {
    data class Valid(val normalizedUrl: String) : UrlValidationResult()
    data class Invalid(val error: MediaXError) : UrlValidationResult()
}

enum class ExecutionRuntimeMode(val label: String, val shortLabel: String) {
    TERMUX("Termux Backend", "Termux"),
    NATIVE("Native Runtime", "Native")
}

