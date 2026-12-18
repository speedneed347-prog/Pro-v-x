package com.mediax.downloader.termux

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.mediax.downloader.domain.CommandLogEntry
import com.mediax.downloader.domain.EngineToolStatus
import com.mediax.downloader.domain.ExternalEngineType
import com.mediax.downloader.domain.InstallState
import com.mediax.downloader.domain.MediaUtilityType
import com.mediax.downloader.domain.MediaXError
import com.mediax.downloader.domain.MediaXErrorType
import com.mediax.downloader.domain.TermuxEnvironmentStatus
import com.mediax.downloader.domain.TermuxExecutionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

    fun isTermuxInstalled(): Boolean {
        return getTermuxVersionName() != null
    }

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
                internalErrorCode = -10,
                internalErrorMessage = "Termux not installed"
            )
            appendLog(commandTitle, res)
            return@withContext res
        }
        if (!hasRunCommandPermission()) {
            val res = TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = "Missing ${TermuxConstants.PERMISSION_RUN_COMMAND} permission.",
                internalErrorCode = -11,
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
                internalErrorCode = -12,
                internalErrorMessage = "allow-external-apps disabled"
            )
            appendLog(commandTitle, res)
            return@withContext res
        } catch (e: Exception) {
            TermuxResultBus.cancel(executionId, e.message ?: "Failed to start Termux service")
            val res = TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = e.message ?: "Failed to invoke Termux RunCommandService.",
                internalErrorCode = -13,
                internalErrorMessage = e.message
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
                stderr = "Command timed out after ${timeoutMs / 1000}s. Ensure Termux is not battery-restricted and allow-external-apps=true is enabled.",
                internalErrorCode = -14,
                internalErrorMessage = "Timeout"
            )
        }

        appendLog(commandTitle, result)
        result
    }

    suspend fun refreshEnvironmentAndHealth(): TermuxEnvironmentStatus {
        val installed = isTermuxInstalled()
        val versionName = getTermuxVersionName()
        val hasPermission = hasRunCommandPermission()

        if (!installed) {
            val err = MediaXError(MediaXErrorType.TERMUX_DISCONNECTED)
            val status = TermuxEnvironmentStatus(
                isTermuxInstalled = false,
                hasRunCommandPermission = hasPermission,
                lastProbeError = err,
                lastCheckedMs = System.currentTimeMillis()
            )
            _termuxStatus.value = status
            markToolsMissing("Termux is not installed")
            return status
        }

        if (!hasPermission) {
            val err = MediaXError(MediaXErrorType.RUN_COMMAND_PERMISSION_MISSING)
            val status = TermuxEnvironmentStatus(
                isTermuxInstalled = true,
                termuxVersionName = versionName,
                hasRunCommandPermission = false,
                lastProbeError = err,
                lastCheckedMs = System.currentTimeMillis()
            )
            _termuxStatus.value = status
            markToolsMissing("RUN_COMMAND permission missing")
            return status
        }

        _ytDlpStatus.update { it.copy(state = InstallState.CHECKING) }
        _ffmpegStatus.update { it.copy(state = InstallState.CHECKING) }
        _ffprobeStatus.update { it.copy(state = InstallState.CHECKING) }

        val probeResult = executeCommand(
            commandTitle = "Environment Health Check",
            executablePath = TermuxConstants.TERMUX_SH_PATH,
            arguments = arrayOf("-c", TermuxScripts.PROBE_ENVIRONMENT_SH),
            background = true,
            timeoutMs = 15_000L
        )

        val now = System.currentTimeMillis()
        if (!probeResult.isSuccess) {
            val combined = "${probeResult.stderr}\n${probeResult.internalErrorMessage.orEmpty()}".lowercase()
            val allowExternalFalse = combined.contains("allow-external-apps") ||
                combined.contains("not allowed") ||
                probeResult.internalErrorCode == -12 ||
                probeResult.internalErrorCode == -14
            val err = MediaXError(
                type = MediaXErrorType.TERMUX_DISCONNECTED,
                message = if (allowExternalFalse) {
                    "Termux rejected RUN_COMMAND. Set allow-external-apps=true in ~/.termux/termux.properties and restart Termux."
                } else {
                    probeResult.stderr.ifBlank { "Termux health check failed." }
                },
                technicalDetails = probeResult.stderr
            )
            val status = TermuxEnvironmentStatus(
                isTermuxInstalled = true,
                termuxVersionName = versionName,
                hasRunCommandPermission = true,
                allowExternalAppsConfigured = !allowExternalFalse,
                lastProbeError = err,
                lastCheckedMs = now
            )
            _termuxStatus.value = status
            markToolsMissing("Termux probe failed")
            return status
        }

        val kv = parseKeyValues(probeResult.stdout)
        val arch = kv["ARCH"]?.takeIf { it.isNotBlank() }
        val pythonPath = kv["PYTHON_PATH"]?.takeIf { it.isNotBlank() }
        val ytdlpPath = kv["YTDLP_PATH"]?.takeIf { it.isNotBlank() }
        val ytdlpVer = kv["YTDLP_VER"]?.takeIf { it.isNotBlank() }
        val ffmpegPath = kv["FFMPEG_PATH"]?.takeIf { it.isNotBlank() }
        val ffmpegVer = kv["FFMPEG_VER"]?.takeIf { it.isNotBlank() }
        val ffprobePath = kv["FFPROBE_PATH"]?.takeIf { it.isNotBlank() }
        val ffprobeVer = kv["FFPROBE_VER"]?.takeIf { it.isNotBlank() }

        _ytDlpStatus.value = EngineToolStatus(
            name = ExternalEngineType.YTDLP.displayName,
            roleLabel = "External Download Engine",
            state = if (ytdlpPath != null && ytdlpVer != null) InstallState.INSTALLED else InstallState.MISSING,
            version = ytdlpVer,
            executablePath = ytdlpPath,
            architecture = arch,
            lastCheckedMs = now,
            diagnosticMessage = if (ytdlpPath == null) "yt-dlp executable not found in Termux PATH" else null
        )

        _ffmpegStatus.value = EngineToolStatus(
            name = MediaUtilityType.FFMPEG.displayName,
            roleLabel = "Media Processing Utility",
            state = if (ffmpegPath != null && ffmpegVer != null) InstallState.INSTALLED else InstallState.MISSING,
            version = ffmpegVer,
            executablePath = ffmpegPath,
            architecture = arch,
            lastCheckedMs = now,
            diagnosticMessage = if (ffmpegPath == null) "ffmpeg executable not found in Termux PATH" else null
        )

        _ffprobeStatus.value = EngineToolStatus(
            name = MediaUtilityType.FFPROBE.displayName,
            roleLabel = "Media Inspection Utility",
            state = if (ffprobePath != null && ffprobeVer != null) InstallState.INSTALLED else InstallState.MISSING,
            version = ffprobeVer,
            executablePath = ffprobePath,
            architecture = arch,
            lastCheckedMs = now,
            diagnosticMessage = if (ffprobePath == null) "ffprobe executable not found in Termux PATH" else null
        )

        val status = TermuxEnvironmentStatus(
            isTermuxInstalled = true,
            termuxVersionName = versionName,
            hasRunCommandPermission = true,
            allowExternalAppsConfigured = true,
            architecture = arch,
            pythonPath = pythonPath,
            lastProbeError = null,
            lastCheckedMs = now
        )
        _termuxStatus.value = status
        return status
    }

    suspend fun runMetadataExtraction(url: String): Pair<TermuxExecutionResult, String?> {
        if (!_termuxStatus.value.isConnected || !_ytDlpStatus.value.isReady) {
            refreshEnvironmentAndHealth()
        }
        val python = _termuxStatus.value.pythonPath ?: "${TermuxConstants.TERMUX_PREFIX_BIN}/python3"
        val ytdlp = _ytDlpStatus.value.executablePath ?: "${TermuxConstants.TERMUX_PREFIX_BIN}/yt-dlp"

        LocalIpcServer().use { ipc ->
            ipc.start(scope)
            val result = executeCommand(
                commandTitle = "yt-dlp Metadata Extraction",
                executablePath = python,
                arguments = arrayOf(
                    "-c",
                    TermuxScripts.EXTRACT_METADATA_PY,
                    ipc.port.toString(),
                    ipc.token,
                    ytdlp,
                    url
                ),
                background = true,
                timeoutMs = 90_000L
            )
            return result to ipc.metadataJson
        }
    }

    suspend fun runDownloadPipeline(
        taskId: String,
        url: String,
        formatSelector: String,
        targetExtension: String,
        streamMode: String,
        destinationFile: File,
        onProgressEvent: suspend (IpcEvent) -> Unit
    ): Triple<TermuxExecutionResult, String?, String?> {
        if (!_termuxStatus.value.isConnected || !_ytDlpStatus.value.isReady) {
            refreshEnvironmentAndHealth()
        }
        val python = _termuxStatus.value.pythonPath ?: "${TermuxConstants.TERMUX_PREFIX_BIN}/python3"
        val ytdlp = _ytDlpStatus.value.executablePath ?: "${TermuxConstants.TERMUX_PREFIX_BIN}/yt-dlp"
        val ffmpeg = _ffmpegStatus.value.executablePath ?: ""
        val ffprobe = _ffprobeStatus.value.executablePath ?: ""

        LocalIpcServer(
            destinationFile = destinationFile,
            onEvent = onProgressEvent
        ).use { ipc ->
            ipc.start(scope)
            val result = executeCommand(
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
                    url,
                    formatSelector,
                    targetExtension,
                    streamMode
                ),
                background = true,
                timeoutMs = 30 * 60 * 1000L
            )
            return Triple(result, ipc.ffprobeJson, ipc.uploadError)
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

    private fun markToolsMissing(reason: String) {
        val now = System.currentTimeMillis()
        _ytDlpStatus.update {
            it.copy(state = InstallState.MISSING, version = null, executablePath = null, diagnosticMessage = reason, lastCheckedMs = now)
        }
        _ffmpegStatus.update {
            it.copy(state = InstallState.MISSING, version = null, executablePath = null, diagnosticMessage = reason, lastCheckedMs = now)
        }
        _ffprobeStatus.update {
            it.copy(state = InstallState.MISSING, version = null, executablePath = null, diagnosticMessage = reason, lastCheckedMs = now)
        }
    }

    private fun appendLog(title: String, result: TermuxExecutionResult) {
        val entry = CommandLogEntry(
            commandTitle = title,
            stdout = result.stdout.take(4000),
            stderr = result.stderr.take(4000),
            exitCode = result.exitCode
        )
        _logs.update { current -> (listOf(entry) + current).take(50) }
    }

    companion object {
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
    }
}
