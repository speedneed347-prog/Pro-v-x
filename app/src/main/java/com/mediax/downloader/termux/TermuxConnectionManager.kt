package com.mediax.downloader.termux

import android.app.ForegroundServiceStartNotAllowedException
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.mediax.downloader.domain.CommandLogEntry
import com.mediax.downloader.domain.EngineProbeTarget
import com.mediax.downloader.domain.EngineToolStatus
import com.mediax.downloader.domain.ExternalEngineType
import com.mediax.downloader.domain.InstallState
import com.mediax.downloader.domain.MediaUtilityType
import com.mediax.downloader.domain.MediaXError
import com.mediax.downloader.domain.MediaXErrorType
import com.mediax.downloader.domain.TermuxEnvironmentStatus
import com.mediax.downloader.domain.TermuxExecutionResult
import com.mediax.downloader.domain.UrlValidationResult
import com.mediax.downloader.ytdlp.UrlValidator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

interface TermuxCommandExecutor {
    suspend fun executeCommand(
        commandTitle: String,
        executablePath: String,
        arguments: Array<String>,
        background: Boolean = true,
        timeoutMs: Long = 30_000L
    ): TermuxExecutionResult
}

class TermuxConnectionManager(
    private val context: Context
) : TermuxCommandExecutor {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requestCodeCounter = AtomicInteger(1000)
    private val probeMutex = Mutex()

    private val _termuxStatus = MutableStateFlow(TermuxEnvironmentStatus())
    val termuxStatus: StateFlow<TermuxEnvironmentStatus> = _termuxStatus.asStateFlow()

    private val _ytDlpStatus = MutableStateFlow(
        EngineToolStatus(
            name = ExternalEngineType.YTDLP.displayName,
            roleLabel = "External Download Engine"
        )
    )
    val ytDlpStatus: StateFlow<EngineToolStatus> = _ytDlpStatus.asStateFlow()

    private val _ffmpegStatus = MutableStateFlow(
        EngineToolStatus(
            name = MediaUtilityType.FFMPEG.displayName,
            roleLabel = "Media Processing Utility"
        )
    )
    val ffmpegStatus: StateFlow<EngineToolStatus> = _ffmpegStatus.asStateFlow()

    private val _ffprobeStatus = MutableStateFlow(
        EngineToolStatus(
            name = MediaUtilityType.FFPROBE.displayName,
            roleLabel = "Media Inspection Utility"
        )
    )
    val ffprobeStatus: StateFlow<EngineToolStatus> = _ffprobeStatus.asStateFlow()

    private val _logs = MutableStateFlow<List<CommandLogEntry>>(emptyList())
    val logs: StateFlow<List<CommandLogEntry>> = _logs.asStateFlow()

    fun isTermuxInstalled(): Boolean = getTermuxVersionName() != null

    fun getTermuxVersionName(): String? {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    TermuxConstants.TERMUX_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(TermuxConstants.TERMUX_PACKAGE, 0)
            }
            info.versionName ?: "Installed"
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    fun isRunCommandServiceAvailable(): Boolean {
        val probeIntent = Intent(TermuxConstants.ACTION_RUN_COMMAND).apply {
            component = ComponentName(
                TermuxConstants.TERMUX_PACKAGE,
                TermuxConstants.TERMUX_RUN_COMMAND_SERVICE
            )
        }
        val resolveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.resolveService(
                probeIntent,
                PackageManager.ResolveInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.resolveService(probeIntent, 0)
        } ?: return false
        val serviceInfo = resolveInfo.serviceInfo ?: return false
        return serviceInfo.packageName == TermuxConstants.TERMUX_PACKAGE &&
            serviceInfo.name == TermuxConstants.TERMUX_RUN_COMMAND_SERVICE &&
            serviceInfo.exported
    }

    fun hasRunCommandPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            TermuxConstants.PERMISSION_RUN_COMMAND
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun buildRunCommandIntent(
        executionId: String,
        executablePath: String,
        arguments: Array<String>,
        background: Boolean = true
    ): Intent {
        val resultIntent = Intent(context, TermuxCommandResultReceiver::class.java).apply {
            putExtra(TermuxConstants.EXTRA_EXECUTION_ID, executionId)
        }
        val flags = PendingIntent.FLAG_ONE_SHOT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCodeCounter.incrementAndGet(),
            resultIntent,
            flags
        )
        return Intent(TermuxConstants.ACTION_RUN_COMMAND).apply {
            component = ComponentName(
                TermuxConstants.TERMUX_PACKAGE,
                TermuxConstants.TERMUX_RUN_COMMAND_SERVICE
            )
            putExtra(TermuxConstants.EXTRA_COMMAND_PATH, executablePath)
            putExtra(TermuxConstants.EXTRA_ARGUMENTS, arguments)
            putExtra(TermuxConstants.EXTRA_WORKDIR, TermuxConstants.TERMUX_HOME)
            putExtra(TermuxConstants.EXTRA_BACKGROUND, background)
            if (!background) {
                putExtra(TermuxConstants.EXTRA_SESSION_ACTION, "0")
            }
            putExtra(TermuxConstants.EXTRA_PENDING_INTENT, pendingIntent)
        }
    }

    override suspend fun executeCommand(
        commandTitle: String,
        executablePath: String,
        arguments: Array<String>,
        background: Boolean,
        timeoutMs: Long
    ): TermuxExecutionResult = withContext(Dispatchers.IO) {
        if (!isTermuxInstalled()) {
            val res = TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = "Termux package (${TermuxConstants.TERMUX_PACKAGE}) is not installed.",
                internalErrorCode = ERR_TERMUX_NOT_INSTALLED,
                internalErrorMessage = "Termux not installed"
            )
            appendLog(commandTitle, res)
            return@withContext res
        }
        if (!isRunCommandServiceAvailable()) {
            val res = TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = "Termux service ${TermuxConstants.TERMUX_RUN_COMMAND_SERVICE} is unavailable or not exported.",
                internalErrorCode = ERR_SERVICE_UNAVAILABLE,
                internalErrorMessage = "RunCommandService unavailable"
            )
            appendLog(commandTitle, res)
            return@withContext res
        }
        if (!hasRunCommandPermission()) {
            val res = TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = "Missing ${TermuxConstants.PERMISSION_RUN_COMMAND} permission.",
                internalErrorCode = ERR_PERMISSION_DENIED,
                internalErrorMessage = "Permission missing"
            )
            appendLog(commandTitle, res)
            return@withContext res
        }

        val executionId = UUID.randomUUID().toString()
        val deferred = TermuxResultBus.register(executionId)
        val intent = buildRunCommandIntent(executionId, executablePath, arguments, background)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (se: SecurityException) {
            TermuxResultBus.cancel(executionId, se.message ?: "SecurityException")
            val res = TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = se.message ?: "Termux blocked external command execution. Enable allow-external-apps=true in ~/.termux/termux.properties.",
                internalErrorCode = ERR_SECURITY_OR_EXTERNAL_APPS,
                internalErrorMessage = "allow-external-apps disabled or permission rejected"
            )
            appendLog(commandTitle, res)
            return@withContext res
        } catch (e: Exception) {
            TermuxResultBus.cancel(executionId, e.message ?: "Failed to start Termux service")
            val isBgFgsBlocked = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            val res = TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = if (isBgFgsBlocked) {
                    "Android blocked starting Termux RunCommandService from background. Tap Health Check while MediaX is open."
                } else {
                    e.message ?: "Failed to invoke Termux RunCommandService."
                },
                internalErrorCode = if (isBgFgsBlocked) ERR_BACKGROUND_START_BLOCKED else ERR_SERVICE_START_FAILED,
                internalErrorMessage = e.message ?: e::class.java.simpleName
            )
            appendLog(commandTitle, res)
            return@withContext res
        }

        val result = withTimeoutOrNull(timeoutMs) {
            deferred.await()
        } ?: run {
            TermuxResultBus.cancel(executionId, "Termux RUN_COMMAND timed out after ${timeoutMs}ms")
            TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = "Command timed out after ${timeoutMs / 1000}s. Ensure Termux is unrestricted for battery usage and allow-external-apps=true is enabled.",
                internalErrorCode = ERR_TIMEOUT,
                internalErrorMessage = "Command timed out after ${timeoutMs / 1000}s"
            )
        }

        appendLog(commandTitle, result)
        result
    }

    suspend fun refreshEnvironmentAndHealth(): TermuxEnvironmentStatus = probeMutex.withLock {
        val preflightFailure = checkPreflightStatus(targetsAllTools = true)
        if (preflightFailure != null) {
            return@withLock preflightFailure
        }

        val versionName = getTermuxVersionName()
        _termuxStatus.update {
            it.copy(
                isTermuxInstalled = true,
                termuxVersionName = versionName,
                isRunCommandServiceAvailable = true,
                hasRunCommandPermission = true,
                isChecking = true
            )
        }
        _ytDlpStatus.update { it.copy(state = InstallState.CHECKING, diagnosticMessage = null) }
        _ffmpegStatus.update { it.copy(state = InstallState.CHECKING, diagnosticMessage = null) }
        _ffprobeStatus.update { it.copy(state = InstallState.CHECKING, diagnosticMessage = null) }

        val probeResult = executeCommand(
            commandTitle = "Environment Health Check",
            executablePath = TermuxConstants.TERMUX_SH_PATH,
            arguments = arrayOf("-c", TermuxScripts.PROBE_ENVIRONMENT_SH),
            background = true,
            timeoutMs = 15_000L
        )

        val now = System.currentTimeMillis()
        val parsed = evaluateFullProbeResult(probeResult, versionName, now)
        _ytDlpStatus.value = parsed.ytDlp
        _ffmpegStatus.value = parsed.ffmpeg
        _ffprobeStatus.value = parsed.ffprobe
        _termuxStatus.value = parsed.environment
        parsed.environment
    }

    suspend fun checkSingleEngineTool(target: EngineProbeTarget): EngineToolStatus = probeMutex.withLock {
        val preflightFailure = checkPreflightStatus(targetsAllTools = false, singleTarget = target)
        if (preflightFailure != null) {
            return@withLock when (target) {
                EngineProbeTarget.YTDLP -> _ytDlpStatus.value
                EngineProbeTarget.FFMPEG -> _ffmpegStatus.value
                EngineProbeTarget.FFPROBE -> _ffprobeStatus.value
            }
        }

        val versionName = getTermuxVersionName()
        _termuxStatus.update {
            it.copy(
                isTermuxInstalled = true,
                termuxVersionName = versionName,
                isRunCommandServiceAvailable = true,
                hasRunCommandPermission = true,
                isChecking = true
            )
        }
        updateToolFlow(target) { it.copy(state = InstallState.CHECKING, diagnosticMessage = null) }

        val script = TermuxScripts.buildSingleToolProbeSh(
            binaryName = target.binaryName,
            keyPrefix = target.keyPrefix,
            versionArg = target.versionArg
        )
        val probeResult = executeCommand(
            commandTitle = "Check ${target.binaryName}",
            executablePath = TermuxConstants.TERMUX_SH_PATH,
            arguments = arrayOf("-c", script),
            background = true,
            timeoutMs = 15_000L
        )

        val now = System.currentTimeMillis()
        val kv = parseKeyValues(probeResult.stdout)
        val validationError = validateProbeResult(probeResult, kv)
        if (validationError != null) {
            val (err, allowExternalConfigured) = classifyProbeFailure(probeResult, validationError)
            _termuxStatus.value = TermuxEnvironmentStatus(
                isTermuxInstalled = true,
                termuxVersionName = versionName,
                isRunCommandServiceAvailable = true,
                hasRunCommandPermission = true,
                allowExternalAppsConfigured = allowExternalConfigured,
                isChecking = false,
                architecture = _termuxStatus.value.architecture,
                pythonPath = _termuxStatus.value.pythonPath,
                lastProbeError = err,
                lastCheckedMs = now
            )
            val errStatus = buildConnectionErrorToolStatus(target, err.message, now)
            updateToolFlow(target) { errStatus }
            return@withLock errStatus
        }

        val arch = kv["ARCH"]?.takeIf { it.isNotBlank() && it != "unknown" }
            ?: _termuxStatus.value.architecture
        val toolStatus = buildToolStatusFromKv(target, kv, arch, now)
        updateToolFlow(target) { toolStatus }
        _termuxStatus.update {
            it.copy(
                isTermuxInstalled = true,
                termuxVersionName = versionName,
                isRunCommandServiceAvailable = true,
                hasRunCommandPermission = true,
                allowExternalAppsConfigured = true,
                isChecking = false,
                architecture = arch,
                lastProbeError = null,
                lastCheckedMs = now
            )
        }
        toolStatus
    }

    private fun checkPreflightStatus(
        targetsAllTools: Boolean,
        singleTarget: EngineProbeTarget? = null
    ): TermuxEnvironmentStatus? {
        val now = System.currentTimeMillis()
        val installed = isTermuxInstalled()
        val versionName = getTermuxVersionName()
        val serviceAvailable = installed && isRunCommandServiceAvailable()
        val hasPermission = hasRunCommandPermission()

        if (!installed) {
            val err = MediaXError(
                type = MediaXErrorType.TERMUX_DISCONNECTED,
                message = "Termux (${TermuxConstants.TERMUX_PACKAGE}) is not installed on this device."
            )
            val status = TermuxEnvironmentStatus(
                isTermuxInstalled = false,
                isRunCommandServiceAvailable = false,
                hasRunCommandPermission = hasPermission,
                isChecking = false,
                lastProbeError = err,
                lastCheckedMs = now
            )
            _termuxStatus.value = status
            applyPreflightToolError(targetsAllTools, singleTarget, InstallState.ERROR, err.message, now)
            return status
        }

        if (!serviceAvailable) {
            val err = MediaXError(
                type = MediaXErrorType.TERMUX_DISCONNECTED,
                message = "Termux RunCommandService is missing or not exported."
            )
            val status = TermuxEnvironmentStatus(
                isTermuxInstalled = true,
                termuxVersionName = versionName,
                isRunCommandServiceAvailable = false,
                hasRunCommandPermission = hasPermission,
                isChecking = false,
                lastProbeError = err,
                lastCheckedMs = now
            )
            _termuxStatus.value = status
            applyPreflightToolError(targetsAllTools, singleTarget, InstallState.ERROR, err.message, now)
            return status
        }

        if (!hasPermission) {
            val err = MediaXError(MediaXErrorType.RUN_COMMAND_PERMISSION_MISSING)
            val status = TermuxEnvironmentStatus(
                isTermuxInstalled = true,
                termuxVersionName = versionName,
                isRunCommandServiceAvailable = true,
                hasRunCommandPermission = false,
                isChecking = false,
                lastProbeError = err,
                lastCheckedMs = now
            )
            _termuxStatus.value = status
            applyPreflightToolError(targetsAllTools, singleTarget, InstallState.ERROR, "RUN_COMMAND permission missing", now)
            return status
        }

        return null
    }

    private fun applyPreflightToolError(
        targetsAllTools: Boolean,
        singleTarget: EngineProbeTarget?,
        state: InstallState,
        reason: String,
        now: Long
    ) {
        if (targetsAllTools || singleTarget == EngineProbeTarget.YTDLP) {
            _ytDlpStatus.update {
                it.copy(state = state, version = null, executablePath = null, diagnosticMessage = reason, lastCheckedMs = now)
            }
        }
        if (targetsAllTools || singleTarget == EngineProbeTarget.FFMPEG) {
            _ffmpegStatus.update {
                it.copy(state = state, version = null, executablePath = null, diagnosticMessage = reason, lastCheckedMs = now)
            }
        }
        if (targetsAllTools || singleTarget == EngineProbeTarget.FFPROBE) {
            _ffprobeStatus.update {
                it.copy(state = state, version = null, executablePath = null, diagnosticMessage = reason, lastCheckedMs = now)
            }
        }
    }

    private fun updateToolFlow(target: EngineProbeTarget, updater: (EngineToolStatus) -> EngineToolStatus) {
        when (target) {
            EngineProbeTarget.YTDLP -> _ytDlpStatus.update(updater)
            EngineProbeTarget.FFMPEG -> _ffmpegStatus.update(updater)
            EngineProbeTarget.FFPROBE -> _ffprobeStatus.update(updater)
        }
    }

    data class MetadataExtractionOutput(
        val executionResult: TermuxExecutionResult,
        val metadataJson: String?,
        val verboseLog: String?
    )

    suspend fun runMetadataExtraction(
        url: String,
        extraCandidateUrls: List<String> = emptyList()
    ): MetadataExtractionOutput {
        val validation = UrlValidator.validate(url)
        if (validation is UrlValidationResult.Invalid) {
            val invalidRes = TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = validation.error.message,
                internalErrorCode = ERR_INVALID_URL,
                internalErrorMessage = validation.error.message
            )
            appendLog("yt-dlp URL Validation", invalidRes)
            return MetadataExtractionOutput(invalidRes, null, validation.error.message)
        }
        val safeUrl = (validation as UrlValidationResult.Valid).normalizedUrl

        if (!_termuxStatus.value.isConnected || !_ytDlpStatus.value.isReady) {
            refreshEnvironmentAndHealth()
        }
        val python = TermuxConstants.TERMUX_PYTHON_PATH
        val ytdlp = TermuxConstants.TERMUX_YTDLP_PATH
        val ffprobe = _ffprobeStatus.value.executablePath?.takeIf { it.isNotBlank() }
            ?: TermuxConstants.TERMUX_FFPROBE_PATH

        LocalIpcServer().use { ipc ->
            ipc.start(scope)
            val baseArgs = mutableListOf(
                "-c",
                TermuxScripts.EXTRACT_METADATA_PY,
                ipc.port.toString(),
                ipc.token,
                ytdlp,
                safeUrl,
                ffprobe
            )
            extraCandidateUrls
                .mapNotNull { (UrlValidator.validate(it) as? UrlValidationResult.Valid)?.normalizedUrl }
                .distinct()
                .take(25)
                .forEach { baseArgs.add(it) }

            val rawResult = executeCommand(
                commandTitle = if (extraCandidateUrls.isEmpty()) "yt-dlp Metadata Extraction" else "yt-dlp Metadata Extraction (+WebView)",
                executablePath = python,
                arguments = baseArgs.toTypedArray(),
                background = true,
                timeoutMs = 120_000L
            )
            val verbose = ipc.verboseLog?.takeIf { it.isNotBlank() }
            val enrichedResult = if (!rawResult.isSuccess && verbose != null) {
                rawResult.copy(stderr = verbose, stderrOriginalLength = verbose.length)
            } else {
                rawResult
            }
            if (!rawResult.isSuccess && verbose != null) {
                appendLog("yt-dlp Verbose Extraction Log", enrichedResult)
            }
            return MetadataExtractionOutput(enrichedResult, ipc.metadataJson, verbose)
        }
    }

    suspend fun runDownloadPipeline(
        taskId: String,
        url: String,
        formatSelector: String,
        targetExtension: String,
        streamMode: String,
        destinationFile: File,
        refererUrl: String? = null,
        onProgressEvent: suspend (IpcEvent) -> Unit
    ): Triple<TermuxExecutionResult, String?, String?> {
        val validation = UrlValidator.validate(url)
        if (validation is UrlValidationResult.Invalid) {
            val invalidRes = TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = validation.error.message,
                internalErrorCode = ERR_INVALID_URL,
                internalErrorMessage = validation.error.message
            )
            appendLog("yt-dlp Download URL Validation ($taskId)", invalidRes)
            return Triple(invalidRes, null, validation.error.message)
        }
        val safeUrl = (validation as UrlValidationResult.Valid).normalizedUrl

        if (!_termuxStatus.value.isConnected || !_ytDlpStatus.value.isReady) {
            refreshEnvironmentAndHealth()
        }
        val python = TermuxConstants.TERMUX_PYTHON_PATH
        val ytdlp = TermuxConstants.TERMUX_YTDLP_PATH
        val ffmpeg = _ffmpegStatus.value.executablePath?.takeIf { it.isNotBlank() }
            ?: TermuxConstants.TERMUX_FFMPEG_PATH
        val ffprobe = _ffprobeStatus.value.executablePath?.takeIf { it.isNotBlank() }
            ?: TermuxConstants.TERMUX_FFPROBE_PATH
        val safeReferer = refererUrl
            ?.let { (UrlValidator.validate(it) as? UrlValidationResult.Valid)?.normalizedUrl }
            .orEmpty()

        LocalIpcServer(
            destinationFile = destinationFile,
            onEvent = onProgressEvent
        ).use { ipc ->
            ipc.start(scope)
            val rawResult = executeCommand(
                commandTitle = "yt-dlp Download ($taskId)",
                executablePath = python,
                arguments = arrayOf(
                    "-c",
                    TermuxScripts.DOWNLOAD_PIPELINE_PY,
                    ipc.port.toString(),
                    ipc.token,
                    ytdlp,
                    ffmpeg,
                    ffprobe,
                    taskId,
                    safeUrl,
                    formatSelector,
                    targetExtension,
                    streamMode,
                    safeReferer
                ),
                background = true,
                timeoutMs = 30 * 60 * 1000L
            )
            val verbose = ipc.verboseLog?.takeIf { it.isNotBlank() }
            val finalResult = if (!rawResult.isSuccess && verbose != null) {
                rawResult.copy(stderr = verbose, stderrOriginalLength = verbose.length)
            } else {
                rawResult
            }
            return Triple(finalResult, ipc.ffprobeJson, ipc.uploadError)
        }
    }

    suspend fun runAuthorizedMaintenance(
        actionLabel: String,
        shellScript: String
    ): TermuxExecutionResult {
        val result = executeCommand(
            commandTitle = actionLabel,
            executablePath = TermuxConstants.TERMUX_SH_PATH,
            arguments = arrayOf("-c", shellScript),
            background = true,
            timeoutMs = 180_000L
        )
        refreshEnvironmentAndHealth()
        return result
    }

    fun openTermuxApp() {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(TermuxConstants.TERMUX_PACKAGE)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
        }
    }

    private fun appendLog(title: String, result: TermuxExecutionResult) {
        val entry = CommandLogEntry(
            commandTitle = title,
            stdout = result.stdout.take(16000),
            stderr = result.stderr.take(16000),
            exitCode = result.exitCode,
            internalErrorCode = result.internalErrorCode,
            internalErrorMessage = result.internalErrorMessage
        )
        _logs.update { current -> (listOf(entry) + current).take(50) }
    }

    data class FullProbeEvaluation(
        val environment: TermuxEnvironmentStatus,
        val ytDlp: EngineToolStatus,
        val ffmpeg: EngineToolStatus,
        val ffprobe: EngineToolStatus
    )

    companion object {
        const val ERR_TERMUX_NOT_INSTALLED = -10
        const val ERR_PERMISSION_DENIED = -11
        const val ERR_SECURITY_OR_EXTERNAL_APPS = -12
        const val ERR_SERVICE_START_FAILED = -13
        const val ERR_TIMEOUT = -14
        const val ERR_SERVICE_UNAVAILABLE = -15
        const val ERR_BACKGROUND_START_BLOCKED = -16
        const val ERR_INVALID_URL = -17

        private val YTDLP_CALVER_REGEX = Regex("""\b(20\d{2}\.\d{2}\.\d{2}(?:\.[a-zA-Z0-9]+)*)\b""")
        private val FFMPEG_VERSION_REGEX = Regex("""(?:^|\s)ffmpeg\s+version\s+([^\s]+)""", RegexOption.IGNORE_CASE)
        private val FFPROBE_VERSION_REGEX = Regex("""(?:^|\s)ffprobe\s+version\s+([^\s]+)""", RegexOption.IGNORE_CASE)

        fun parseKeyValues(output: String): Map<String, String> {
            val map = mutableMapOf<String, String>()
            output.lineSequence().forEach { line ->
                val idx = line.indexOf('=')
                if (idx > 0) {
                    val key = line.substring(0, idx).trim()
                    val value = line.substring(idx + 1).trim()
                    map[key] = value
                }
            }
            return map
        }

        fun extractCleanVersion(target: EngineProbeTarget, rawOutput: String?): String? {
            val raw = rawOutput?.trim()?.takeIf { it.isNotBlank() } ?: return null
            return when (target) {
                EngineProbeTarget.YTDLP -> {
                    YTDLP_CALVER_REGEX.find(raw)?.groupValues?.getOrNull(1)
                        ?: raw.lineSequence()
                            .map { it.trim() }
                            .lastOrNull { line ->
                                line.isNotBlank() &&
                                    !line.startsWith("WARNING", ignoreCase = true) &&
                                    !line.startsWith("DeprecationWarning", ignoreCase = true) &&
                                    !line.contains("traceback", ignoreCase = true)
                            }
                }
                EngineProbeTarget.FFMPEG -> FFMPEG_VERSION_REGEX.find(raw)?.groupValues?.getOrNull(1) ?: raw
                EngineProbeTarget.FFPROBE -> FFPROBE_VERSION_REGEX.find(raw)?.groupValues?.getOrNull(1) ?: raw
            }
        }

        fun validateProbeResult(result: TermuxExecutionResult, kv: Map<String, String>): String? {
            if (!result.isSuccess) {
                return result.detailedDiagnostic()
            }
            if (result.stdout.isBlank()) {
                return "Termux RUN_COMMAND returned empty output."
            }
            if (result.isStdoutTruncated) {
                return "Termux RUN_COMMAND stdout was truncated (${result.stdout.length}/${result.stdoutOriginalLength} chars)."
            }
            if (kv["PROBE_COMPLETE"] != "1") {
                return "Termux probe output was incomplete or truncated (missing PROBE_COMPLETE marker)."
            }
            return null
        }

        fun classifyProbeFailure(
            result: TermuxExecutionResult,
            validationError: String
        ): Pair<MediaXError, Boolean?> {
            val combined = "${result.stderr}\n${result.internalErrorMessage.orEmpty()}".lowercase()
            val explicitExternalAppsError = result.internalErrorCode == ERR_SECURITY_OR_EXTERNAL_APPS ||
                combined.contains("allow-external-apps") ||
                combined.contains("not allowed to run") ||
                combined.contains("external apps")

            val (type, message, allowExternalConfigured) = when {
                result.internalErrorCode == ERR_TERMUX_NOT_INSTALLED -> Triple(
                    MediaXErrorType.TERMUX_DISCONNECTED,
                    "Termux (${TermuxConstants.TERMUX_PACKAGE}) is not installed.",
                    null
                )
                result.internalErrorCode == ERR_SERVICE_UNAVAILABLE -> Triple(
                    MediaXErrorType.TERMUX_DISCONNECTED,
                    "Termux RunCommandService is missing or disabled.",
                    null
                )
                result.internalErrorCode == ERR_PERMISSION_DENIED -> Triple(
                    MediaXErrorType.RUN_COMMAND_PERMISSION_MISSING,
                    MediaXErrorType.RUN_COMMAND_PERMISSION_MISSING.defaultMessage,
                    null
                )
                explicitExternalAppsError -> Triple(
                    MediaXErrorType.TERMUX_DISCONNECTED,
                    "Termux rejected RUN_COMMAND. Set allow-external-apps=true in ~/.termux/termux.properties and restart Termux.",
                    false
                )
                result.internalErrorCode == ERR_TIMEOUT -> Triple(
                    MediaXErrorType.TERMUX_DISCONNECTED,
                    "Termux RUN_COMMAND timed out. Check battery optimization and allow-external-apps=true in Termux.",
                    null
                )
                result.internalErrorCode == ERR_BACKGROUND_START_BLOCKED -> Triple(
                    MediaXErrorType.TERMUX_DISCONNECTED,
                    "Android blocked background launch of Termux RunCommandService. Tap Health Check now.",
                    null
                )
                else -> Triple(
                    MediaXErrorType.TERMUX_DISCONNECTED,
                    validationError.ifBlank { "Termux execution failed (exitCode=${result.exitCode}, err=${result.internalErrorCode})." },
                    null
                )
            }

            return MediaXError(
                type = type,
                message = message,
                technicalDetails = result.detailedDiagnostic()
            ) to allowExternalConfigured
        }

        fun buildToolStatusFromKv(
            target: EngineProbeTarget,
            kv: Map<String, String>,
            arch: String?,
            now: Long
        ): EngineToolStatus {
            val (displayName, roleLabel) = when (target) {
                EngineProbeTarget.YTDLP -> ExternalEngineType.YTDLP.displayName to "External Download Engine"
                EngineProbeTarget.FFMPEG -> MediaUtilityType.FFMPEG.displayName to "Media Processing Utility"
                EngineProbeTarget.FFPROBE -> MediaUtilityType.FFPROBE.displayName to "Media Inspection Utility"
            }
            val path = kv["${target.keyPrefix}_PATH"]?.takeIf { it.isNotBlank() }
            val rc = kv["${target.keyPrefix}_RC"]?.toIntOrNull()
            val rawVer = kv["${target.keyPrefix}_VER"]?.takeIf { it.isNotBlank() }
            val cleanVer = extractCleanVersion(target, rawVer)

            return when {
                path == null -> EngineToolStatus(
                    name = displayName,
                    roleLabel = roleLabel,
                    state = InstallState.MISSING,
                    version = null,
                    executablePath = null,
                    architecture = arch,
                    lastCheckedMs = now,
                    diagnosticMessage = "${target.binaryName} executable not found in Termux PATH"
                )
                rc != 0 || cleanVer == null -> EngineToolStatus(
                    name = displayName,
                    roleLabel = roleLabel,
                    state = InstallState.ERROR,
                    version = null,
                    executablePath = path,
                    architecture = arch,
                    lastCheckedMs = now,
                    diagnosticMessage = "${target.binaryName} at $path failed health check (exit=${rc ?: -1})"
                )
                else -> EngineToolStatus(
                    name = displayName,
                    roleLabel = roleLabel,
                    state = InstallState.INSTALLED,
                    version = cleanVer,
                    executablePath = path,
                    architecture = arch,
                    lastCheckedMs = now,
                    diagnosticMessage = null
                )
            }
        }

        fun buildConnectionErrorToolStatus(
            target: EngineProbeTarget,
            reason: String,
            now: Long
        ): EngineToolStatus {
            val (displayName, roleLabel) = when (target) {
                EngineProbeTarget.YTDLP -> ExternalEngineType.YTDLP.displayName to "External Download Engine"
                EngineProbeTarget.FFMPEG -> MediaUtilityType.FFMPEG.displayName to "Media Processing Utility"
                EngineProbeTarget.FFPROBE -> MediaUtilityType.FFPROBE.displayName to "Media Inspection Utility"
            }
            return EngineToolStatus(
                name = displayName,
                roleLabel = roleLabel,
                state = InstallState.ERROR,
                version = null,
                executablePath = null,
                architecture = null,
                lastCheckedMs = now,
                diagnosticMessage = reason
            )
        }

        fun evaluateFullProbeResult(
            probeResult: TermuxExecutionResult,
            termuxVersionName: String?,
            now: Long
        ): FullProbeEvaluation {
            val kv = parseKeyValues(probeResult.stdout)
            val validationError = validateProbeResult(probeResult, kv)
            if (validationError != null) {
                val (err, allowExternalConfigured) = classifyProbeFailure(probeResult, validationError)
                val env = TermuxEnvironmentStatus(
                    isTermuxInstalled = true,
                    termuxVersionName = termuxVersionName,
                    isRunCommandServiceAvailable = true,
                    hasRunCommandPermission = true,
                    allowExternalAppsConfigured = allowExternalConfigured,
                    isChecking = false,
                    lastProbeError = err,
                    lastCheckedMs = now
                )
                return FullProbeEvaluation(
                    environment = env,
                    ytDlp = buildConnectionErrorToolStatus(EngineProbeTarget.YTDLP, err.message, now),
                    ffmpeg = buildConnectionErrorToolStatus(EngineProbeTarget.FFMPEG, err.message, now),
                    ffprobe = buildConnectionErrorToolStatus(EngineProbeTarget.FFPROBE, err.message, now)
                )
            }

            val arch = kv["ARCH"]?.takeIf { it.isNotBlank() && it != "unknown" }
            val pythonPath = kv["PYTHON_PATH"]?.takeIf { it.isNotBlank() }
            val hasBs4 = kv["BS4_OK"] == "1"
            val hasRequests = kv["REQUESTS_OK"] == "1"

            val env = TermuxEnvironmentStatus(
                isTermuxInstalled = true,
                termuxVersionName = termuxVersionName,
                isRunCommandServiceAvailable = true,
                hasRunCommandPermission = true,
                allowExternalAppsConfigured = true,
                isChecking = false,
                architecture = arch,
                pythonPath = pythonPath,
                hasBeautifulSoup = hasBs4,
                hasRequests = hasRequests,
                lastProbeError = null,
                lastCheckedMs = now
            )
            return FullProbeEvaluation(
                environment = env,
                ytDlp = buildToolStatusFromKv(EngineProbeTarget.YTDLP, kv, arch, now),
                ffmpeg = buildToolStatusFromKv(EngineProbeTarget.FFMPEG, kv, arch, now),
                ffprobe = buildToolStatusFromKv(EngineProbeTarget.FFPROBE, kv, arch, now)
            )
        }
    }
}
