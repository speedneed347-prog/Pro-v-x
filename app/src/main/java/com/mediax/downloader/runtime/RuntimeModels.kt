package com.mediax.downloader.runtime

enum class RuntimeComponentKind(val label: String) {
    APK_BUNDLED_NATIVE("APK-Bundled Native Executable"),
    DOWNLOADABLE_PYTHON_PACKAGE("Downloadable Python Package")
}

enum class RuntimePackageId(
    val id: String,
    val displayName: String,
    val roleDescription: String,
    val bundledLibName: String,
    val localRelativePath: String,
    val componentKind: RuntimeComponentKind,
    val dependsOn: List<String>
) {
    FFMPEG(
        id = "ffmpeg",
        displayName = "FFmpeg",
        roleDescription = "Audio/video conversion, extraction, merging, and compression (CLI ELF executable, never loaded via System.loadLibrary)",
        bundledLibName = "libffmpeg.so",
        localRelativePath = "bin/ffmpeg",
        componentKind = RuntimeComponentKind.APK_BUNDLED_NATIVE,
        dependsOn = emptyList()
    ),
    FFPROBE(
        id = "ffprobe",
        displayName = "FFprobe",
        roleDescription = "Media container, codec, duration, and 4K stream inspector (CLI ELF executable)",
        bundledLibName = "libffprobe.so",
        localRelativePath = "bin/ffprobe",
        componentKind = RuntimeComponentKind.APK_BUNDLED_NATIVE,
        dependsOn = listOf("ffmpeg")
    ),
    PYTHON(
        id = "python",
        displayName = "Python Runtime",
        roleDescription = "Android Bionic Python 3 interpreter required to execute yt-dlp zipapp natively",
        bundledLibName = "libpython3.so",
        localRelativePath = "bin/python3",
        componentKind = RuntimeComponentKind.APK_BUNDLED_NATIVE,
        dependsOn = emptyList()
    ),
    YTDLP(
        id = "yt-dlp",
        displayName = "yt-dlp",
        roleDescription = "Official media extractor & downloader (pure-Python zipapp verified via SHA-256)",
        bundledLibName = "libytdlp.so",
        localRelativePath = "packages/yt-dlp",
        componentKind = RuntimeComponentKind.DOWNLOADABLE_PYTHON_PACKAGE,
        dependsOn = listOf("python", "ffmpeg")
    );

    companion object {
        fun fromId(id: String): RuntimePackageId? = entries.firstOrNull { it.id == id }
    }
}

enum class RuntimePackageStatus(val label: String) {
    APK_BUNDLE_AVAILABLE("APK Bundle Available"),
    INSTALLED("Installed"),
    MISSING_FROM_APK("Missing from APK"),
    VERIFICATION_FAILED("Verification Failed"),
    NETWORK_ERROR("Network Error"),
    UPDATE_REQUIRED("Update Required"),
    STAGED_NEEDS_PYTHON("Staged (Needs Python)"),
    DOWNLOADING("Downloading"),
    VERIFYING("Verifying"),
    MISSING("Not Installed")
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
    val elfType: String? = null,
    val elfInterpreter: String? = null,
    val isPieOrShared: Boolean = false,
    val isAndroidBionicCompatible: Boolean? = null,
    val is16KbPageAligned: Boolean? = null,
    val isReadable: Boolean = false,
    val isExecutableFlagSet: Boolean = false,
    val sizeBytes: Long = 0L,
    val sha256: String? = null,
    val neededLibraries: List<String> = emptyList(),
    val soname: String? = null,
    val runpath: String? = null,
    val isSelfContainedSystemOnly: Boolean? = null,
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
    val elfInterpreter: String? = null,
    val isAndroidBionicCompatible: Boolean? = null,
    val is16KbPageAligned: Boolean? = null,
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
    val extractNativeLibsEnabled: Boolean = false,
    val nativeLibraryDir: String = "",
    val runtimeRootPath: String = "",
    val isFilesDirExecRestrictedByOs: Boolean = false,
    val availableStorageBytes: Long = 0L,
    val bundledExecutablesFound: List<String> = emptyList()
)

data class GitHubConnectionReport(
    val checkedAtMs: Long = 0L,
    val hasInternetPermission: Boolean = false,
    val isNetworkConnected: Boolean = false,
    val hasValidatedInternet: Boolean = false,
    val activeTransport: String = "None",
    val systemDnsResolved: Boolean = false,
    val systemDnsAddresses: List<String> = emptyList(),
    val systemDnsError: String? = null,
    val dohFallbackAttempted: Boolean = false,
    val dohFallbackResolved: Boolean = false,
    val dohAddresses: List<String> = emptyList(),
    val dohError: String? = null,
    val httpsReachable: Boolean = false,
    val httpStatusCode: Int? = null,
    val tlsProtocol: String? = null,
    val rateLimitRemaining: String? = null,
    val latencyMs: Long = 0L,
    val latestYtDlpVersion: String? = null,
    val errorSummary: String? = null,
    val recommendation: String = ""
) {
    val isHealthy: Boolean get() = hasInternetPermission && httpsReachable
}

data class BinaryCompatEntry(
    val packageId: RuntimePackageId,
    val expectedBundledPath: String,
    val foundPath: String? = null,
    val isPresent: Boolean = false,
    val isCompatible: Boolean = false,
    val formatDetail: String = "",
    val abiDetail: String = "",
    val libcDetail: String = "",
    val pageAlignmentDetail: String = "",
    val executablePermissionOk: Boolean = false,
    val versionOutput: String? = null,
    val issueSummary: String? = null
)

data class BinaryCompatibilityReport(
    val checkedAtMs: Long = 0L,
    val deviceAbis: List<String> = emptyList(),
    val primaryAbi: String = "unknown",
    val androidSdkInt: Int = 0,
    val targetSdkInt: Int = 0,
    val extractNativeLibsEnabled: Boolean = false,
    val nativeLibraryDir: String = "",
    val isFilesDirExecRestricted: Boolean = false,
    val entries: List<BinaryCompatEntry> = emptyList(),
    val summary: String = ""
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
    READY("Installed"),
    PARTIAL("Partially Ready"),
    MISSING_BUNDLE("Missing from APK"),
    NETWORK_ERROR("Network Error"),
    VERIFICATION_FAILED("Verification Failed"),
    WORKING("Working...")
}

data class RuntimeUiState(
    val overallStatus: RuntimeOverallStatus = RuntimeOverallStatus.MISSING_BUNDLE,
    val environment: RuntimeEnvironmentInfo = RuntimeEnvironmentInfo(),
    val storageStats: RuntimeStorageStats = RuntimeStorageStats(),
    val packages: List<RuntimePackageRecord> = emptyList(),
    val activeProcesses: List<ActiveProcessInfo> = emptyList(),
    val logs: List<RuntimeLogEntry> = emptyList(),
    val githubReport: GitHubConnectionReport? = null,
    val compatibilityReport: BinaryCompatibilityReport? = null,
    val isBusy: Boolean = false,
    val activeOperationLabel: String? = null,
    val lastMessage: String? = null,
    val lastVerificationMs: Long = 0L
)
