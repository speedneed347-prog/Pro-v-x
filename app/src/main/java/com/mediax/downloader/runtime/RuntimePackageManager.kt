package com.mediax.downloader.runtime

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class OfficialYtDlpRelease(
    val tagVersion: String,
    val assetUrl: String,
    val checksumsUrl: String,
    val assetSizeBytes: Long
)

class RuntimePackageManager(
    private val context: Context,
    val paths: RuntimePaths = RuntimePaths(context),
    val processEngine: RuntimeProcessEngine = RuntimeProcessEngine(paths),
    private val httpClient: OkHttpClient = RuntimeNetworkDiagnostics.createResilientHttpClient { fallbackMsg ->
        paths.appendLog("INFO", "DNS", fallbackMsg)
    },
    val bundleExtractor: RuntimeBundleExtractor = RuntimeBundleExtractor(context, paths)
) {

    private val _uiState = MutableStateFlow(RuntimeUiState())
    val uiState: StateFlow<RuntimeUiState> = _uiState.asStateFlow()

    @Volatile
    private var activeHttpCall: Call? = null

    init {
        paths.ensureDirectories()
        refreshStateSync()
    }

    fun getEnvironmentInfo(): RuntimeEnvironmentInfo {
        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        val nativeDir = paths.nativeLibraryDir
        val bundledFound = nativeDir.listFiles()
            ?.filter {
                it.isFile && (
                    it.name.contains("ffmpeg") ||
                        it.name.contains("ffprobe") ||
                        it.name.contains("python") ||
                        it.name.contains("ytdlp")
                    )
            }
            ?.map { it.name }
            ?.sorted()
            .orEmpty()
        val flags = context.applicationInfo?.flags ?: 0
        val extractNativeLibs = (flags and ApplicationInfo.FLAG_EXTRACT_NATIVE_LIBS) != 0

        return RuntimeEnvironmentInfo(
            deviceAbis = abis,
            primaryAbi = abis.firstOrNull() ?: "unknown",
            isArm64Device = abis.any { it.equals("arm64-v8a", ignoreCase = true) },
            androidSdkInt = Build.VERSION.SDK_INT,
            targetSdkInt = context.applicationInfo?.targetSdkVersion ?: 0,
            extractNativeLibsEnabled = extractNativeLibs,
            nativeLibraryDir = paths.nativeLibraryDirPath.ifBlank { "(unavailable)" },
            runtimeRootPath = paths.rootDir.absolutePath,
            isFilesDirExecRestrictedByOs = (context.applicationInfo?.targetSdkVersion ?: 0) >= Build.VERSION_CODES.Q,
            availableStorageBytes = paths.availableInternalStorageBytes(),
            bundledExecutablesFound = bundledFound
        )
    }

    fun refreshStateSync() {
        paths.ensureDirectories()
        val env = getEnvironmentInfo()
        val stored = paths.loadManifest()
        val records = RuntimePackageId.entries.map { pkgId ->
            inspectPackageOnDisk(pkgId, stored[pkgId], env)
        }
        paths.saveManifest(records)
        _uiState.update {
            it.copy(
                overallStatus = computeOverallStatus(records, it.isBusy),
                environment = env,
                storageStats = paths.computeStorageStats(),
                packages = records,
                logs = paths.readRecentLogs()
            )
        }
    }

    suspend fun refreshState() = withContext(Dispatchers.IO) {
        bundleExtractor.ensureExtracted(force = false)
        refreshStateSync()
    }

    suspend fun checkGitHubConnection(): GitHubConnectionReport = withContext(Dispatchers.IO) {
        setBusy(true, "Checking DNS & HTTPS connection to api.github.com...")
        val report = RuntimeNetworkDiagnostics.checkGitHubConnection(
            context = context,
            httpClient = httpClient,
            releaseApiUrl = YTDLP_LATEST_RELEASE_API,
            host = GITHUB_API_HOST
        )
        val level = if (report.isHealthy) "INFO" else "ERROR"
        val logMsg = if (report.isHealthy) {
            "GitHub API OK (HTTP ${report.httpStatusCode}, ${report.latencyMs}ms, " +
                "sysDns=${report.systemDnsResolved}, doh=${report.dohFallbackResolved}, latest=${report.latestYtDlpVersion ?: "?"})"
        } else {
            "GitHub check failed: ${report.errorSummary ?: report.recommendation}"
        }
        paths.appendLog(level, "NETWORK", logMsg)

        // If we learned the latest yt-dlp version, surface UPDATE_REQUIRED honestly if outdated
        val stored = paths.loadManifest()
        val env = getEnvironmentInfo()
        val updatedPackages = RuntimePackageId.entries.map { id ->
            val prev = stored[id]
            val merged = if (id == RuntimePackageId.YTDLP && !report.latestYtDlpVersion.isNullOrBlank()) {
                prev?.copy(latestKnownVersion = report.latestYtDlpVersion)
                    ?: RuntimePackageRecord(packageId = id, latestKnownVersion = report.latestYtDlpVersion)
            } else {
                prev
            }
            inspectPackageOnDisk(id, merged, env)
        }
        paths.saveManifest(updatedPackages)

        _uiState.update {
            it.copy(
                overallStatus = computeOverallStatus(updatedPackages, false),
                environment = env,
                packages = updatedPackages,
                githubReport = report,
                logs = paths.readRecentLogs(),
                isBusy = false,
                activeOperationLabel = null,
                lastMessage = logMsg
            )
        }
        report
    }

    suspend fun checkBinaryCompatibility(): BinaryCompatibilityReport = withContext(Dispatchers.IO) {
        setBusy(true, "Preparing APK runtime libraries & checking ELF compatibility...")
        val extractResult = bundleExtractor.ensureExtracted(force = false)
        if (extractResult.errorMessage != null) {
            paths.appendLog("ERROR", "COMPAT", extractResult.errorMessage)
        }
        val env = getEnvironmentInfo()
        val entries = mutableListOf<BinaryCompatEntry>()
        var compatibleCount = 0
        var missingCount = 0

        for (pkgId in RuntimePackageId.entries) {
            if (pkgId.componentKind == RuntimeComponentKind.DOWNLOADABLE_PYTHON_PACKAGE) {
                val staged = paths.packageFile(pkgId)
                val pyBundled = paths.bundledLibraryFile(RuntimePackageId.PYTHON)
                val info = if (staged.exists()) RuntimeBinaryValidator.inspectBinary(staged, computeHash = false) else null
                val pyReady = pyBundled.exists() && pyBundled.canExecute()
                val probe = if (info != null && (info.format == BinaryFormat.ZIPAPP || info.format == BinaryFormat.SCRIPT) && pyReady) {
                    processEngine.execute(
                        jobId = "compat_ytdlp",
                        label = "Compat Probe yt-dlp",
                        executablePath = pyBundled.absolutePath,
                        args = RuntimeProcessEngine.buildYtDlpVersionArgs(staged.absolutePath),
                        timeoutMs = 15_000L
                    )
                } else {
                    null
                }
                val verLine = probe?.stdout?.lineSequence()?.firstOrNull()?.trim()?.take(80)
                val isOk = info != null &&
                    (info.format == BinaryFormat.ZIPAPP || info.format == BinaryFormat.SCRIPT) &&
                    pyReady &&
                    (probe?.isSuccess == true) &&
                    !verLine.isNullOrBlank()
                if (isOk) compatibleCount++ else if (!staged.exists()) missingCount++
                entries.add(
                    BinaryCompatEntry(
                        packageId = pkgId,
                        expectedBundledPath = staged.absolutePath,
                        foundPath = staged.takeIf { it.exists() }?.absolutePath,
                        isPresent = staged.exists(),
                        isCompatible = isOk,
                        formatDetail = info?.detail ?: "Not downloaded yet",
                        abiDetail = info?.architecture ?: "noarch (python)",
                        libcDetail = if (pyReady) "Executed via bundled libpython3.so" else "Needs bundled libpython3.so",
                        pageAlignmentDetail = "N/A (Python zipapp)",
                        executablePermissionOk = pyReady && (probe?.isSuccess == true),
                        versionOutput = verLine,
                        issueSummary = when {
                            !staged.exists() -> "Bundled res/raw/ytdlp missing and not downloaded."
                            !pyReady -> "Requires APK-bundled libpython3.so (app/src/main/jniLibs/${env.primaryAbi}/libpython3.so)."
                            probe != null && !probe.isSuccess -> "yt-dlp execution failed (${probe.status.name}): ${probe.errorMessage ?: probe.stderr.take(180)}"
                            isOk && verLine.isNullOrBlank() -> "yt-dlp returned empty version output."
                            else -> null
                        }
                    )
                )
                continue
            }

            val bundled = paths.bundledLibraryFile(pkgId)
            val expectedPath = "app/src/main/jniLibs/${env.primaryAbi}/${pkgId.bundledLibName}"
            if (!bundled.exists()) {
                missingCount++
                entries.add(
                    BinaryCompatEntry(
                        packageId = pkgId,
                        expectedBundledPath = expectedPath,
                        foundPath = null,
                        isPresent = false,
                        isCompatible = false,
                        formatDetail = "Not present in ${env.nativeLibraryDir}",
                        abiDetail = "Expected ${env.primaryAbi}",
                        libcDetail = "Expected Android Bionic (/system/bin/linker64) or static ELF",
                        pageAlignmentDetail = "Expected 16KB aligned PT_LOAD for Android 15+",
                        executablePermissionOk = false,
                        issueSummary = "Missing from APK. Package a real Android ${env.primaryAbi} Bionic PIE executable at $expectedPath."
                    )
                )
                continue
            }

            val info = RuntimeBinaryValidator.inspectBinary(bundled, computeHash = false)
            val abiOk = RuntimeBinaryValidator.isAbiCompatible(info.architecture, env.deviceAbis)
            val bionicOk = info.isAndroidBionicCompatible != false
            val execOk = bundled.canExecute()
            val missingDeps = ensureExecutableDepsReady(bundled)
            val depsOk = missingDeps.isEmpty()
            val probe = if (abiOk && bionicOk && execOk && depsOk) {
                val args = if (pkgId == RuntimePackageId.FFMPEG || pkgId == RuntimePackageId.FFPROBE) listOf("-version") else listOf("--version")
                processEngine.execute(
                    jobId = "compat_${pkgId.id}",
                    label = "Compat Probe ${pkgId.displayName}",
                    executablePath = bundled.absolutePath,
                    args = args,
                    timeoutMs = 10_000L
                )
            } else {
                null
            }
            val verLine = probe?.stdout?.lineSequence()?.firstOrNull()?.trim()?.take(80)
            val compatOk = info.format == BinaryFormat.ELF && abiOk && bionicOk && execOk && depsOk && (probe?.isSuccess == true)
            if (compatOk) compatibleCount++

            val issue = when {
                info.format != BinaryFormat.ELF -> "Invalid format: ${info.detail} (expected ELF executable)."
                !abiOk -> "ABI mismatch: binary is ${info.architecture ?: "unknown"}, device supports ${env.deviceAbis.joinToString()}."
                info.isAndroidBionicCompatible == false -> "Incompatible libc (${info.elfInterpreter}): Linux glibc/musl binaries cannot run on Android."
                !execOk -> "Missing execute permission on ${bundled.absolutePath}. Ensure android:extractNativeLibs=\"true\"."
                !depsOk -> "Unresolved dynamic dependencies: ${missingDeps.joinToString(", ")}."
                probe != null && !probe.isSuccess -> "Execution failed (${probe.status.name}): ${probe.errorMessage ?: "non-zero exit"}."
                else -> null
            }
            val libcSummary = when (info.isAndroidBionicCompatible) {
                true -> {
                    val base = info.elfInterpreter ?: "Static ELF (compatible)"
                    if (info.isSelfContainedSystemOnly == true) "$base • system libs only"
                    else if (depsOk) "$base • all deps resolved"
                    else "$base • missing: ${missingDeps.joinToString(", ")}"
                }
                false -> "INCOMPATIBLE: ${info.elfInterpreter}"
                null -> "Could not determine interpreter"
            }

            entries.add(
                BinaryCompatEntry(
                    packageId = pkgId,
                    expectedBundledPath = expectedPath,
                    foundPath = bundled.absolutePath,
                    isPresent = true,
                    isCompatible = compatOk,
                    formatDetail = info.detail,
                    abiDetail = "${info.architecture ?: "unknown"} (${if (abiOk) "matches" else "mismatch"})",
                    libcDetail = libcSummary,
                    pageAlignmentDetail = when (info.is16KbPageAligned) {
                        true -> "16KB aligned (Android 15 ready)"
                        false -> "4KB aligned (may fail on 16KB page devices)"
                        null -> "Unknown alignment"
                    },
                    executablePermissionOk = execOk,
                    versionOutput = verLine,
                    issueSummary = issue
                )
            )
        }

        val summary = "Compatibility check: $compatibleCount/${entries.size} verified compatible, $missingCount missing from APK." +
            if (!env.extractNativeLibsEnabled) " Warning: extractNativeLibs=false." else ""
        paths.appendLog(if (compatibleCount == entries.size) "INFO" else "WARN", "COMPAT", summary)

        val report = BinaryCompatibilityReport(
            checkedAtMs = System.currentTimeMillis(),
            deviceAbis = env.deviceAbis,
            primaryAbi = env.primaryAbi,
            androidSdkInt = env.androidSdkInt,
            targetSdkInt = env.targetSdkInt,
            extractNativeLibsEnabled = env.extractNativeLibsEnabled,
            nativeLibraryDir = env.nativeLibraryDir,
            isFilesDirExecRestricted = env.isFilesDirExecRestrictedByOs,
            entries = entries,
            summary = summary
        )
        _uiState.update {
            it.copy(
                environment = env,
                compatibilityReport = report,
                logs = paths.readRecentLogs(),
                isBusy = false,
                activeOperationLabel = null,
                lastMessage = summary
            )
        }
        report
    }

    suspend fun verifyAll(): String = withContext(Dispatchers.IO) {
        setBusy(true, "Preparing runtime libraries & verifying components...")
        val extractResult = bundleExtractor.ensureExtracted(force = false)
        if (extractResult.errorMessage != null) {
            paths.appendLog("ERROR", "VERIFY", extractResult.errorMessage)
        }
        val env = getEnvironmentInfo()
        val stored = paths.loadManifest()
        val updatedRecords = mutableListOf<RuntimePackageRecord>()
        var installedCount = 0
        var missingFromApkCount = 0
        var failedCount = 0

        for (pkgId in RuntimePackageId.entries) {
            val verified = verifyPackageInternal(pkgId, stored[pkgId], env)
            updatedRecords.add(verified)
            when (verified.status) {
                RuntimePackageStatus.INSTALLED -> installedCount++
                RuntimePackageStatus.MISSING_FROM_APK -> missingFromApkCount++
                RuntimePackageStatus.VERIFICATION_FAILED -> failedCount++
                else -> Unit
            }
        }

        paths.saveManifest(updatedRecords)
        val now = System.currentTimeMillis()
        val summary = "Verified ${updatedRecords.size}: $installedCount installed, $missingFromApkCount missing from APK, $failedCount failed."
        paths.appendLog(if (failedCount > 0 || missingFromApkCount > 0) "WARN" else "INFO", "VERIFY", summary)
        _uiState.update {
            it.copy(
                overallStatus = computeOverallStatus(updatedRecords, false),
                environment = env,
                storageStats = paths.computeStorageStats(),
                packages = updatedRecords,
                logs = paths.readRecentLogs(),
                isBusy = false,
                activeOperationLabel = null,
                lastMessage = summary,
                lastVerificationMs = now
            )
        }
        summary
    }

    suspend fun verifyPackage(pkgId: RuntimePackageId): RuntimePackageRecord = withContext(Dispatchers.IO) {
        setBusy(true, "Verifying ${pkgId.displayName}...")
        val extractResult = bundleExtractor.ensureExtracted(force = false)
        if (extractResult.errorMessage != null) {
            paths.appendLog("ERROR", "VERIFY", extractResult.errorMessage)
        }
        val env = getEnvironmentInfo()
        val stored = paths.loadManifest()
        val verified = verifyPackageInternal(pkgId, stored[pkgId], env)
        val all = RuntimePackageId.entries.map { id ->
            if (id == pkgId) verified else inspectPackageOnDisk(id, stored[id], env)
        }
        paths.saveManifest(all)
        val msg = "${pkgId.displayName}: ${verified.status.label}" +
            (verified.installedVersion?.let { " ($it)" } ?: "")
        paths.appendLog(
            if (verified.status == RuntimePackageStatus.VERIFICATION_FAILED) "ERROR" else "INFO",
            "VERIFY",
            msg
        )
        _uiState.update {
            it.copy(
                overallStatus = computeOverallStatus(all, false),
                environment = env,
                storageStats = paths.computeStorageStats(),
                packages = all,
                logs = paths.readRecentLogs(),
                isBusy = false,
                activeOperationLabel = null,
                lastMessage = msg,
                lastVerificationMs = System.currentTimeMillis()
            )
        }
        verified
    }

    suspend fun installOrUpdatePackage(
        pkgId: RuntimePackageId,
        forceReinstall: Boolean = false
    ): Result<RuntimePackageRecord> = withContext(Dispatchers.IO) {
        if (pkgId.componentKind == RuntimeComponentKind.DOWNLOADABLE_PYTHON_PACKAGE) {
            return@withContext installOfficialYtDlp(forceReinstall = forceReinstall)
        }
        // Native ELF executables (FFmpeg, FFprobe, Python) MUST be APK-bundled on Android 15+.
        val env = getEnvironmentInfo()
        val bundledFile = paths.bundledLibraryFile(pkgId)
        if (bundledFile.exists()) {
            val rec = verifyPackage(pkgId)
            return@withContext if (rec.status == RuntimePackageStatus.INSTALLED) {
                Result.success(rec)
            } else {
                Result.failure(IllegalStateException(rec.diagnosticMessage ?: "Native verification failed."))
            }
        }

        val reason = buildString {
            append("${pkgId.displayName} is missing from this APK (expected app/src/main/jniLibs/${env.primaryAbi}/${pkgId.bundledLibName}). ")
            append("Android ${env.androidSdkInt} (targetSdk=${env.targetSdkInt}) blocks executing downloaded ELF binaries from writable files/runtime/bin/. ")
            append("An updated APK containing genuine Android Bionic ARM64 executables is required (or use the existing Termux backend).")
        }
        paths.appendLog("WARN", "INSTALL", reason)
        verifyPackage(pkgId)
        _uiState.update { it.copy(lastMessage = reason) }
        Result.failure(UnsupportedOperationException(reason))
    }

    suspend fun installDependencies(): String = withContext(Dispatchers.IO) {
        setBusy(true, "Checking APK-bundled dependencies & yt-dlp package...")
        paths.ensureDirectories()
        val env = getEnvironmentInfo()
        val missingNative = listOf(RuntimePackageId.PYTHON, RuntimePackageId.FFMPEG, RuntimePackageId.FFPROBE)
            .filter { !paths.bundledLibraryFile(it).exists() }

        val ytRes = installOfficialYtDlp(forceReinstall = false)
        val msg = buildString {
            if (ytRes.isSuccess) {
                append("yt-dlp: ${ytRes.getOrNull()?.status?.label} (${ytRes.getOrNull()?.installedVersion}). ")
            } else {
                append("yt-dlp failed: ${ytRes.exceptionOrNull()?.message}. ")
            }
            if (missingNative.isNotEmpty()) {
                append("Missing from APK: ${missingNative.joinToString(", ") { it.displayName }}.")
            } else {
                append("All APK-bundled native binaries present.")
            }
        }
        paths.appendLog(if (missingNative.isEmpty() && ytRes.isSuccess) "INFO" else "WARN", "DEPS", msg)
        refreshStateSync()
        _uiState.update { it.copy(isBusy = false, activeOperationLabel = null, lastMessage = msg) }
        msg
    }

    suspend fun updateAll(): String = withContext(Dispatchers.IO) {
        setBusy(true, "Checking GitHub Releases for yt-dlp updates...")
        val ytRes = installOfficialYtDlp(forceReinstall = false, onlyIfNewer = true)
        val msg = ytRes.fold(
            onSuccess = { rec ->
                "Update check complete. yt-dlp: ${rec.installedVersion ?: "verified"} (${rec.status.label}). " +
                    "Native binaries (FFmpeg/FFprobe/Python) require an updated APK to upgrade."
            },
            onFailure = { err ->
                "Update failed: ${err.message}"
            }
        )
        paths.appendLog(if (ytRes.isSuccess) "INFO" else "ERROR", "UPDATE", msg)
        refreshStateSync()
        _uiState.update { it.copy(isBusy = false, activeOperationLabel = null, lastMessage = msg) }
        msg
    }

    suspend fun uninstallPackage(pkgId: RuntimePackageId): String = withContext(Dispatchers.IO) {
        setBusy(true, "Removing ${pkgId.displayName}...")
        val env = getEnvironmentInfo()
        val bundledFile = paths.bundledLibraryFile(pkgId)
        val msg = if (bundledFile.exists()) {
            "${pkgId.displayName} is APK-bundled (read-only) and cannot be removed at runtime."
        } else {
            val target = paths.packageFile(pkgId)
            val existed = target.exists()
            if (existed) target.delete()
            // Also clean any leftover partial download
            paths.tempDir.listFiles()?.filter { it.name.startsWith("${pkgId.id}-") && it.name.endsWith(".part") }?.forEach { it.delete() }
            val stored = paths.loadManifest().toMutableMap()
            stored.remove(pkgId)
            val updated = RuntimePackageId.entries.map { id ->
                inspectPackageOnDisk(id, stored[id], env)
            }
            paths.saveManifest(updated)
            if (existed) "Removed ${pkgId.displayName} from private runtime storage."
            else "${pkgId.displayName} was not stored in writable storage."
        }
        paths.appendLog("INFO", "UNINSTALL", msg)
        refreshStateSync()
        _uiState.update { it.copy(isBusy = false, activeOperationLabel = null, lastMessage = msg) }
        msg
    }

    suspend fun repairRuntime(): String = withContext(Dispatchers.IO) {
        setBusy(true, "Repairing directories, re-extracting APK runtime archives & verifying...")
        val dirsOk = paths.ensureDirectories()
        val tempCleaned = paths.clearTempFiles()
        val extractResult = bundleExtractor.ensureExtracted(force = true)
        val env = getEnvironmentInfo()
        val stored = paths.loadManifest()
        val repaired = mutableListOf<RuntimePackageRecord>()
        var removedCorrupt = 0

        for (pkgId in RuntimePackageId.entries) {
            val file = paths.packageFile(pkgId)
            if (file.exists()) {
                val expectedSha = stored[pkgId]?.sha256
                val corrupt = (!expectedSha.isNullOrBlank() &&
                    !RuntimeBinaryValidator.verifySha256(file, expectedSha)) || file.length() == 0L
                if (corrupt) {
                    file.delete()
                    removedCorrupt++
                    paths.appendLog("WARN", "REPAIR", "Removed corrupted package file: ${file.name}")
                }
            }
            repaired.add(verifyPackageInternal(pkgId, stored[pkgId], env))
        }
        paths.saveManifest(repaired)
        val msg = "Repair complete (dirs=${if (dirsOk) "OK" else "FAIL"}, tempCleaned=$tempCleaned, corruptRemoved=$removedCorrupt, " +
            "extracted=${extractResult.filesExtracted}, symlinks=${extractResult.symlinksCreated}" +
            (extractResult.errorMessage?.let { ", ERROR=$it" } ?: "") + ")."
        paths.appendLog(if (extractResult.errorMessage != null) "ERROR" else "INFO", "REPAIR", msg)
        _uiState.update {
            it.copy(
                overallStatus = computeOverallStatus(repaired, false),
                environment = env,
                storageStats = paths.computeStorageStats(),
                packages = repaired,
                logs = paths.readRecentLogs(),
                isBusy = false,
                activeOperationLabel = null,
                lastMessage = msg,
                lastVerificationMs = System.currentTimeMillis()
            )
        }
        msg
    }

    suspend fun runVersionProbe(pkgId: RuntimePackageId): ProcessExecutionResult = withContext(Dispatchers.IO) {
        val extractResult = bundleExtractor.ensureExtracted(force = false)
        if (extractResult.errorMessage != null) {
            paths.appendLog("ERROR", "PROBE", extractResult.errorMessage)
        }
        val bundled = paths.bundledLibraryFile(pkgId)
        val staged = paths.packageFile(pkgId)
        val bundledPython = paths.bundledLibraryFile(RuntimePackageId.PYTHON)

        val targetPath = when {
            pkgId == RuntimePackageId.YTDLP && bundledPython.exists() && staged.exists() ->
                bundledPython.absolutePath
            bundled.exists() -> bundled.absolutePath
            else -> return@withContext ProcessExecutionResult(
                jobId = "probe_${pkgId.id}",
                status = ProcessExecutionStatus.FAILED,
                errorMessage = if (pkgId == RuntimePackageId.YTDLP) {
                    "Cannot execute yt-dlp: APK-bundled libpython3.so or yt-dlp zipapp is missing."
                } else {
                    "${pkgId.displayName} is missing from APK nativeLibraryDir."
                }
            )
        }
        val missingDeps = ensureExecutableDepsReady(File(targetPath))
        if (missingDeps.isNotEmpty()) {
            val depErr = "Missing dynamic dependencies for ${pkgId.displayName}: ${missingDeps.joinToString(", ")}."
            paths.appendLog("ERROR", "PROBE", depErr)
            _uiState.update { it.copy(logs = paths.readRecentLogs(), lastMessage = depErr) }
            return@withContext ProcessExecutionResult(
                jobId = "probe_${pkgId.id}",
                status = ProcessExecutionStatus.FAILED,
                errorMessage = depErr
            )
        }
        val args = when {
            pkgId == RuntimePackageId.YTDLP -> RuntimeProcessEngine.buildYtDlpVersionArgs(staged.absolutePath)
            pkgId == RuntimePackageId.FFMPEG || pkgId == RuntimePackageId.FFPROBE -> listOf("-version")
            else -> listOf("--version")
        }
        val result = processEngine.execute(
            jobId = "probe_${pkgId.id}",
            label = "Probe ${pkgId.displayName}",
            executablePath = targetPath,
            args = args,
            timeoutMs = 15_000L
        )
        var capSummary = ""
        if (result.isSuccess && pkgId == RuntimePackageId.FFMPEG) {
            val caps = runFfmpegCapabilityChecks(targetPath)
            capSummary = if (caps.ok) {
                " [encoders=${caps.encodersCount}, decoders=${caps.decodersCount}, formats=${caps.formatsCount}]"
            } else {
                " [capability check warning: ${caps.error}]"
            }
        }
        _uiState.update {
            it.copy(
                logs = paths.readRecentLogs(),
                lastMessage = if (result.isSuccess) {
                    "${pkgId.displayName}: ${result.stdout.lineSequence().firstOrNull().orEmpty()}$capSummary"
                } else {
                    "${pkgId.displayName} probe (${result.status.name}): ${result.errorMessage ?: "failed"}"
                }
            )
        }
        result
    }

    fun cancelActiveDownload() {
        activeHttpCall?.cancel()
        activeHttpCall = null
        processEngine.cancelAll()
        paths.appendLog("WARN", "CANCEL", "Active runtime operation cancelled by user")
    }

    fun resolveExecutable(pkgId: RuntimePackageId): File? {
        val bundled = paths.bundledLibraryFile(pkgId)
        return bundled.takeIf { it.exists() && it.canExecute() }
    }

    private suspend fun installOfficialYtDlp(
        forceReinstall: Boolean,
        onlyIfNewer: Boolean = false
    ): Result<RuntimePackageRecord> = withContext(Dispatchers.IO) {
        paths.ensureDirectories()
        val env = getEnvironmentInfo()
        val stored = paths.loadManifest()
        val existingRecord = stored[RuntimePackageId.YTDLP]
        val destFile = paths.packageFile(RuntimePackageId.YTDLP)

        if (!RuntimeNetworkDiagnostics.hasInternetPermission(context)) {
            val err = "android.permission.INTERNET is not granted."
            recordPackageError(RuntimePackageId.YTDLP, RuntimePackageStatus.NETWORK_ERROR, err, stored, env)
            return@withContext Result.failure(SecurityException(err))
        }

        val net = RuntimeNetworkDiagnostics.snapshotNetwork(context)
        if (!net.connected) {
            val err = "No active network connection (${net.transport}). Connect to internet and retry."
            recordPackageError(RuntimePackageId.YTDLP, RuntimePackageStatus.NETWORK_ERROR, err, stored, env)
            return@withContext Result.failure(java.io.IOException(err))
        }

        setBusy(true, "Checking official yt-dlp release (with DNS fallback & retry)...")
        updatePackageProgress(RuntimePackageId.YTDLP, RuntimePackageStatus.DOWNLOADING, 0.05f, "Resolving api.github.com...")

        val release = try {
            RuntimeNetworkDiagnostics.retryWithBackoff(
                maxAttempts = 3,
                initialDelayMs = 800L,
                onRetry = { attempt, delayMs, e ->
                    val retryMsg = "Attempt $attempt failed (${RuntimeNetworkDiagnostics.formatNetworkError(e)}); retrying in ${delayMs}ms..."
                    paths.appendLog("WARN", "YTDLP", retryMsg)
                    updatePackageProgress(RuntimePackageId.YTDLP, RuntimePackageStatus.DOWNLOADING, 0.06f, retryMsg)
                }
            ) {
                fetchLatestYtDlpRelease()
            }
        } catch (e: Exception) {
            val err = "GitHub release check failed: ${RuntimeNetworkDiagnostics.formatNetworkError(e)}"
            paths.appendLog("ERROR", "YTDLP", err)
            recordPackageError(RuntimePackageId.YTDLP, RuntimePackageStatus.NETWORK_ERROR, err, stored, env)
            return@withContext Result.failure(e)
        }

        if (!forceReinstall && onlyIfNewer && destFile.exists() &&
            existingRecord?.installedVersion == release.tagVersion &&
            existingRecord.sha256Verified
        ) {
            val verified = verifyPackageInternal(RuntimePackageId.YTDLP, existingRecord, env)
            val msg = "yt-dlp is already up to date (${release.tagVersion})."
            paths.appendLog("INFO", "YTDLP", msg)
            _uiState.update { it.copy(isBusy = false, activeOperationLabel = null, lastMessage = msg) }
            return@withContext Result.success(verified)
        }

        // 1. Download official SHA2-256SUMS with retry first.
        val expectedSha = try {
            updatePackageProgress(RuntimePackageId.YTDLP, RuntimePackageStatus.DOWNLOADING, 0.14f, "Downloading SHA2-256SUMS...")
            val sumsText = RuntimeNetworkDiagnostics.retryWithBackoff(maxAttempts = 3) {
                downloadText(release.checksumsUrl)
            }
            RuntimeBinaryValidator.parseOfficialSha256Sums(sumsText, "yt-dlp")
                ?: throw IllegalStateException("Official SHA2-256SUMS did not contain an entry for 'yt-dlp'.")
        } catch (e: Exception) {
            val err = "Checksum download failed: ${RuntimeNetworkDiagnostics.formatNetworkError(e)}"
            paths.appendLog("ERROR", "YTDLP", err)
            recordPackageError(RuntimePackageId.YTDLP, RuntimePackageStatus.NETWORK_ERROR, err, stored, env)
            return@withContext Result.failure(e)
        }

        // 2. Download official yt-dlp zipapp with HTTP Range resume support + retry.
        val partFile = File(paths.tempDir, "yt-dlp-${release.tagVersion}.part")
        try {
            RuntimeNetworkDiagnostics.retryWithBackoff(
                maxAttempts = 3,
                initialDelayMs = 1_000L,
                onRetry = { attempt, delayMs, e ->
                    val retryMsg = "Download attempt $attempt interrupted (${RuntimeNetworkDiagnostics.formatNetworkError(e)}); resuming in ${delayMs}ms..."
                    paths.appendLog("WARN", "YTDLP", retryMsg)
                    updatePackageProgress(RuntimePackageId.YTDLP, RuntimePackageStatus.DOWNLOADING, null, retryMsg)
                }
            ) {
                downloadFileWithResume(release.assetUrl, partFile, release.assetSizeBytes) { progress ->
                    val pct = 0.18f + (progress * 0.68f)
                    updatePackageProgress(
                        RuntimePackageId.YTDLP,
                        RuntimePackageStatus.DOWNLOADING,
                        pct.coerceIn(0.18f, 0.86f),
                        "Downloading yt-dlp ${release.tagVersion}... ${(progress * 100).toInt()}%"
                    )
                }
            }

            // 3. Strict SHA-256 verification & format inspection BEFORE atomic commit.
            updatePackageProgress(RuntimePackageId.YTDLP, RuntimePackageStatus.VERIFYING, 0.92f, "Verifying SHA-256 checksum...")
            val actualSha = RuntimeBinaryValidator.computeSha256(partFile)
            if (!RuntimeBinaryValidator.verifySha256(partFile, expectedSha)) {
                partFile.delete()
                throw SecurityException("SHA-256 mismatch! Expected $expectedSha, got $actualSha")
            }

            val inspection = RuntimeBinaryValidator.inspectBinary(partFile, computeHash = false)
            if (inspection.format != BinaryFormat.ZIPAPP && inspection.format != BinaryFormat.SCRIPT) {
                partFile.delete()
                throw IllegalStateException("Unexpected yt-dlp format: ${inspection.detail}")
            }

            // 4. Commit atomically to files/runtime/packages/yt-dlp.
            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }
            runCatching { destFile.setReadable(true, true) }

            val pythonFile = paths.bundledLibraryFile(RuntimePackageId.PYTHON)
            val pythonExecReady = pythonFile.exists() && pythonFile.canExecute()
            val probeResult = if (pythonExecReady) {
                processEngine.execute(
                    jobId = "verify_ytdlp_post_install",
                    label = "Verify yt-dlp",
                    executablePath = pythonFile.absolutePath,
                    args = RuntimeProcessEngine.buildYtDlpVersionArgs(destFile.absolutePath),
                    timeoutMs = 10_000L
                )
            } else {
                null
            }

            val status = when {
                !pythonExecReady -> RuntimePackageStatus.STAGED_NEEDS_PYTHON
                probeResult?.isSuccess == true -> RuntimePackageStatus.INSTALLED
                else -> RuntimePackageStatus.VERIFICATION_FAILED
            }
            val verifiedVersion = probeResult?.takeIf { it.isSuccess }?.stdout?.lineSequence()?.firstOrNull()?.trim()
                ?: release.tagVersion
            val diag = when (status) {
                RuntimePackageStatus.INSTALLED -> "Verified official yt-dlp $verifiedVersion via bundled Python interpreter."
                RuntimePackageStatus.STAGED_NEEDS_PYTHON ->
                    "Official yt-dlp ${release.tagVersion} downloaded & SHA-256 verified as a Python zipapp. Requires APK-bundled libpython3.so to execute."
                else -> "yt-dlp downloaded, but Python execution failed: ${probeResult?.errorMessage ?: "unknown error"}"
            }

            val newRecord = RuntimePackageRecord(
                packageId = RuntimePackageId.YTDLP,
                status = status,
                installedVersion = verifiedVersion,
                latestKnownVersion = release.tagVersion,
                sha256 = actualSha,
                sha256Verified = true,
                architecture = inspection.architecture ?: "noarch (python)",
                sizeBytes = destFile.length(),
                resolvedPath = destFile.absolutePath,
                sourceUrl = release.assetUrl,
                isBundledInApk = false,
                isExecutable = status == RuntimePackageStatus.INSTALLED,
                lastUpdatedMs = System.currentTimeMillis(),
                downloadProgress = null,
                diagnosticMessage = diag
            )
            val all = RuntimePackageId.entries.map { id ->
                if (id == RuntimePackageId.YTDLP) newRecord else inspectPackageOnDisk(id, stored[id], env)
            }
            paths.saveManifest(all)
            paths.appendLog(
                if (status == RuntimePackageStatus.VERIFICATION_FAILED) "ERROR" else "INFO",
                "YTDLP",
                "${status.label}: yt-dlp ${release.tagVersion} (sha256=${actualSha.take(12)}..., ${destFile.length()} bytes)"
            )
            _uiState.update {
                it.copy(
                    overallStatus = computeOverallStatus(all, false),
                    environment = env,
                    storageStats = paths.computeStorageStats(),
                    packages = all,
                    logs = paths.readRecentLogs(),
                    isBusy = false,
                    activeOperationLabel = null,
                    lastMessage = diag,
                    lastVerificationMs = System.currentTimeMillis()
                )
            }
            Result.success(newRecord)
        } catch (e: Exception) {
            val isNetwork = e is java.io.IOException
            // Preserve .part file on transient network errors so retry can resume; delete on checksum/format failure.
            if (!isNetwork) partFile.delete()
            val err = "yt-dlp download/verification failed: ${RuntimeNetworkDiagnostics.formatNetworkError(e)}"
            paths.appendLog("ERROR", "YTDLP", err)
            recordPackageError(
                RuntimePackageId.YTDLP,
                if (isNetwork) RuntimePackageStatus.NETWORK_ERROR else RuntimePackageStatus.VERIFICATION_FAILED,
                err,
                stored,
                env
            )
            Result.failure(e)
        } finally {
            activeHttpCall = null
        }
    }

    private fun recordPackageError(
        pkgId: RuntimePackageId,
        errorStatus: RuntimePackageStatus,
        message: String,
        stored: Map<RuntimePackageId, RuntimePackageRecord>,
        env: RuntimeEnvironmentInfo
    ) {
        val all = RuntimePackageId.entries.map { id ->
            if (id == pkgId) {
                val base = inspectPackageOnDisk(id, stored[id], env)
                base.copy(status = errorStatus, downloadProgress = null, diagnosticMessage = message)
            } else {
                inspectPackageOnDisk(id, stored[id], env)
            }
        }
        paths.saveManifest(all)
        _uiState.update {
            it.copy(
                overallStatus = computeOverallStatus(all, false),
                environment = env,
                storageStats = paths.computeStorageStats(),
                packages = all,
                logs = paths.readRecentLogs(),
                isBusy = false,
                activeOperationLabel = null,
                lastMessage = message
            )
        }
    }

    private fun inspectPackageOnDisk(
        pkgId: RuntimePackageId,
        previous: RuntimePackageRecord?,
        env: RuntimeEnvironmentInfo
    ): RuntimePackageRecord {
        val bundled = paths.bundledLibraryFile(pkgId)
        if (bundled.exists() && bundled.isFile) {
            val info = RuntimeBinaryValidator.inspectBinary(bundled, computeHash = false)
            val abiOk = RuntimeBinaryValidator.isAbiCompatible(info.architecture, env.deviceAbis)
            val bionicOk = info.isAndroidBionicCompatible != false
            val compatStatus = when {
                info.format != BinaryFormat.ELF || !abiOk || !bionicOk || !bundled.canExecute() ->
                    RuntimePackageStatus.VERIFICATION_FAILED
                previous?.status == RuntimePackageStatus.INSTALLED && previous.isExecutable ->
                    RuntimePackageStatus.INSTALLED
                else -> RuntimePackageStatus.APK_BUNDLE_AVAILABLE
            }
            val diag = when {
                !abiOk -> "ABI mismatch: ${info.architecture ?: "unknown"} vs device ${env.deviceAbis.joinToString()}."
                info.isAndroidBionicCompatible == false -> "Incompatible non-Bionic ELF (${info.elfInterpreter}). Bundle an Android Bionic binary."
                !bundled.canExecute() -> "Bundled in APK but not executable. Ensure android:extractNativeLibs=\"true\"."
                compatStatus == RuntimePackageStatus.INSTALLED -> "Verified APK-bundled executable (${info.detail})."
                else -> "Found in APK nativeLibraryDir (${info.detail}). Tap Verify Runtime to execute version probe."
            }
            return RuntimePackageRecord(
                packageId = pkgId,
                status = compatStatus,
                installedVersion = previous?.installedVersion,
                latestKnownVersion = previous?.latestKnownVersion,
                sha256 = previous?.sha256,
                sha256Verified = previous?.sha256Verified ?: false,
                architecture = info.architecture ?: env.primaryAbi,
                elfInterpreter = info.elfInterpreter,
                isAndroidBionicCompatible = info.isAndroidBionicCompatible,
                is16KbPageAligned = info.is16KbPageAligned,
                sizeBytes = bundled.length(),
                resolvedPath = bundled.absolutePath,
                isBundledInApk = true,
                isExecutable = compatStatus == RuntimePackageStatus.INSTALLED && bundled.canExecute(),
                lastUpdatedMs = previous?.lastUpdatedMs ?: bundled.lastModified(),
                diagnosticMessage = diag
            )
        }

        val local = paths.packageFile(pkgId)
        if (pkgId == RuntimePackageId.YTDLP && local.exists() && local.isFile && local.length() > 0L) {
            val info = RuntimeBinaryValidator.inspectBinary(local, computeHash = false)
            val pythonBundled = paths.bundledLibraryFile(RuntimePackageId.PYTHON).let { it.exists() && it.canExecute() }
            val installedVer = previous?.installedVersion
            val latestVer = previous?.latestKnownVersion
            val hasUpdate = !installedVer.isNullOrBlank() &&
                !latestVer.isNullOrBlank() &&
                installedVer.trim().removePrefix("v") != latestVer.trim().removePrefix("v")

            val status = when {
                previous?.status == RuntimePackageStatus.VERIFICATION_FAILED -> RuntimePackageStatus.VERIFICATION_FAILED
                !pythonBundled -> RuntimePackageStatus.STAGED_NEEDS_PYTHON
                hasUpdate -> RuntimePackageStatus.UPDATE_REQUIRED
                previous?.sha256Verified == true -> RuntimePackageStatus.INSTALLED
                else -> RuntimePackageStatus.VERIFICATION_FAILED
            }
            val diag = when (status) {
                RuntimePackageStatus.UPDATE_REQUIRED ->
                    "Update available: ${previous?.installedVersion} -> ${previous?.latestKnownVersion}. Tap Update yt-dlp."
                RuntimePackageStatus.STAGED_NEEDS_PYTHON ->
                    "Pure-Python zipapp SHA-256 verified (${info.detail}). Needs APK-bundled libpython3.so to execute."
                RuntimePackageStatus.INSTALLED ->
                    "SHA-256 verified yt-dlp zipapp ready via bundled Python interpreter."
                else -> previous?.diagnosticMessage ?: info.detail
            }
            return RuntimePackageRecord(
                packageId = pkgId,
                status = status,
                installedVersion = previous?.installedVersion,
                latestKnownVersion = previous?.latestKnownVersion,
                sha256 = previous?.sha256,
                sha256Verified = previous?.sha256Verified ?: false,
                architecture = info.architecture ?: previous?.architecture,
                sizeBytes = local.length(),
                resolvedPath = local.absolutePath,
                sourceUrl = previous?.sourceUrl,
                isBundledInApk = false,
                isExecutable = pythonBundled && previous?.sha256Verified == true,
                lastUpdatedMs = previous?.lastUpdatedMs ?: local.lastModified(),
                diagnosticMessage = diag
            )
        }

        // Preserve honest error state for yt-dlp if last network attempt failed
        if (pkgId == RuntimePackageId.YTDLP) {
            val status = if (previous?.status == RuntimePackageStatus.NETWORK_ERROR) {
                RuntimePackageStatus.NETWORK_ERROR
            } else {
                RuntimePackageStatus.MISSING
            }
            return RuntimePackageRecord(
                packageId = pkgId,
                status = status,
                latestKnownVersion = previous?.latestKnownVersion,
                architecture = "noarch (python)",
                isBundledInApk = false,
                isExecutable = false,
                diagnosticMessage = previous?.diagnosticMessage?.takeIf { status == RuntimePackageStatus.NETWORK_ERROR }
                    ?: "Not downloaded yet. Pure-Python zipapp verified via SHA-256 (requires bundled libpython3.so to run)."
            )
        }

        // Native executable missing from APK
        return RuntimePackageRecord(
            packageId = pkgId,
            status = RuntimePackageStatus.MISSING_FROM_APK,
            latestKnownVersion = previous?.latestKnownVersion,
            architecture = env.primaryAbi,
            isBundledInApk = false,
            isExecutable = false,
            diagnosticMessage = "Missing from APK. Package an Android ${env.primaryAbi} Bionic PIE binary at app/src/main/jniLibs/${env.primaryAbi}/${pkgId.bundledLibName} (Android ${env.androidSdkInt} blocks running downloaded ELFs from files/bin/)."
        )
    }

    private suspend fun verifyPackageInternal(
        pkgId: RuntimePackageId,
        previous: RuntimePackageRecord?,
        env: RuntimeEnvironmentInfo
    ): RuntimePackageRecord {
        val bundled = paths.bundledLibraryFile(pkgId)
        if (bundled.exists() && bundled.isFile) {
            val info = RuntimeBinaryValidator.inspectBinary(bundled, computeHash = true)
            val abiOk = RuntimeBinaryValidator.isAbiCompatible(info.architecture, env.deviceAbis)
            val bionicOk = info.isAndroidBionicCompatible != false
            val missingDeps = ensureExecutableDepsReady(bundled)
            val depsOk = missingDeps.isEmpty()
            val args = if (pkgId == RuntimePackageId.FFMPEG || pkgId == RuntimePackageId.FFPROBE) listOf("-version") else listOf("--version")
            val probe = if (abiOk && bionicOk && bundled.canExecute() && depsOk) {
                processEngine.execute(
                    jobId = "verify_${pkgId.id}",
                    label = "Verify ${pkgId.displayName}",
                    executablePath = bundled.absolutePath,
                    args = args,
                    timeoutMs = 10_000L
                )
            } else {
                null
            }
            val caps = if (pkgId == RuntimePackageId.FFMPEG && probe?.isSuccess == true) {
                runFfmpegCapabilityChecks(bundled.absolutePath)
            } else null
            val versionLine = probe?.stdout?.lineSequence()?.firstOrNull()?.trim()?.take(80)
            val status = when {
                info.format != BinaryFormat.ELF || !abiOk || !bionicOk || !bundled.canExecute() || !depsOk ->
                    RuntimePackageStatus.VERIFICATION_FAILED
                probe?.isSuccess == true && (caps == null || caps.ok) -> RuntimePackageStatus.INSTALLED
                else -> RuntimePackageStatus.VERIFICATION_FAILED
            }
            val diag = when {
                !abiOk -> "ABI mismatch (${info.architecture} vs ${env.deviceAbis.joinToString()})."
                info.isAndroidBionicCompatible == false -> "Incompatible non-Bionic libc (${info.elfInterpreter})."
                !bundled.canExecute() -> "Not executable. Enable android:extractNativeLibs=\"true\"."
                !depsOk -> "Unresolved dynamic dependencies: ${missingDeps.joinToString(", ")}."
                caps != null && !caps.ok -> "FFmpeg capability check failed: ${caps.error}"
                probe?.isSuccess == true -> {
                    val capNote = caps?.let { " | encoders=${it.encodersCount}, decoders=${it.decodersCount}, formats=${it.formatsCount}" }.orEmpty()
                    "Verified executable via ProcessBuilder (${info.detail})$capNote."
                }
                else -> "Version probe failed: ${probe?.errorMessage ?: "non-zero exit"}"
            }
            return RuntimePackageRecord(
                packageId = pkgId,
                status = status,
                installedVersion = versionLine ?: previous?.installedVersion,
                sha256 = info.sha256,
                sha256Verified = !info.sha256.isNullOrBlank(),
                architecture = info.architecture,
                elfInterpreter = info.elfInterpreter,
                isAndroidBionicCompatible = info.isAndroidBionicCompatible,
                is16KbPageAligned = info.is16KbPageAligned,
                sizeBytes = bundled.length(),
                resolvedPath = bundled.absolutePath,
                isBundledInApk = true,
                isExecutable = status == RuntimePackageStatus.INSTALLED,
                lastUpdatedMs = System.currentTimeMillis(),
                diagnosticMessage = diag
            )
        }

        val local = paths.packageFile(pkgId)
        if (pkgId == RuntimePackageId.YTDLP && local.exists() && local.isFile && local.length() > 0L) {
            val info = RuntimeBinaryValidator.inspectBinary(local, computeHash = true)
            val hashMatches = previous?.sha256.isNullOrBlank() ||
                (info.sha256 != null && info.sha256.equals(previous.sha256, ignoreCase = true))
            val pythonFile = paths.bundledLibraryFile(RuntimePackageId.PYTHON)
            val pythonReady = pythonFile.exists() && pythonFile.canExecute()
            val probe = if (hashMatches && pythonReady) {
                processEngine.execute(
                    jobId = "verify_ytdlp",
                    label = "Verify yt-dlp",
                    executablePath = pythonFile.absolutePath,
                    args = RuntimeProcessEngine.buildYtDlpVersionArgs(local.absolutePath),
                    timeoutMs = 10_000L
                )
            } else {
                null
            }
            val status = when {
                !hashMatches -> RuntimePackageStatus.VERIFICATION_FAILED
                !pythonReady -> RuntimePackageStatus.STAGED_NEEDS_PYTHON
                probe?.isSuccess == true -> RuntimePackageStatus.INSTALLED
                else -> RuntimePackageStatus.VERIFICATION_FAILED
            }
            return RuntimePackageRecord(
                packageId = pkgId,
                status = status,
                installedVersion = probe?.takeIf { it.isSuccess }?.stdout?.lineSequence()?.firstOrNull()?.trim()
                    ?: previous?.installedVersion,
                latestKnownVersion = previous?.latestKnownVersion,
                sha256 = info.sha256,
                sha256Verified = hashMatches && !info.sha256.isNullOrBlank(),
                architecture = info.architecture,
                sizeBytes = local.length(),
                resolvedPath = local.absolutePath,
                sourceUrl = previous?.sourceUrl,
                isBundledInApk = false,
                isExecutable = status == RuntimePackageStatus.INSTALLED,
                lastUpdatedMs = System.currentTimeMillis(),
                diagnosticMessage = when (status) {
                    RuntimePackageStatus.VERIFICATION_FAILED ->
                        if (!hashMatches) "SHA-256 mismatch detected. Run Repair Runtime."
                        else "yt-dlp probe failed: ${probe?.errorMessage ?: "non-zero exit"}"
                    RuntimePackageStatus.STAGED_NEEDS_PYTHON ->
                        "SHA-256 verified (${info.detail}). Waiting for APK-bundled libpython3.so."
                    else -> "Verified executable via bundled Python interpreter."
                }
            )
        }

        return inspectPackageOnDisk(pkgId, previous, env)
    }

    private data class FfmpegCapabilityResult(
        val ok: Boolean,
        val encodersCount: Int = 0,
        val decodersCount: Int = 0,
        val formatsCount: Int = 0,
        val error: String? = null
    )

    private fun ensureExecutableDepsReady(executableFile: File): List<String> {
        var missing = processEngine.findMissingDependenciesFor(executableFile)
        if (missing.isNotEmpty()) {
            paths.appendLog(
                "WARN",
                "LINKER",
                "Missing dependencies for ${executableFile.name}: ${missing.joinToString(", ")}. Attempting bundle repair..."
            )
            bundleExtractor.ensureExtracted(force = true)
            missing = processEngine.findMissingDependenciesFor(executableFile)
        }
        return missing
    }

    private suspend fun runFfmpegCapabilityChecks(ffmpegPath: String): FfmpegCapabilityResult {
        val enc = processEngine.execute("cap_enc", "FFmpeg encoders", ffmpegPath, RuntimeProcessEngine.buildEncodersArgs(), timeoutMs = 10_000L)
        if (!enc.isSuccess) return FfmpegCapabilityResult(false, error = "encoders: ${enc.errorMessage ?: "exit ${enc.exitCode}"}")
        val dec = processEngine.execute("cap_dec", "FFmpeg decoders", ffmpegPath, RuntimeProcessEngine.buildDecodersArgs(), timeoutMs = 10_000L)
        if (!dec.isSuccess) return FfmpegCapabilityResult(false, error = "decoders: ${dec.errorMessage ?: "exit ${dec.exitCode}"}")
        val fmt = processEngine.execute("cap_fmt", "FFmpeg formats", ffmpegPath, RuntimeProcessEngine.buildFormatsArgs(), timeoutMs = 10_000L)
        if (!fmt.isSuccess) return FfmpegCapabilityResult(false, error = "formats: ${fmt.errorMessage ?: "exit ${fmt.exitCode}"}")
        val encCount = enc.stdout.lineSequence().count { it.length > 8 && it.startsWith(" ") && it[1] in "VAS" }
        val decCount = dec.stdout.lineSequence().count { it.length > 8 && it.startsWith(" ") && it[1] in "VAS" }
        val fmtCount = fmt.stdout.lineSequence().count { it.length > 4 && it.startsWith(" ") && (it[1] == 'D' || it[2] == 'E') }
        return FfmpegCapabilityResult(ok = true, encodersCount = encCount, decodersCount = decCount, formatsCount = fmtCount)
    }

    private fun fetchLatestYtDlpRelease(): OfficialYtDlpRelease {
        val req = Request.Builder()
            .url(YTDLP_LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "MediaX-Android-Runtime")
            .build()
        val call = httpClient.newCall(req)
        activeHttpCall = call
        call.execute().use { resp ->
            if (!resp.isSuccessful) {
                throw HttpStatusException(resp.code, "GitHub Releases API returned HTTP ${resp.code}")
            }
            val body = resp.body?.string().orEmpty()
            val json = JSONObject(body)
            val tag = json.optString("tag_name").takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Release tag_name missing")
            val assets = json.optJSONArray("assets")
                ?: throw IllegalStateException("Release assets list missing")

            var ytUrl: String? = null
            var ytSize = 0L
            var sumsUrl: String? = null
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                when (asset.optString("name")) {
                    "yt-dlp" -> {
                        ytUrl = asset.optString("browser_download_url")
                        ytSize = asset.optLong("size", 0L)
                    }
                    "SHA2-256SUMS" -> {
                        sumsUrl = asset.optString("browser_download_url")
                    }
                }
            }
            if (ytUrl.isNullOrBlank() || sumsUrl.isNullOrBlank()) {
                throw IllegalStateException("Official yt-dlp or SHA2-256SUMS asset missing from release $tag")
            }
            return OfficialYtDlpRelease(
                tagVersion = tag,
                assetUrl = ytUrl,
                checksumsUrl = sumsUrl,
                assetSizeBytes = ytSize
            )
        }
    }

    private fun downloadText(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "MediaX-Android-Runtime")
            .build()
        val call = httpClient.newCall(req)
        activeHttpCall = call
        call.execute().use { resp ->
            if (!resp.isSuccessful) {
                throw HttpStatusException(resp.code, "Failed downloading checksums (HTTP ${resp.code})")
            }
            return resp.body?.string() ?: throw IllegalStateException("Empty checksum response")
        }
    }

    private fun downloadFileWithResume(
        url: String,
        target: File,
        expectedBytes: Long,
        onProgress: (Float) -> Unit
    ) {
        val existingBytes = if (target.exists() && target.length() > 0L) target.length() else 0L
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "MediaX-Android-Runtime")
        if (existingBytes > 0L && (expectedBytes <= 0L || existingBytes < expectedBytes)) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        val call = httpClient.newCall(reqBuilder.build())
        activeHttpCall = call
        call.execute().use { resp ->
            if (resp.code == 416) {
                // Local partial file doesn't match server size; reset and fail so retry starts clean.
                target.delete()
                throw HttpStatusException(416, "Range not satisfiable; resetting partial download")
            }
            if (resp.code != 200 && resp.code != 206) {
                throw HttpStatusException(resp.code, "Failed downloading asset (HTTP ${resp.code})")
            }
            val body = resp.body ?: throw IllegalStateException("Empty download body")
            val isResume = resp.code == 206 && existingBytes > 0L
            val total = if (isResume) {
                RuntimeNetworkDiagnostics.parseContentRangeTotal(resp.header("Content-Range"))
                    ?: expectedBytes.takeIf { it > 0L }
                    ?: (existingBytes + body.contentLength().coerceAtLeast(0L))
            } else {
                body.contentLength().takeIf { it > 0L } ?: expectedBytes
            }

            var downloaded = if (isResume) existingBytes else 0L
            var lastReportMs = 0L
            body.byteStream().use { input ->
                FileOutputStream(target, isResume).use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (total > 0L && now - lastReportMs >= 100L) {
                            lastReportMs = now
                            onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                    output.flush()
                }
            }
            onProgress(1f)
        }
    }

    private fun setBusy(busy: Boolean, label: String?) {
        _uiState.update {
            it.copy(
                isBusy = busy,
                activeOperationLabel = label,
                overallStatus = computeOverallStatus(it.packages, busy)
            )
        }
    }

    private fun updatePackageProgress(
        pkgId: RuntimePackageId,
        status: RuntimePackageStatus,
        progress: Float?,
        message: String?
    ) {
        _uiState.update { state ->
            val next = state.packages.map { rec ->
                if (rec.packageId == pkgId) {
                    rec.copy(status = status, downloadProgress = progress, diagnosticMessage = message)
                } else {
                    rec
                }
            }
            state.copy(packages = next, activeOperationLabel = message)
        }
    }

    private fun computeOverallStatus(records: List<RuntimePackageRecord>, isBusy: Boolean): RuntimeOverallStatus {
        if (isBusy) return RuntimeOverallStatus.WORKING
        val installedCount = records.count { it.status == RuntimePackageStatus.INSTALLED }
        val bundleAvailableCount = records.count { it.status == RuntimePackageStatus.APK_BUNDLE_AVAILABLE }
        val stagedCount = records.count { it.status == RuntimePackageStatus.STAGED_NEEDS_PYTHON }
        val verifyFailed = records.any { it.status == RuntimePackageStatus.VERIFICATION_FAILED }
        val networkErr = records.any { it.status == RuntimePackageStatus.NETWORK_ERROR }
        return when {
            installedCount >= RuntimePackageId.entries.size -> RuntimeOverallStatus.READY
            verifyFailed -> RuntimeOverallStatus.VERIFICATION_FAILED
            networkErr && installedCount == 0 && bundleAvailableCount == 0 -> RuntimeOverallStatus.NETWORK_ERROR
            installedCount > 0 || bundleAvailableCount > 0 || stagedCount > 0 -> RuntimeOverallStatus.PARTIAL
            else -> RuntimeOverallStatus.MISSING_BUNDLE
        }
    }

    companion object {
        const val GITHUB_API_HOST = "api.github.com"
        const val YTDLP_LATEST_RELEASE_API = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"
    }
}
