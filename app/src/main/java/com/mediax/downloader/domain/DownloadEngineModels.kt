package com.mediax.downloader.domain

enum class ExternalEngineType(val displayName: String, val binaryName: String) {
    YTDLP("yt-dlp", "yt-dlp")
}

enum class MediaUtilityType(val displayName: String, val binaryName: String) {
    FFMPEG("FFmpeg", "ffmpeg"),
    FFPROBE("FFprobe", "ffprobe")
}

enum class InstallState {
    UNKNOWN,
    CHECKING,
    INSTALLED,
    MISSING,
    ERROR
}

data class EngineToolStatus(
    val name: String,
    val roleLabel: String,
    val state: InstallState = InstallState.UNKNOWN,
    val version: String? = null,
    val executablePath: String? = null,
    val architecture: String? = null,
    val lastCheckedMs: Long = 0L,
    val diagnosticMessage: String? = null
) {
    val isReady: Boolean get() = state == InstallState.INSTALLED && !executablePath.isNullOrBlank()
}

data class TermuxEnvironmentStatus(
    val isTermuxInstalled: Boolean = false,
    val termuxVersionName: String? = null,
    val hasRunCommandPermission: Boolean = false,
    val allowExternalAppsConfigured: Boolean? = null,
    val architecture: String? = null,
    val pythonPath: String? = null,
    val lastProbeError: MediaXError? = null,
    val lastCheckedMs: Long = 0L
) {
    val isConnected: Boolean
        get() = isTermuxInstalled && hasRunCommandPermission && allowExternalAppsConfigured != false && lastProbeError == null
}

data class TermuxExecutionResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val internalErrorCode: Int = 0,
    val internalErrorMessage: String? = null
) {
    val isSuccess: Boolean get() = exitCode == 0 && internalErrorCode == 0
}

data class CommandLogEntry(
    val id: Long = System.nanoTime(),
    val timestampMs: Long = System.currentTimeMillis(),
    val commandTitle: String,
    val stdout: String,
    val stderr: String,
    val exitCode: Int
)
