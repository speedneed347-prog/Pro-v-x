package com.mediax.downloader.domain

enum class ProcessorCategory(val displayName: String, val defaultOperation: String) {
    WEBPAGE_SCANNER("Webpage Scanner", "Scanning webpage"),
    YTDLP_EXTRACTION("yt-dlp Extraction", "Extracting available formats"),
    VIDEO_DOWNLOAD("Video Download", "Downloading video"),
    AUDIO_DOWNLOAD("Audio Download", "Downloading audio"),
    FFMPEG_PROCESSING("FFmpeg Processing", "Merging audio and video"),
    FFPROBE_VERIFICATION("FFprobe Verification", "Verifying media file"),
    FILE_STORAGE("File Storage", "Saving to MediaX storage"),
    MEDIA_LIBRARY_INDEXING("Media Library Indexing", "Updating library")
}

enum class ProcessorStatus {
    RUNNING,
    COMPLETED,
    FAILED
}

data class ProcessorTask(
    val id: String,
    val taskId: String,
    val category: ProcessorCategory,
    val currentOperation: String,
    val status: ProcessorStatus,
    val progressPercent: Float?, // null => indeterminate progress; never fabricated
    val speedText: String? = null,
    val startedAtMs: Long,
    val updatedAtMs: Long,
    val errorMessage: String? = null
)
