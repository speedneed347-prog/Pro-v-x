package com.mediax.downloader.runtime

import com.mediax.downloader.domain.MediaXError
import com.mediax.downloader.domain.MediaXErrorType
import com.mediax.downloader.domain.StreamMode
import com.mediax.downloader.domain.TermuxExecutionResult
import com.mediax.downloader.domain.UrlValidationResult
import com.mediax.downloader.termux.IpcEvent
import com.mediax.downloader.termux.TermuxConnectionManager
import com.mediax.downloader.ytdlp.UrlValidator
import com.mediax.downloader.ytdlp.YtDlpProgressParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Executes yt-dlp metadata extraction, media downloads, and FFprobe verification directly
 * using the APK-bundled Native Runtime (libpython3.so, libffmpeg.so, libffprobe.so,
 * optional libqjs.so, and res/raw/ytdlp zipapp) via ProcessBuilder — zero Termux dependency.
 */
class NativeRuntimeMediaEngine(
    private val runtimeManager: RuntimePackageManager
) {
    private val paths: RuntimePaths get() = runtimeManager.paths
    private val processEngine: RuntimeProcessEngine get() = runtimeManager.processEngine

    data class ReadinessIssue(
        val error: MediaXError,
        val missingComponents: List<String>
    )

    suspend fun ensureReady(requireFfmpeg: Boolean): ReadinessIssue? = withContext(Dispatchers.IO) {
        val extractResult = runtimeManager.bundleExtractor.ensureExtracted(force = false)
        if (extractResult.errorMessage != null) {
            paths.appendLog("ERROR", "NATIVE_DL", "Bundle extraction error: ${extractResult.errorMessage}")
        }

        val missing = mutableListOf<String>()
        val pythonExe = runtimeManager.resolveExecutable(RuntimePackageId.PYTHON)
        if (pythonExe == null) missing.add("Python Runtime (libpython3.so)")

        val ytDlpFile = paths.packageFile(RuntimePackageId.YTDLP)
        if (!ytDlpFile.exists() || ytDlpFile.length() == 0L) missing.add("yt-dlp zipapp")

        val ffprobeExe = runtimeManager.resolveExecutable(RuntimePackageId.FFPROBE)
        if (ffprobeExe == null) missing.add("FFprobe (libffprobe.so)")

        val ffmpegExe = runtimeManager.resolveExecutable(RuntimePackageId.FFMPEG)
        if (requireFfmpeg && ffmpegExe == null) missing.add("FFmpeg (libffmpeg.so)")

        if (missing.isEmpty()) {
            if (extractResult.errorMessage != null && !paths.pythonLibDir.exists()) {
                return@withContext ReadinessIssue(
                    error = MediaXError(
                        type = MediaXErrorType.YTDLP_EXECUTION_FAILURE,
                        message = "Native runtime libraries failed to extract: ${extractResult.errorMessage}",
                        recoveryAction = "Open Native Runtime Manager and run Repair Runtime."
                    ),
                    missingComponents = listOf("Runtime libraries")
                )
            }
            return@withContext null
        }

        val summary = "Native Runtime is missing required components: ${missing.joinToString(", ")}."
        val errorType = when {
            missing.any { it.contains("FFmpeg") } -> MediaXErrorType.FFMPEG_UNAVAILABLE
            missing.any { it.contains("FFprobe") } -> MediaXErrorType.FFPROBE_UNAVAILABLE
            else -> MediaXErrorType.YTDLP_EXECUTION_FAILURE
        }
        ReadinessIssue(
            error = MediaXError(
                type = errorType,
                message = summary,
                recoveryAction = "Open Native Runtime Manager to verify/repair bundled binaries, or switch back to Termux."
            ),
            missingComponents = missing
        )
    }

    fun isReadyQuick(requireFfmpeg: Boolean = false): Boolean {
        val pyOk = runtimeManager.resolveExecutable(RuntimePackageId.PYTHON) != null
        val ytOk = paths.packageFile(RuntimePackageId.YTDLP).let { it.exists() && it.length() > 0L }
        val probeOk = runtimeManager.resolveExecutable(RuntimePackageId.FFPROBE) != null
        val ffmpegOk = !requireFfmpeg || runtimeManager.resolveExecutable(RuntimePackageId.FFMPEG) != null
        return pyOk && ytOk && probeOk && ffmpegOk
    }

    suspend fun runMetadataExtraction(
        url: String,
        extraCandidateUrls: List<String> = emptyList()
    ): TermuxConnectionManager.MetadataExtractionOutput = withContext(Dispatchers.IO) {
        val validation = UrlValidator.validate(url)
        if (validation is UrlValidationResult.Invalid) {
            val res = TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = validation.error.message,
                internalErrorCode = TermuxConnectionManager.ERR_INVALID_URL,
                internalErrorMessage = validation.error.message
            )
            return@withContext TermuxConnectionManager.MetadataExtractionOutput(res, null, validation.error.message)
        }
        val safeUrl = (validation as UrlValidationResult.Valid).normalizedUrl

        val readinessIssue = ensureReady(requireFfmpeg = false)
        if (readinessIssue != null) {
            val res = TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = readinessIssue.error.message,
                internalErrorCode = ERR_NATIVE_NOT_READY,
                internalErrorMessage = readinessIssue.error.message
            )
            return@withContext TermuxConnectionManager.MetadataExtractionOutput(res, null, readinessIssue.error.message)
        }

        val pythonExe = paths.bundledLibraryFile(RuntimePackageId.PYTHON)
        val ytDlpFile = paths.packageFile(RuntimePackageId.YTDLP)
        val ffmpegExe = paths.bundledLibraryFile(RuntimePackageId.FFMPEG).takeIf { it.exists() && it.canExecute() }
        val qjsExe = paths.bundledQjsFile.takeIf { it.exists() && it.canExecute() }

        val logs = mutableListOf<String>()
        val candidates = buildList {
            add(safeUrl to null)
            extraCandidateUrls
                .mapNotNull { (UrlValidator.validate(it) as? UrlValidationResult.Valid)?.normalizedUrl }
                .distinct()
                .filter { it != safeUrl }
                .take(15)
                .forEach { cand -> add(cand to safeUrl) }
        }

        var lastResult: TermuxExecutionResult? = null
        for ((index, pair) in candidates.withIndex()) {
            val (targetUrl, referer) = pair
            val args = buildMetadataArgs(
                ytDlpPath = ytDlpFile.absolutePath,
                targetUrl = targetUrl,
                ffmpegPath = ffmpegExe?.absolutePath,
                qjsPath = qjsExe?.absolutePath,
                refererUrl = referer
            )
            val exec = processEngine.execute(
                jobId = "native_scan_${System.currentTimeMillis()}_$index",
                label = if (index == 0) "Native yt-dlp Metadata Scan" else "Native yt-dlp Candidate #$index",
                executablePath = pythonExe.absolutePath,
                args = args,
                workingDir = paths.tempDir,
                timeoutMs = METADATA_TIMEOUT_MS
            )
            val termuxStyle = exec.toTermuxResult()
            lastResult = termuxStyle
            if (exec.stderr.isNotBlank()) {
                logs.add("[candidate=$index $targetUrl] ${exec.stderr.take(4000)}")
            }
            if (exec.isSuccess && exec.stdout.trim().startsWith("{")) {
                paths.appendLog("INFO", "NATIVE_DL", "Metadata extracted for $targetUrl (${exec.durationMs}ms)")
                return@withContext TermuxConnectionManager.MetadataExtractionOutput(
                    executionResult = termuxStyle,
                    metadataJson = exec.stdout.trim(),
                    verboseLog = logs.joinToString("\n").takeIf { it.isNotBlank() }
                )
            }
        }

        val finalRes = lastResult ?: TermuxExecutionResult(
            exitCode = -1,
            stdout = "",
            stderr = "Native yt-dlp returned no metadata.",
            internalErrorCode = ERR_NATIVE_EXEC_FAILED,
            internalErrorMessage = "No metadata extracted"
        )
        val combinedLog = logs.joinToString("\n").ifBlank { finalRes.stderr }.takeIf { it.isNotBlank() }
        paths.appendLog("ERROR", "NATIVE_DL", "Metadata extraction failed for $safeUrl: ${finalRes.stderr.take(300)}")
        TermuxConnectionManager.MetadataExtractionOutput(
            executionResult = if (combinedLog != null && finalRes.stderr.isBlank()) {
                finalRes.copy(stderr = combinedLog, stderrOriginalLength = combinedLog.length)
            } else {
                finalRes
            },
            metadataJson = null,
            verboseLog = combinedLog
        )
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
    ): Triple<TermuxExecutionResult, String?, String?> = withContext(Dispatchers.IO) {
        val validation = UrlValidator.validate(url)
        if (validation is UrlValidationResult.Invalid) {
            val res = TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = validation.error.message,
                internalErrorCode = TermuxConnectionManager.ERR_INVALID_URL,
                internalErrorMessage = validation.error.message
            )
            return@withContext Triple(res, null, validation.error.message)
        }
        val safeUrl = (validation as UrlValidationResult.Valid).normalizedUrl
        val requiresFfmpeg = streamMode == StreamMode.VIDEO_AUDIO.name || streamMode == StreamMode.AUDIO_ONLY.name

        val readinessIssue = ensureReady(requireFfmpeg = requiresFfmpeg)
        if (readinessIssue != null) {
            val res = TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = readinessIssue.error.message,
                internalErrorCode = ERR_NATIVE_NOT_READY,
                internalErrorMessage = readinessIssue.error.message
            )
            return@withContext Triple(res, null, readinessIssue.error.message)
        }

        val pythonExe = paths.bundledLibraryFile(RuntimePackageId.PYTHON)
        val ytDlpFile = paths.packageFile(RuntimePackageId.YTDLP)
        val ffmpegExe = paths.bundledLibraryFile(RuntimePackageId.FFMPEG).takeIf { it.exists() && it.canExecute() }
        val ffprobeExe = paths.bundledLibraryFile(RuntimePackageId.FFPROBE)
        val qjsExe = paths.bundledQjsFile.takeIf { it.exists() && it.canExecute() }

        if (streamMode == StreamMode.AUDIO_ONLY.name && targetExtension.equals("mp3", ignoreCase = true) && ffmpegExe != null) {
            val encProbe = processEngine.execute(
                jobId = "enc_check_$taskId",
                label = "Check MP3 Encoder",
                executablePath = ffmpegExe.absolutePath,
                args = RuntimeProcessEngine.buildEncodersArgs(),
                timeoutMs = 10_000L
            )
            if (encProbe.isSuccess && !encProbe.stdout.contains("libmp3lame")) {
                val msg = "Bundled LGPL FFmpeg does not include libmp3lame for MP3 encoding. Select M4A (AAC) or switch to Termux mode for MP3."
                return@withContext Triple(
                    TermuxExecutionResult(
                        exitCode = -1,
                        stdout = "",
                        stderr = msg,
                        internalErrorCode = ERR_NATIVE_NOT_READY,
                        internalErrorMessage = msg
                    ),
                    null,
                    msg
                )
            }
        }

        val safeReferer = refererUrl
            ?.let { (UrlValidator.validate(it) as? UrlValidationResult.Valid)?.normalizedUrl }

        val stageDir = File(paths.tempDir, "dl_$taskId").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val outTemplate = File(stageDir, "media.%(ext)s").absolutePath
        val args = buildDownloadArgs(
            ytDlpPath = ytDlpFile.absolutePath,
            targetUrl = safeUrl,
            formatSelector = formatSelector,
            targetExtension = targetExtension,
            streamMode = streamMode,
            outputTemplate = outTemplate,
            ffmpegPath = ffmpegExe?.absolutePath,
            qjsPath = qjsExe?.absolutePath,
            refererUrl = safeReferer
        )

        val currentStageRef = java.util.concurrent.atomic.AtomicReference(
            if (streamMode == StreamMode.AUDIO_ONLY.name) "AUDIO_DOWNLOAD" else "VIDEO_DOWNLOAD"
        )
        val eventChannel = Channel<IpcEvent>(capacity = Channel.UNLIMITED)

        fun handleOutputLine(line: String) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return
            val prog = YtDlpProgressParser.parseLine(trimmed)
            val stageNow = currentStageRef.get()
            when {
                prog != null -> {
                    eventChannel.trySend(
                        IpcEvent(
                            stage = stageNow,
                            status = "RUNNING",
                            progressPercent = prog.percent,
                            speedText = prog.speedText,
                            etaText = prog.etaText,
                            message = "Downloading (${String.format("%.1f", prog.percent)}%)",
                            rawLine = trimmed
                        )
                    )
                }
                YtDlpProgressParser.isFfmpegMergeLine(trimmed) -> {
                    eventChannel.trySend(
                        IpcEvent(
                            stage = stageNow,
                            status = "COMPLETED",
                            progressPercent = 100f,
                            speedText = null,
                            etaText = null,
                            message = "Download stream complete",
                            rawLine = trimmed
                        )
                    )
                    currentStageRef.set("FFMPEG_PROCESSING")
                    eventChannel.trySend(
                        IpcEvent(
                            stage = "FFMPEG_PROCESSING",
                            status = "RUNNING",
                            progressPercent = null,
                            speedText = null,
                            etaText = null,
                            message = "Processing media with bundled FFmpeg",
                            rawLine = trimmed
                        )
                    )
                }
                trimmed.contains("[download] Destination:", ignoreCase = true) -> {
                    eventChannel.trySend(
                        IpcEvent(
                            stage = stageNow,
                            status = "RUNNING",
                            progressPercent = null,
                            speedText = null,
                            etaText = null,
                            message = "Receiving media stream",
                            rawLine = trimmed
                        )
                    )
                }
            }
        }

        try {
            val exec = coroutineScope {
                val consumer = launch {
                    for (ev in eventChannel) {
                        runCatching { onProgressEvent(ev) }
                    }
                }
                onProgressEvent(
                    IpcEvent(
                        stage = currentStageRef.get(),
                        status = "RUNNING",
                        progressPercent = null,
                        speedText = null,
                        etaText = null,
                        message = "Starting Native Runtime yt-dlp download"
                    )
                )
                val result = processEngine.execute(
                    jobId = downloadJobId(taskId),
                    label = "Native yt-dlp Download ($taskId)",
                    executablePath = pythonExe.absolutePath,
                    args = args,
                    workingDir = stageDir,
                    timeoutMs = DOWNLOAD_TIMEOUT_MS,
                    onStdoutLine = ::handleOutputLine,
                    onStderrLine = ::handleOutputLine
                )
                eventChannel.close()
                consumer.join()
                result
            }

            if (!exec.isSuccess) {
                onProgressEvent(
                    IpcEvent(
                        stage = currentStageRef.get(),
                        status = "FAILED",
                        progressPercent = null,
                        speedText = null,
                        etaText = null,
                        message = "Native yt-dlp download failed"
                    )
                )
                val combinedErr = listOfNotNull(
                    exec.stderr.takeIf { it.isNotBlank() },
                    exec.errorMessage?.takeIf { it.isNotBlank() && !exec.stderr.contains(it) },
                    exec.stdout.takeIf { it.isNotBlank() && exec.stderr.isBlank() }?.takeLast(4000)
                ).joinToString("\n")
                return@withContext Triple(
                    exec.toTermuxResult().copy(stderr = combinedErr, stderrOriginalLength = combinedErr.length),
                    null,
                    null
                )
            }

            onProgressEvent(
                IpcEvent(
                    stage = currentStageRef.get(),
                    status = "COMPLETED",
                    progressPercent = 100f,
                    speedText = null,
                    etaText = null,
                    message = "Processing complete"
                )
            )

            val outputFile = stageDir.listFiles()
                ?.filter { f ->
                    f.isFile &&
                        f.name.startsWith("media.") &&
                        !f.name.endsWith(".part", ignoreCase = true) &&
                        !f.name.endsWith(".ytdl", ignoreCase = true)
                }
                ?.maxByOrNull { it.lastModified() }

            if (outputFile == null || outputFile.length() == 0L) {
                val msg = "Output media file missing after Native Runtime yt-dlp execution."
                return@withContext Triple(
                    TermuxExecutionResult(
                        exitCode = 42,
                        stdout = exec.stdout,
                        stderr = msg,
                        internalErrorCode = ERR_NATIVE_OUTPUT_MISSING,
                        internalErrorMessage = msg
                    ),
                    null,
                    msg
                )
            }

            onProgressEvent(
                IpcEvent(
                    stage = "FFPROBE_VERIFICATION",
                    status = "RUNNING",
                    progressPercent = null,
                    speedText = null,
                    etaText = null,
                    message = "Verifying media file with bundled FFprobe"
                )
            )
            val probeExec = processEngine.execute(
                jobId = probeJobId(taskId),
                label = "Native FFprobe Verify ($taskId)",
                executablePath = ffprobeExe.absolutePath,
                args = RuntimeProcessEngine.buildFfprobeInspectArgs(outputFile.absolutePath),
                workingDir = stageDir,
                timeoutMs = FFPROBE_TIMEOUT_MS
            )
            if (!probeExec.isSuccess || probeExec.stdout.isBlank()) {
                onProgressEvent(
                    IpcEvent(
                        stage = "FFPROBE_VERIFICATION",
                        status = "FAILED",
                        progressPercent = null,
                        speedText = null,
                        etaText = null,
                        message = "Bundled FFprobe verification failed"
                    )
                )
                val probeErr = probeExec.stderr.ifBlank { probeExec.errorMessage ?: "FFprobe returned empty output." }
                return@withContext Triple(
                    probeExec.toTermuxResult().copy(stderr = probeErr, stderrOriginalLength = probeErr.length),
                    null,
                    probeErr
                )
            }
            onProgressEvent(
                IpcEvent(
                    stage = "FFPROBE_VERIFICATION",
                    status = "COMPLETED",
                    progressPercent = 100f,
                    speedText = null,
                    etaText = null,
                    message = "FFprobe verification passed"
                )
            )

            onProgressEvent(
                IpcEvent(
                    stage = "FILE_STORAGE",
                    status = "RUNNING",
                    progressPercent = null,
                    speedText = null,
                    etaText = null,
                    message = "Saving to MediaX private storage"
                )
            )
            val moveResult = moveFileToDestination(outputFile, destinationFile)
            if (moveResult.isFailure) {
                val moveErr = moveResult.exceptionOrNull()?.message ?: "Failed to save media file."
                return@withContext Triple(
                    exec.toTermuxResult(),
                    probeExec.stdout,
                    moveErr
                )
            }
            onProgressEvent(
                IpcEvent(
                    stage = "FILE_STORAGE",
                    status = "COMPLETED",
                    progressPercent = 100f,
                    speedText = null,
                    etaText = null,
                    message = "Saved to MediaX private storage"
                )
            )

            Triple(exec.toTermuxResult(), probeExec.stdout.trim(), null)
        } finally {
            eventChannel.close()
            stageDir.deleteRecursively()
        }
    }

    fun cancelTask(taskId: String) {
        processEngine.cancel(downloadJobId(taskId))
        processEngine.cancel(probeJobId(taskId))
    }

    private fun moveFileToDestination(source: File, destination: File): Result<Unit> = runCatching {
        destination.parentFile?.mkdirs()
        if (destination.exists()) destination.delete()
        if (!source.renameTo(destination)) {
            source.inputStream().use { input ->
                destination.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            }
        }
    }

    private fun ProcessExecutionResult.toTermuxResult(): TermuxExecutionResult {
        val code = when {
            isSuccess -> 0
            exitCode != -1 -> exitCode
            else -> -1
        }
        return TermuxExecutionResult(
            exitCode = code,
            stdout = stdout,
            stderr = stderr.ifBlank { errorMessage.orEmpty() },
            internalErrorCode = if (isSuccess) 0 else ERR_NATIVE_EXEC_FAILED,
            internalErrorMessage = if (isSuccess) null else (errorMessage ?: status.name)
        )
    }

    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        const val ERR_NATIVE_NOT_READY = -20
        const val ERR_NATIVE_EXEC_FAILED = -21
        const val ERR_NATIVE_OUTPUT_MISSING = -22

        private const val METADATA_TIMEOUT_MS = 90_000L
        private const val DOWNLOAD_TIMEOUT_MS = 30 * 60 * 1000L
        private const val FFPROBE_TIMEOUT_MS = 30_000L

        fun downloadJobId(taskId: String): String = "dl_$taskId"
        fun probeJobId(taskId: String): String = "probe_$taskId"

        fun buildMetadataArgs(
            ytDlpPath: String,
            targetUrl: String,
            ffmpegPath: String? = null,
            qjsPath: String? = null,
            refererUrl: String? = null
        ): List<String> = buildList {
            add(ytDlpPath)
            add("--no-warnings")
            add("--dump-single-json")
            add("--no-check-formats")
            add("--yes-playlist")
            add("--user-agent")
            add(DEFAULT_USER_AGENT)
            if (!ffmpegPath.isNullOrBlank()) {
                add("--ffmpeg-location")
                add(ffmpegPath)
            }
            if (!qjsPath.isNullOrBlank()) {
                add("--js-runtimes")
                add("quickjs:$qjsPath")
            }
            if (!refererUrl.isNullOrBlank()) {
                add("--referer")
                add(refererUrl)
            }
            add("--")
            add(targetUrl)
        }

        fun buildDownloadArgs(
            ytDlpPath: String,
            targetUrl: String,
            formatSelector: String,
            targetExtension: String,
            streamMode: String,
            outputTemplate: String,
            ffmpegPath: String? = null,
            qjsPath: String? = null,
            refererUrl: String? = null
        ): List<String> = buildList {
            add(ytDlpPath)
            add("--newline")
            add("--progress")
            add("--continue")
            add("--no-warnings")
            add("--user-agent")
            add(DEFAULT_USER_AGENT)
            if (!ffmpegPath.isNullOrBlank()) {
                add("--ffmpeg-location")
                add(ffmpegPath)
            }
            if (!qjsPath.isNullOrBlank()) {
                add("--js-runtimes")
                add("quickjs:$qjsPath")
            }
            if (!refererUrl.isNullOrBlank()) {
                add("--referer")
                add(refererUrl)
            }
            if (formatSelector.isNotBlank()) {
                add("-f")
                add(formatSelector)
            }
            if (streamMode == StreamMode.AUDIO_ONLY.name) {
                add("-x")
                if (targetExtension.isNotBlank()) {
                    add("--audio-format")
                    add(targetExtension)
                }
            } else if (targetExtension.isNotBlank()) {
                add("--merge-output-format")
                add(targetExtension)
            }
            add("-o")
            add(outputTemplate)
            add("--")
            add(targetUrl)
        }
    }
}
