package com.mediax.downloader.runtime

enum class RuntimePackageId(
    val id: String,
    val displayName: String,
    val roleDescription: String,
    val bundledLibName: String,
    val localRelativePath: String,
    val dependsOn: List<String>
) {
    FFMPEG(
        id = "ffmpeg",
        displayName = "FFmpeg",
        roleDescription = "Audio/video conversion, audio extraction, stream merging, and compression",
        bundledLibName = "libffmpeg.so",
        localRelativePath = "bin/ffmpeg",
        dependsOn = emptyList()
    ),
    FFPROBE(
        id = "ffprobe",
        displayName = "FFprobe",
        roleDescription = "Media container, codec, duration, and 4K stream analyzer",
        bundledLibName = "libffprobe.so",
        localRelativePath = "bin/ffprobe",
        dependsOn = listOf("ffmpeg")
    ),
    PYTHON(
        id = "python",
        displayName = "Python Runtime",
        roleDescription = "Embedded interpreter required to execute Python zipapp yt-dlp natively",
        bundledLibName = "libpython3.so",
        localRelativePath = "bin/python3",
        dependsOn = emptyList()
    ),
    YTDLP(
        id = "yt-dlp",
        displayName = "yt-dlp",
        roleDescription = "Official media extractor & downloader (Python zipapp verified via SHA-256)",
        bundledLibName = "libytdlp.so",
        localRelativePath = "packages/yt-dlp",
        dependsOn = listOf("python", "ffmpeg")
    );

    companion object {
        fun fromId(id: String): RuntimePackageId? = entries.firstOrNull { it.id == id }
    }
}

enum class RuntimePackageStatus(val label: String) {
    MISSING("Not Installed"),
    DOWNLOADING("Downloading"),
    VERIFYING("Verifying"),
    BUNDLED_EXEC_READY("Executable Ready"),
    STAGED_NEEDS_PYTHON("Staged (Needs Python)"),
    REQUIRES_APK_BUNDLE("Needs APK Bundle"),
    OS_EXEC_BLOCKED("Blocked by W^X"),
    ERROR("Error")
}

enum class BinaryFormat {
    ELF,
    ZIPAPP,
    SCRIPT,
    UNKNOWN
}

data class BinaryInspectionResult(
    val format: BinaryFormat,
    val architecture: String?,
    val is64Bit: Boolean = false,
    val isReadable: Boolean = false,
    val isExecutableFlagSet: Boolean = false,
    val sizeBytes: Long = 0L,
    val sha256: String? = null,
    val detail: String = ""
)

data class RuntimePackageRecord(
    val packageId: RuntimePackageId,
    val status: RuntimePackageStatus = RuntimePackageStatus.MISSING,
    val installedVersion: String? = null,
    val latestKnownVersion: String? = null,
    val sha256: String? = null,
    val sha256Verified: Boolean = false,
    val architecture: String? = null,
    val sizeBytes: Long = 0L,
    val resolvedPath: String? = null,
    val sourceUrl: String? = null,
    val isBundledInApk: Boolean = false,
    val isExecutable: Boolean = false,
    val lastUpdatedMs: Long = 0L,
    val downloadProgress: Float? = null,
    val diagnosticMessage: String? = null
) {
    val hasUpdateAvailable: Boolean
        get() = !installedVersion.isNullOrBlank() &&
            !latestKnownVersion.isNullOrBlank() &&
            installedVersion.trim().removePrefix("v") != latestKnownVersion.trim().removePrefix("v")
}

data class RuntimeStorageStats(
    val binBytes: Long = 0L,
    val libBytes: Long = 0L,
    val packagesBytes: Long = 0L,
    val configBytes: Long = 0L,
    val logsBytes: Long = 0L,
    val tempBytes: Long = 0L,
    val downloadsBytes: Long = 0L,
    val manifestsBytes: Long = 0L
) {
    val totalBytes: Long
        get() = binBytes + libBytes + packagesBytes + configBytes + logsBytes +
            tempBytes + downloadsBytes + manifestsBytes
}

data class RuntimeEnvironmentInfo(
    val deviceAbis: List<String> = emptyList(),
    val primaryAbi: String = "unknown",
    val isArm64Device: Boolean = false,
    val androidSdkInt: Int = 0,
    val targetSdkInt: Int = 0,
    val nativeLibraryDir: String = "",
    val runtimeRootPath: String = "",
    val isFilesDirExecRestrictedByOs: Boolean = false,
    val availableStorageBytes: Long = 0L,
    val bundledExecutablesFound: List<String> = emptyList()
)

enum class ProcessExecutionStatus {
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED,
    TIMED_OUT,
    DUPLICATE_REJECTED,
    BLOCKED_BY_OS_POLICY
}

data class ProcessExecutionResult(
    val jobId: String,
    val status: ProcessExecutionStatus,
    val exitCode: Int = -1,
    val stdout: String = "",
    val stderr: String = "",
    val durationMs: Long = 0L,
    val commandPreview: String = "",
    val errorMessage: String? = null
) {
    val isSuccess: Boolean get() = status == ProcessExecutionStatus.COMPLETED && exitCode == 0
}

data class ActiveProcessInfo(
    val jobId: String,
    val label: String,
    val startedAtMs: Long,
    val lastOutputLine: String = ""
)

data class RuntimeLogEntry(
    val timestampMs: Long,
    val level: String,
    val tag: String,
    val message: String
)

enum class RuntimeOverallStatus(val label: String) {
    READY("Native Ready"),
    PARTIAL("Partially Staged"),
    NEEDS_SETUP("Setup Required"),
    WORKING("Working...")
}

data class RuntimeUiState(
    val overallStatus: RuntimeOverallStatus = RuntimeOverallStatus.NEEDS_SETUP,
    val environment: RuntimeEnvironmentInfo = RuntimeEnvironmentInfo(),
    val storageStats: RuntimeStorageStats = RuntimeStorageStats(),
    val packages: List<RuntimePackageRecord> = emptyList(),
    val activeProcesses: List<ActiveProcessInfo> = emptyList(),
    val logs: List<RuntimeLogEntry> = emptyList(),
    val isBusy: Boolean = false,
    val activeOperationLabel: String? = null,
    val lastMessage: String? = null,
    val lastVerificationMs: Long = 0L
)
