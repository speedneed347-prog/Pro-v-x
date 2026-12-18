package com.mediax.downloader.termux

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mediax.downloader.domain.TermuxExecutionResult
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

object TermuxResultBus {
    private val pendingResults = ConcurrentHashMap<String, CompletableDeferred<TermuxExecutionResult>>()

    fun register(executionId: String): CompletableDeferred<TermuxExecutionResult> {
        val deferred = CompletableDeferred<TermuxExecutionResult>()
        pendingResults[executionId] = deferred
        return deferred
    }

    fun complete(executionId: String, result: TermuxExecutionResult) {
        pendingResults.remove(executionId)?.complete(result)
    }

    fun cancel(executionId: String, reason: String) {
        pendingResults.remove(executionId)?.complete(
            TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = reason,
                internalErrorCode = -19,
                internalErrorMessage = reason
            )
        )
    }
}

class TermuxCommandResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val executionId = intent.getStringExtra(TermuxConstants.EXTRA_EXECUTION_ID) ?: return
        val result = extractResult(intent)
        TermuxResultBus.complete(executionId, result)
    }

    companion object {
        fun extractResult(intent: Intent): TermuxExecutionResult {
            val resultBundle = intent.getBundleExtra(TermuxConstants.RESULT_BUNDLE)
                ?: return TermuxExecutionResult(
                    exitCode = -1,
                    stdout = "",
                    stderr = "No result bundle returned from Termux RUN_COMMAND.",
                    internalErrorCode = -2,
                    internalErrorMessage = "Missing result bundle"
                )

            val hasExitCode = resultBundle.containsKey(TermuxConstants.RESULT_EXIT_CODE)
            val exitCode = if (hasExitCode) {
                resultBundle.getInt(TermuxConstants.RESULT_EXIT_CODE, -1)
            } else {
                -1
            }
            val stdout = resultBundle.getString(TermuxConstants.RESULT_STDOUT).orEmpty()
            val stderr = resultBundle.getString(TermuxConstants.RESULT_STDERR).orEmpty()
            val stdoutOrigLen = resultBundle.getInt(TermuxConstants.RESULT_STDOUT_ORIGINAL_LENGTH, stdout.length)
            val stderrOrigLen = resultBundle.getInt(TermuxConstants.RESULT_STDERR_ORIGINAL_LENGTH, stderr.length)
            val rawErr = resultBundle.getInt(TermuxConstants.RESULT_ERR, 0)
            val errMsg = resultBundle.getString(TermuxConstants.RESULT_ERRMSG)?.takeIf { it.isNotBlank() }
            // Termux sets RESULT_ERR to Activity.RESULT_OK (-1) or 0 when no internal error occurred.
            val normalizedErr = if (rawErr == -1 && errMsg == null) 0 else rawErr

            return TermuxExecutionResult(
                exitCode = exitCode,
                stdout = stdout,
                stderr = stderr,
                internalErrorCode = normalizedErr,
                internalErrorMessage = errMsg,
                stdoutOriginalLength = stdoutOrigLen,
                stderrOriginalLength = stderrOrigLen
            )
        }
    }
}
