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

enum class EngineProbeTarget(val binaryName: String, val keyPrefix: String, val versionArg: String) {
    YTDLP("yt-dlp", "YTDLP", "--version"),
    FFMPEG("ffmpeg", "FFMPEG", "-version"),
    FFPROBE("ffprobe", "FFPROBE", "-version")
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
    val isRunCommandServiceAvailable: Boolean = false,
    val hasRunCommandPermission: Boolean = false,
    val allowExternalAppsConfigured: Boolean? = null,
    val isChecking: Boolean = false,
    val architecture: String? = null,
    val pythonPath: String? = null,
    val hasBeautifulSoup: Boolean = false,
    val hasRequests: Boolean = false,
    val lastProbeError: MediaXError? = null,
    val lastCheckedMs: Long = 0L
) {
    val hasHtmlExtractorPackages: Boolean
        get() = !pythonPath.isNullOrBlank() && hasBeautifulSoup && hasRequests

    val isConnected: Boolean
        get() = isTermuxInstalled &&
            isRunCommandServiceAvailable &&
            hasRunCommandPermission &&
            allowExternalAppsConfigured != false &&
            lastProbeError == null
}

data class TermuxExecutionResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val internalErrorCode: Int = 0,
    val internalErrorMessage: String? = null,
    val stdoutOriginalLength: Int = stdout.length,
    val stderrOriginalLength: Int = stderr.length
) {
    /**
     * Termux returns Activity.RESULT_OK (-1) or 0 in RESULT_ERR when no internal plugin error occurred.
     * MediaX client-side errors use codes <= -2, and Termux plugin errors use codes > 0 or non-blank errmsg.
     */
    val hasInternalError: Boolean
        get() = internalErrorCode > 0 ||
            internalErrorCode <= -2 ||
            !internalErrorMessage.isNullOrBlank()

    val isStdoutTruncated: Boolean get() = stdoutOriginalLength > stdout.length
    val isStderrTruncated: Boolean get() = stderrOriginalLength > stderr.length

    val isSuccess: Boolean get() = exitCode == 0 && !hasInternalError

    fun detailedDiagnostic(): String {
        val parts = buildList {
            if (stderr.isNotBlank()) add(stderr.trim())
            if (!internalErrorMessage.isNullOrBlank() && internalErrorMessage != stderr.trim()) {
                add(internalErrorMessage.trim())
            }
            if (isStdoutTruncated) {
                add("stdout truncated (${stdout.length}/$stdoutOriginalLength bytes)")
            }
        }
        return if (parts.isNotEmpty()) {
            parts.joinToString(" • ")
        } else {
            "Command failed (exitCode=$exitCode, err=$internalErrorCode)"
        }
    }
}

data class CommandLogEntry(
    val id: Long = System.nanoTime(),
    val timestampMs: Long = System.currentTimeMillis(),
    val commandTitle: String,
    val stdout: String,
    val stderr: String,
    val exitCode: Int,
    val internalErrorCode: Int = 0,
    val internalErrorMessage: String? = null
)
