package com.mediax.downloader.runtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class RuntimeProcessEngine(private val paths: RuntimePaths) {

    private val activeProcesses = ConcurrentHashMap<String, Process>()

    private val _runningJobs = MutableStateFlow<Map<String, ActiveProcessInfo>>(emptyMap())
    val runningJobs: StateFlow<Map<String, ActiveProcessInfo>> = _runningJobs.asStateFlow()

    /**
     * Executes a native binary safely using ProcessBuilder with argument arrays only
     * (never passing user strings through /system/bin/sh). Enforces duplicate-job guard,
     * cancellation, timeout, bounded output capture, and honest SELinux W^X detection.
     */
    suspend fun execute(
        jobId: String,
        label: String,
        executablePath: String,
        args: List<String> = emptyList(),
        workingDir: File? = null,
        extraEnv: Map<String, String> = emptyMap(),
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        onStdoutLine: ((String) -> Unit)? = null,
        onStderrLine: ((String) -> Unit)? = null
    ): ProcessExecutionResult = withContext(Dispatchers.IO) {
        val cmdList = listOf(executablePath) + args
        val preview = cmdList.joinToString(" ").take(240)
        val startMs = System.currentTimeMillis()

        if (activeProcesses.containsKey(jobId)) {
            return@withContext ProcessExecutionResult(
                jobId = jobId,
                status = ProcessExecutionStatus.DUPLICATE_REJECTED,
                commandPreview = preview,
                errorMessage = "Process '$jobId' is already running."
            )
        }

        val execFile = File(executablePath)
        if (!execFile.exists() || !execFile.isFile) {
            return@withContext ProcessExecutionResult(
                jobId = jobId,
                status = ProcessExecutionStatus.FAILED,
                commandPreview = preview,
                errorMessage = "Executable not found: $executablePath"
            )
        }

        var process: Process? = null
        try {
            val pb = ProcessBuilder(cmdList)
            if (workingDir != null && workingDir.exists()) {
                pb.directory(workingDir)
            }
            val env = pb.environment()
            val isPython = execFile.name.contains("python", ignoreCase = true)
            val orderedLibDirs = buildList {
                if (isPython) {
                    if (paths.pythonLibDir.exists()) add(paths.pythonLibDir.absolutePath)
                    if (paths.ffmpegLibDir.exists()) add(paths.ffmpegLibDir.absolutePath)
                } else {
                    if (paths.ffmpegLibDir.exists()) add(paths.ffmpegLibDir.absolutePath)
                    if (paths.pythonLibDir.exists()) add(paths.pythonLibDir.absolutePath)
                }
                if (paths.nativeLibraryDirPath.isNotBlank()) add(paths.nativeLibraryDirPath)
                if (paths.libDir.exists()) add(paths.libDir.absolutePath)
            }.distinct()
            if (orderedLibDirs.isNotEmpty()) {
                env["LD_LIBRARY_PATH"] = (orderedLibDirs + listOfNotNull(env["LD_LIBRARY_PATH"]))
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(":")
            }
            if (paths.nativeLibraryDirPath.isNotBlank()) {
                env["PATH"] = listOfNotNull(paths.nativeLibraryDirPath, env["PATH"])
                    .filter { it.isNotBlank() }
                    .joinToString(":")
            }
            env["HOME"] = paths.rootDir.absolutePath
            env["TMPDIR"] = paths.tempDir.absolutePath
            if (isPython) {
                env["PYTHONDONTWRITEBYTECODE"] = "1"
                if (paths.pythonUsrDir.exists() && paths.pythonUsrDir.isDirectory) {
                    env.putIfAbsent("PYTHONHOME", paths.pythonUsrDir.absolutePath)
                }
            }
            val certFile = listOf(paths.bundledCertFile, paths.caCertFile)
                .firstOrNull { it.exists() && it.length() > 0L }
            if (certFile != null) {
                env.putIfAbsent("SSL_CERT_FILE", certFile.absolutePath)
                env.putIfAbsent("REQUESTS_CA_BUNDLE", certFile.absolutePath)
            }
            env.putAll(extraEnv)

            process = pb.start()
            val existing = activeProcesses.putIfAbsent(jobId, process)
            if (existing != null) {
                process.destroyForcibly()
                return@withContext ProcessExecutionResult(
                    jobId = jobId,
                    status = ProcessExecutionStatus.DUPLICATE_REJECTED,
                    commandPreview = preview,
                    errorMessage = "Duplicate process rejected for '$jobId'."
                )
            }

            _runningJobs.update {
                it + (jobId to ActiveProcessInfo(jobId = jobId, label = label, startedAtMs = startMs))
            }
            paths.appendLog("INFO", "PROC", "Started [$jobId]: $preview")

            val result = withTimeoutOrNull(timeoutMs) {
                coroutineScope {
                    val outDeferred = async {
                        readBoundedStream(process.inputStream) { line ->
                            updateLastLine(jobId, line)
                            onStdoutLine?.invoke(line)
                        }
                    }
                    val errDeferred = async {
                        readBoundedStream(process.errorStream) { line ->
                            updateLastLine(jobId, line)
                            onStderrLine?.invoke(line)
                        }
                    }
                    val exitCode = process.waitFor()
                    val stdout = outDeferred.await()
                    val stderr = errDeferred.await()
                    Triple(exitCode, stdout, stderr)
                }
            }

            val elapsed = System.currentTimeMillis() - startMs
            if (result == null) {
                terminateProcess(process)
                paths.appendLog("WARN", "PROC", "Timed out [$jobId] after ${elapsed}ms")
                return@withContext ProcessExecutionResult(
                    jobId = jobId,
                    status = ProcessExecutionStatus.TIMED_OUT,
                    durationMs = elapsed,
                    commandPreview = preview,
                    errorMessage = "Process exceeded timeout (${timeoutMs}ms)."
                )
            }

            val (exitCode, stdout, stderr) = result
            val status = if (exitCode == 0) ProcessExecutionStatus.COMPLETED else ProcessExecutionStatus.FAILED
            paths.appendLog(
                if (exitCode == 0) "INFO" else "ERROR",
                "PROC",
                "Finished [$jobId] exit=$exitCode (${elapsed}ms)"
            )
            ProcessExecutionResult(
                jobId = jobId,
                status = status,
                exitCode = exitCode,
                stdout = stdout,
                stderr = stderr,
                durationMs = elapsed,
                commandPreview = preview,
                errorMessage = if (exitCode != 0) stderr.lineSequence().lastOrNull { it.isNotBlank() } else null
            )
        } catch (e: IOException) {
            val msg = e.message.orEmpty()
            val isOsBlocked = msg.contains("Permission denied", ignoreCase = true) ||
                msg.contains("error=13", ignoreCase = true) ||
                msg.contains("EACCES", ignoreCase = true)
            paths.appendLog("ERROR", "PROC", "IOException [$jobId]: $msg")
            ProcessExecutionResult(
                jobId = jobId,
                status = if (isOsBlocked) ProcessExecutionStatus.BLOCKED_BY_OS_POLICY else ProcessExecutionStatus.FAILED,
                durationMs = System.currentTimeMillis() - startMs,
                commandPreview = preview,
                errorMessage = if (isOsBlocked) {
                    "Android SELinux W^X blocked executing '$executablePath' from writable app storage (EACCES). Bundle native binaries under jniLibs/<abi>/lib*.so or use Termux."
                } else {
                    msg.ifBlank { "Process execution failed." }
                }
            )
        } catch (e: SecurityException) {
            paths.appendLog("ERROR", "PROC", "SecurityException [$jobId]: ${e.message}")
            ProcessExecutionResult(
                jobId = jobId,
                status = ProcessExecutionStatus.BLOCKED_BY_OS_POLICY,
                durationMs = System.currentTimeMillis() - startMs,
                commandPreview = preview,
                errorMessage = e.message ?: "Blocked by Android security policy."
            )
        } catch (_: kotlinx.coroutines.CancellationException) {
            process?.let { terminateProcess(it) }
            paths.appendLog("WARN", "PROC", "Cancelled [$jobId]")
            ProcessExecutionResult(
                jobId = jobId,
                status = ProcessExecutionStatus.CANCELLED,
                durationMs = System.currentTimeMillis() - startMs,
                commandPreview = preview,
                errorMessage = "Cancelled by user."
            )
        } finally {
            activeProcesses.remove(jobId)
            _runningJobs.update { it - jobId }
        }
    }

    fun cancel(jobId: String): Boolean {
        val process = activeProcesses.remove(jobId) ?: return false
        terminateProcess(process)
        _runningJobs.update { it - jobId }
        paths.appendLog("WARN", "PROC", "Force-cancelled [$jobId]")
        return true
    }

    fun cancelAll() {
        val keys = activeProcesses.keys.toList()
        keys.forEach { cancel(it) }
    }

    private fun updateLastLine(jobId: String, line: String) {
        if (line.isBlank()) return
        _runningJobs.update { current ->
            val info = current[jobId] ?: return@update current
            current + (jobId to info.copy(lastOutputLine = line.take(140)))
        }
    }

    private fun terminateProcess(process: Process) {
        runCatching {
            process.destroy()
            if (!process.waitFor(500L, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
            }
        }
    }

    private fun readBoundedStream(
        stream: InputStream,
        onLine: (String) -> Unit
    ): String {
        val sb = StringBuilder()
        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                onLine(line)
                if (sb.length < MAX_CAPTURED_CHARS) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(line.take(MAX_CAPTURED_CHARS - sb.length))
                }
            }
        }
        return sb.toString()
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 120_000L
        private const val MAX_CAPTURED_CHARS = 128 * 1024

        /**
         * Builds argument arrays for common FFmpeg operations (zero shell string concatenation).
         */
        fun buildAudioExtractArgs(inputPath: String, outputPath: String, codec: String = "aac"): List<String> =
            listOf("-y", "-i", inputPath, "-vn", "-c:a", codec, outputPath)

        fun buildMergeArgs(videoPath: String, audioPath: String, outputPath: String): List<String> =
            listOf("-y", "-i", videoPath, "-i", audioPath, "-c", "copy", outputPath)

        fun buildConvertArgs(inputPath: String, outputPath: String): List<String> =
            listOf("-y", "-i", inputPath, "-movflags", "+faststart", outputPath)

        fun buildCompressArgs(inputPath: String, outputPath: String, crf: Int = 28): List<String> =
            listOf("-y", "-i", inputPath, "-vcodec", "libx264", "-crf", crf.coerceIn(18, 40).toString(), "-preset", "veryfast", "-c:a", "aac", outputPath)

        fun buildFfprobeInspectArgs(inputPath: String): List<String> =
            listOf("-v", "error", "-print_format", "json", "-show_format", "-show_streams", inputPath)

        fun buildYtDlpVersionArgs(ytDlpZipappPath: String): List<String> =
            listOf(ytDlpZipappPath, "--version")

        fun buildYtDlpExtractArgs(ytDlpZipappPath: String, targetUrl: String): List<String> =
            listOf(ytDlpZipappPath, "--no-warnings", "--dump-single-json", "--skip-download", targetUrl)

        private val FFMPEG_TIME_REGEX = Regex("""time=(\d{2}):(\d{2}):(\d{2})\.(\d{1,3})""")

        fun parseFfmpegProgressTimeMs(line: String): Long? {
            val match = FFMPEG_TIME_REGEX.find(line) ?: return null
            val h = match.groupValues[1].toLongOrNull() ?: 0L
            val m = match.groupValues[2].toLongOrNull() ?: 0L
            val s = match.groupValues[3].toLongOrNull() ?: 0L
            val fracRaw = match.groupValues[4]
            val ms = when (fracRaw.length) {
                1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                else -> fracRaw.take(3).toLongOrNull() ?: 0L
            }
            return ((h * 3600L) + (m * 60L) + s) * 1000L + ms
        }
    }
}
