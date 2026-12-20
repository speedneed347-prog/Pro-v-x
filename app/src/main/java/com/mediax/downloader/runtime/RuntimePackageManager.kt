package com.mediax.downloader.runtime

import android.content.Context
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
import java.util.concurrent.TimeUnit

data class OfficialYtDlpRelease(
    val tagVersion: String,
    val assetUrl: String,
    val checksumsUrl: String,
    val assetSizeBytes: Long
)

class RuntimePackageManager(
    private val context: Context,
    private val paths: RuntimePaths = RuntimePaths(context),
    val processEngine: RuntimeProcessEngine = RuntimeProcessEngine(paths),
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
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
            ?.filter { it.isFile && (it.name.contains("ffmpeg") || it.name.contains("ffprobe") || it.name.contains("python") || it.name.contains("ytdlp")) }
            ?.map { it.name }
            ?.sorted()
            .orEmpty()
        return RuntimeEnvironmentInfo(
            deviceAbis = abis,
            primaryAbi = abis.firstOrNull() ?: "unknown",
            isArm64Device = abis.any { it.equals("arm64-v8a", ignoreCase = true) },
            androidSdkInt = Build.VERSION.SDK_INT,
            targetSdkInt = context.applicationInfo.targetSdkVersion,
            nativeLibraryDir = paths.nativeLibraryDirPath.ifBlank { "(unavailable)" },
            runtimeRootPath = paths.rootDir.absolutePath,
            // Android 10+ (API 29+) enforces SELinux W^X on apps with targetSdk >= 29.
            isFilesDirExecRestrictedByOs = context.applicationInfo.targetSdkVersion >= Build.VERSION_CODES.Q,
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
        refreshStateSync()
    }

    suspend fun verifyAll(): String = withContext(Dispatchers.IO) {
        setBusy(true, "Verifying runtime packages...")
        val env = getEnvironmentInfo()
        val stored = paths.loadManifest()
        val updatedRecords = mutableListOf<RuntimePackageRecord>()
        var readyCount = 0
        var stagedCount = 0

        for (pkgId in RuntimePackageId.entries) {
            val verified = verifyPackageInternal(pkgId, stored[pkgId], env)
            updatedRecords.add(verified)
            if (verified.status == RuntimePackageStatus.BUNDLED_EXEC_READY) readyCount++
            if (verified.status == RuntimePackageStatus.STAGED_NEEDS_PYTHON) stagedCount++
        }

        paths.saveManifest(updatedRecords)
        val now = System.currentTimeMillis()
        val summary = "Verified ${updatedRecords.size} packages: $readyCount executable, $stagedCount staged."
        paths.appendLog("INFO", "VERIFY", summary)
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
        val env = getEnvironmentInfo()
        val stored = paths.loadManifest()
        val verified = verifyPackageInternal(pkgId, stored[pkgId], env)
        val all = RuntimePackageId.entries.map { id ->
            if (id == pkgId) verified else inspectPackageOnDisk(id, stored[id], env)
        }
        paths.saveManifest(all)
        val msg = "${pkgId.displayName}: ${verified.status.label}" +
            (verified.installedVersion?.let { " ($it)" } ?: "")
        paths.appendLog("INFO", "VERIFY", msg)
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

    suspend fun installOrUpdatePackage(pkgId: RuntimePackageId, forceReinstall: Boolean = false): Result<RuntimePackageRecord> =
        withContext(Dispatchers.IO) {
            if (pkgId == RuntimePackageId.YTDLP) {
                return@withContext installOfficialYtDlp(forceReinstall = forceReinstall)
            }
            // FFmpeg, FFprobe, and Python are native Bionic ELF binaries.
            // Check bundled APK nativeLibraryDir honestly; never download incompatible glibc binaries.
            val env = getEnvironmentInfo()
            val bundledFile = paths.bundledLibraryFile(pkgId)
            if (bundledFile.exists() && bundledFile.canExecute()) {
                val rec = verifyPackage(pkgId)
                return@withContext Result.success(rec)
            }

            val reason = buildString {
                append("${pkgId.displayName} native Android ${env.primaryAbi} binary is not bundled in this APK (${env.nativeLibraryDir}/${pkgId.bundledLibName}). ")
                if (env.isFilesDirExecRestrictedByOs) {
                    append("Android ${env.androidSdkInt} (targetSdk=${env.targetSdkInt}) enforces SELinux W^X, blocking execution of runtime-downloaded ELF binaries from files/runtime/bin/. ")
                }
                append("Bundle ${pkgId.bundledLibName} under app/src/main/jniLibs/${env.primaryAbi}/ or use the existing Termux backend.")
            }
            paths.appendLog("WARN", "INSTALL", reason)
            val rec = verifyPackage(pkgId)
            _uiState.update { it.copy(lastMessage = reason) }
            Result.failure(UnsupportedOperationException(reason))
        }

    suspend fun installDependencies(): String = withContext(Dispatchers.IO) {
        setBusy(true, "Checking & resolving runtime dependencies...")
        paths.ensureDirectories()
        val env = getEnvironmentInfo()
        val missingNative = listOf(RuntimePackageId.PYTHON, RuntimePackageId.FFMPEG, RuntimePackageId.FFPROBE)
            .filter { !paths.bundledLibraryFile(it).exists() }

        val ytRes = installOfficialYtDlp(forceReinstall = false)
        val msg = buildString {
            if (ytRes.isSuccess) {
                append("yt-dlp verified & staged (${ytRes.getOrNull()?.installedVersion}). ")
            } else {
                append("yt-dlp check failed: ${ytRes.exceptionOrNull()?.message}. ")
            }
            if (missingNative.isNotEmpty()) {
                append("Native APK-bundled dependencies missing: ${missingNative.joinToString(", ") { it.displayName }}.")
            } else {
                append("All native bundled dependencies present.")
            }
        }
        paths.appendLog(if (missingNative.isEmpty()) "INFO" else "WARN", "DEPS", msg)
        refreshStateSync()
        _uiState.update { it.copy(isBusy = false, activeOperationLabel = null, lastMessage = msg) }
        msg
    }

    suspend fun updateAll(): String = withContext(Dispatchers.IO) {
        setBusy(true, "Checking official releases for updates...")
        val ytRes = installOfficialYtDlp(forceReinstall = false, onlyIfNewer = true)
        val msg = ytRes.fold(
            onSuccess = { rec ->
                "Update check complete. yt-dlp: ${rec.installedVersion ?: "verified"} (${rec.status.label})."
            },
            onFailure = { err ->
                "Update check failed: ${err.message}"
            }
        )
        paths.appendLog(if (ytRes.isSuccess) "INFO" else "ERROR", "UPDATE", msg)
        refreshStateSync()
        _uiState.update { it.copy(isBusy = false, activeOperationLabel = null, lastMessage = msg) }
        msg
    }

    suspend fun uninstallPackage(pkgId: RuntimePackageId): String = withContext(Dispatchers.IO) {
        setBusy(true, "Uninstalling ${pkgId.displayName}...")
        val env = getEnvironmentInfo()
        val bundledFile = paths.bundledLibraryFile(pkgId)
        val msg = if (bundledFile.exists()) {
            "${pkgId.displayName} is bundled read-only inside the APK and cannot be uninstalled at runtime."
        } else {
            val target = paths.packageFile(pkgId)
            val existed = target.exists()
            if (existed) target.delete()
            val stored = paths.loadManifest().toMutableMap()
            stored.remove(pkgId)
            val updated = RuntimePackageId.entries.map { id ->
                inspectPackageOnDisk(id, stored[id], env)
            }
            paths.saveManifest(updated)
            if (existed) "Uninstalled ${pkgId.displayName} from private runtime storage."
            else "${pkgId.displayName} was not installed in writable storage."
        }
        paths.appendLog("INFO", "UNINSTALL", msg)
        refreshStateSync()
        _uiState.update { it.copy(isBusy = false, activeOperationLabel = null, lastMessage = msg) }
        msg
    }

    suspend fun repairRuntime(): String = withContext(Dispatchers.IO) {
        setBusy(true, "Repairing runtime directories & integrity...")
        val dirsOk = paths.ensureDirectories()
        val tempCleaned = paths.clearTempFiles()
        val env = getEnvironmentInfo()
        val stored = paths.loadManifest()
        val repaired = mutableListOf<RuntimePackageRecord>()
        var removedCorrupt = 0

        for (pkgId in RuntimePackageId.entries) {
            val file = paths.packageFile(pkgId)
            if (file.exists()) {
                val expectedSha = stored[pkgId]?.sha256
                val corrupt = !expectedSha.isNullOrBlank() &&
                    !RuntimeBinaryValidator.verifySha256(file, expectedSha)
                if (corrupt || file.length() == 0L) {
                    file.delete()
                    removedCorrupt++
                    paths.appendLog("WARN", "REPAIR", "Removed corrupted file: ${file.name}")
                }
            }
            repaired.add(verifyPackageInternal(pkgId, stored[pkgId], env))
        }
        paths.saveManifest(repaired)
        val msg = "Repair complete (dirs=${if (dirsOk) "OK" else "FAIL"}, cleanedTemp=$tempCleaned, removedCorrupt=$removedCorrupt)."
        paths.appendLog("INFO", "REPAIR", msg)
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
        val env = getEnvironmentInfo()
        val bundled = paths.bundledLibraryFile(pkgId)
        val staged = paths.packageFile(pkgId)
        val targetPath = when {
            bundled.exists() -> bundled.absolutePath
            pkgId == RuntimePackageId.YTDLP && staged.exists() && paths.bundledLibraryFile(RuntimePackageId.PYTHON).exists() ->
                paths.bundledLibraryFile(RuntimePackageId.PYTHON).absolutePath
            staged.exists() -> staged.absolutePath
            else -> return@withContext ProcessExecutionResult(
                jobId = "probe_${pkgId.id}",
                status = ProcessExecutionStatus.FAILED,
                errorMessage = "${pkgId.displayName} binary is not present on disk."
            )
        }
        val args = when {
            pkgId == RuntimePackageId.YTDLP && targetPath.contains("python") -> listOf(staged.absolutePath, "--version")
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
        _uiState.update {
            it.copy(
                logs = paths.readRecentLogs(),
                lastMessage = if (result.isSuccess) {
                    "${pkgId.displayName}: ${result.stdout.lineSequence().firstOrNull().orEmpty()}"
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

        setBusy(true, "Fetching official yt-dlp release metadata...")
        updatePackageProgress(RuntimePackageId.YTDLP, RuntimePackageStatus.DOWNLOADING, 0.05f, "Checking GitHub releases...")

        val release = try {
            fetchLatestYtDlpRelease()
        } catch (e: Exception) {
            val err = "GitHub release check failed: ${e.message}"
            paths.appendLog("ERROR", "YTDLP", err)
            refreshStateSync()
            _uiState.update { it.copy(isBusy = false, activeOperationLabel = null, lastMessage = err) }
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

        // 1. Download official SHA2-256SUMS first so nothing unverified is ever installed.
        val expectedSha = try {
            updatePackageProgress(RuntimePackageId.YTDLP, RuntimePackageStatus.DOWNLOADING, 0.12f, "Downloading SHA2-256SUMS...")
            val sumsText = downloadText(release.checksumsUrl)
            RuntimeBinaryValidator.parseOfficialSha256Sums(sumsText, "yt-dlp")
                ?: throw IllegalStateException("Official SHA2-256SUMS did not contain an entry for 'yt-dlp'.")
        } catch (e: Exception) {
            val err = "Failed to verify upstream checksum list: ${e.message}"
            paths.appendLog("ERROR", "YTDLP", err)
            refreshStateSync()
            _uiState.update { it.copy(isBusy = false, activeOperationLabel = null, lastMessage = err) }
            return@withContext Result.failure(e)
        }

        // 2. Stream download yt-dlp official zipapp to isolated temp file with real progress.
        val tempFile = File(paths.tempDir, "yt-dlp-${release.tagVersion}.tmp")
        try {
            downloadFileWithProgress(release.assetUrl, tempFile, release.assetSizeBytes) { progress ->
                val pct = 0.15f + (progress * 0.72f)
                updatePackageProgress(
                    RuntimePackageId.YTDLP,
                    RuntimePackageStatus.DOWNLOADING,
                    pct.coerceIn(0.15f, 0.87f),
                    "Downloading yt-dlp ${release.tagVersion}... ${(progress * 100).toInt()}%"
                )
            }

            // 3. Verify SHA-256 and inspect binary format BEFORE moving into packages/
            updatePackageProgress(RuntimePackageId.YTDLP, RuntimePackageStatus.VERIFYING, 0.92f, "Verifying SHA-256 checksum...")
            val actualSha = RuntimeBinaryValidator.computeSha256(tempFile)
            if (!RuntimeBinaryValidator.verifySha256(tempFile, expectedSha)) {
                tempFile.delete()
                throw SecurityException("SHA-256 mismatch! Expected $expectedSha but got $actualSha")
            }

            val inspection = RuntimeBinaryValidator.inspectBinary(tempFile, computeHash = false)
            if (inspection.format != BinaryFormat.ZIPAPP && inspection.format != BinaryFormat.SCRIPT) {
                tempFile.delete()
                throw IllegalStateException("Unexpected yt-dlp format: ${inspection.detail}")
            }

            // 4. Commit atomically to files/runtime/packages/yt-dlp (rollback old copy only after replace succeeds).
            val backupFile = File(paths.tempDir, "yt-dlp.bak")
            if (destFile.exists()) {
                destFile.copyTo(backupFile, overwrite = true)
            }
            if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
            }
            backupFile.delete()
            // Ensure readable; mark executable flag only where OS allows (never bypasses W^X).
            runCatching { destFile.setReadable(true, true) }
            runCatching { destFile.setExecutable(true, true) }

            val pythonReady = paths.bundledLibraryFile(RuntimePackageId.PYTHON).exists()
            val status = if (pythonReady) {
                RuntimePackageStatus.BUNDLED_EXEC_READY
            } else {
                RuntimePackageStatus.STAGED_NEEDS_PYTHON
            }
            val diag = if (pythonReady) {
                "Verified official yt-dlp zipapp (Python runtime bundled)."
            } else {
                "Official yt-dlp ${release.tagVersion} downloaded & SHA-256 verified. Needs bundled libpython3.so (or Termux Python) to execute."
            }

            val newRecord = RuntimePackageRecord(
                packageId = RuntimePackageId.YTDLP,
                status = status,
                installedVersion = release.tagVersion,
                latestKnownVersion = release.tagVersion,
                sha256 = actualSha,
                sha256Verified = true,
                architecture = inspection.architecture ?: "noarch (python)",
                sizeBytes = destFile.length(),
                resolvedPath = destFile.absolutePath,
                sourceUrl = release.assetUrl,
                isBundledInApk = false,
                isExecutable = pythonReady,
                lastUpdatedMs = System.currentTimeMillis(),
                downloadProgress = null,
                diagnosticMessage = diag
            )
            val all = RuntimePackageId.entries.map { id ->
                if (id == RuntimePackageId.YTDLP) newRecord else inspectPackageOnDisk(id, stored[id], env)
            }
            paths.saveManifest(all)
            paths.appendLog("INFO", "YTDLP", "Installed yt-dlp ${release.tagVersion} (sha256=${actualSha.take(12)}..., ${destFile.length()} bytes)")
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
            tempFile.delete()
            val err = "yt-dlp install failed: ${e.message}"
            paths.appendLog("ERROR", "YTDLP", err)
            refreshStateSync()
            _uiState.update { it.copy(isBusy = false, activeOperationLabel = null, lastMessage = err) }
            Result.failure(e)
        } finally {
            activeHttpCall = null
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
            return RuntimePackageRecord(
                packageId = pkgId,
                status = if (bundled.canExecute()) RuntimePackageStatus.BUNDLED_EXEC_READY else RuntimePackageStatus.OS_EXEC_BLOCKED,
                installedVersion = previous?.installedVersion,
                latestKnownVersion = previous?.latestKnownVersion,
                sha256 = previous?.sha256,
                sha256Verified = previous?.sha256Verified ?: false,
                architecture = info.architecture ?: env.primaryAbi,
                sizeBytes = bundled.length(),
                resolvedPath = bundled.absolutePath,
                isBundledInApk = true,
                isExecutable = bundled.canExecute(),
                lastUpdatedMs = previous?.lastUpdatedMs ?: bundled.lastModified(),
                diagnosticMessage = "Bundled in APK read-only nativeLibraryDir (${info.detail})."
            )
        }

        val local = paths.packageFile(pkgId)
        if (local.exists() && local.isFile && local.length() > 0L) {
            val info = RuntimeBinaryValidator.inspectBinary(local, computeHash = false)
            val pythonBundled = paths.bundledLibraryFile(RuntimePackageId.PYTHON).exists()
            val status = when {
                pkgId == RuntimePackageId.YTDLP && pythonBundled -> RuntimePackageStatus.BUNDLED_EXEC_READY
                pkgId == RuntimePackageId.YTDLP -> RuntimePackageStatus.STAGED_NEEDS_PYTHON
                env.isFilesDirExecRestrictedByOs -> RuntimePackageStatus.OS_EXEC_BLOCKED
                else -> RuntimePackageStatus.MISSING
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
                isExecutable = pkgId == RuntimePackageId.YTDLP && pythonBundled,
                lastUpdatedMs = previous?.lastUpdatedMs ?: local.lastModified(),
                diagnosticMessage = previous?.diagnosticMessage ?: info.detail
            )
        }

        val status = if (pkgId == RuntimePackageId.YTDLP) {
            RuntimePackageStatus.MISSING
        } else {
            RuntimePackageStatus.REQUIRES_APK_BUNDLE
        }
        val diag = if (pkgId == RuntimePackageId.YTDLP) {
            "Not downloaded yet. Tap Install to fetch official SHA-256 verified yt-dlp zipapp."
        } else {
            "Not bundled in nativeLibraryDir. On Android ${env.androidSdkInt} (targetSdk=${env.targetSdkInt}), native ELF binaries require bundling as jniLibs/${env.primaryAbi}/${pkgId.bundledLibName} (or use Termux)."
        }
        return RuntimePackageRecord(
            packageId = pkgId,
            status = status,
            latestKnownVersion = previous?.latestKnownVersion,
            architecture = env.primaryAbi,
            isBundledInApk = false,
            isExecutable = false,
            diagnosticMessage = diag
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
            val args = if (pkgId == RuntimePackageId.FFMPEG || pkgId == RuntimePackageId.FFPROBE) listOf("-version") else listOf("--version")
            val probe = processEngine.execute(
                jobId = "verify_${pkgId.id}",
                label = "Verify ${pkgId.displayName}",
                executablePath = bundled.absolutePath,
                args = args,
                timeoutMs = 10_000L
            )
            val versionLine = probe.stdout.lineSequence().firstOrNull()?.trim()?.take(80)
            return RuntimePackageRecord(
                packageId = pkgId,
                status = when {
                    !abiOk -> RuntimePackageStatus.ERROR
                    probe.isSuccess -> RuntimePackageStatus.BUNDLED_EXEC_READY
                    probe.status == ProcessExecutionStatus.BLOCKED_BY_OS_POLICY -> RuntimePackageStatus.OS_EXEC_BLOCKED
                    else -> RuntimePackageStatus.ERROR
                },
                installedVersion = versionLine ?: previous?.installedVersion,
                sha256 = info.sha256,
                sha256Verified = !info.sha256.isNullOrBlank(),
                architecture = info.architecture,
                sizeBytes = bundled.length(),
                resolvedPath = bundled.absolutePath,
                isBundledInApk = true,
                isExecutable = probe.isSuccess,
                lastUpdatedMs = System.currentTimeMillis(),
                diagnosticMessage = if (probe.isSuccess) "Verified executable via ProcessBuilder." else probe.errorMessage
            )
        }

        val local = paths.packageFile(pkgId)
        if (local.exists() && local.isFile && local.length() > 0L) {
            val info = RuntimeBinaryValidator.inspectBinary(local, computeHash = true)
            val hashMatches = previous?.sha256.isNullOrBlank() ||
                (info.sha256 != null && info.sha256.equals(previous?.sha256, ignoreCase = true))
            val pythonBundled = paths.bundledLibraryFile(RuntimePackageId.PYTHON).exists()
            val status = when {
                !hashMatches -> RuntimePackageStatus.ERROR
                pkgId == RuntimePackageId.YTDLP && pythonBundled -> RuntimePackageStatus.BUNDLED_EXEC_READY
                pkgId == RuntimePackageId.YTDLP -> RuntimePackageStatus.STAGED_NEEDS_PYTHON
                else -> RuntimePackageStatus.OS_EXEC_BLOCKED
            }
            return RuntimePackageRecord(
                packageId = pkgId,
                status = status,
                installedVersion = previous?.installedVersion,
                latestKnownVersion = previous?.latestKnownVersion,
                sha256 = info.sha256,
                sha256Verified = hashMatches && !info.sha256.isNullOrBlank(),
                architecture = info.architecture,
                sizeBytes = local.length(),
                resolvedPath = local.absolutePath,
                sourceUrl = previous?.sourceUrl,
                isBundledInApk = false,
                isExecutable = pkgId == RuntimePackageId.YTDLP && pythonBundled && hashMatches,
                lastUpdatedMs = System.currentTimeMillis(),
                diagnosticMessage = when {
                    !hashMatches -> "Integrity check failed (SHA-256 mismatch). Run Repair Runtime."
                    pkgId == RuntimePackageId.YTDLP && !pythonBundled ->
                        "SHA-256 verified (${info.detail}). Needs bundled libpython3.so (or Termux Python) to run natively."
                    else -> info.detail
                }
            )
        }

        return inspectPackageOnDisk(pkgId, previous, env)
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
                throw IllegalStateException("HTTP ${resp.code} from GitHub Releases API")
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
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} downloading checksums")
            return resp.body?.string() ?: throw IllegalStateException("Empty checksum response")
        }
    }

    private fun downloadFileWithProgress(
        url: String,
        target: File,
        expectedBytes: Long,
        onProgress: (Float) -> Unit
    ) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "MediaX-Android-Runtime")
            .build()
        val call = httpClient.newCall(req)
        activeHttpCall = call
        call.execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} downloading asset")
            val body = resp.body ?: throw IllegalStateException("Empty download body")
            val total = body.contentLength().takeIf { it > 0L } ?: expectedBytes
            var downloaded = 0L
            var lastReportMs = 0L
            body.byteStream().use { input ->
                FileOutputStream(target).use { output ->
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
        val executableCount = records.count { it.status == RuntimePackageStatus.BUNDLED_EXEC_READY }
        val stagedCount = records.count { it.status == RuntimePackageStatus.STAGED_NEEDS_PYTHON }
        return when {
            executableCount >= RuntimePackageId.entries.size -> RuntimeOverallStatus.READY
            executableCount > 0 || stagedCount > 0 -> RuntimeOverallStatus.PARTIAL
            else -> RuntimeOverallStatus.NEEDS_SETUP
        }
    }

    companion object {
        const val YTDLP_LATEST_RELEASE_API = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"
    }
}
