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
                internalErrorCode = -1,
                internalErrorMessage = reason
            )
        )
    }
}

class TermuxCommandResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val executionId = intent.getStringExtra(TermuxConstants.EXTRA_EXECUTION_ID) ?: return
        val resultBundle = intent.getBundleExtra(TermuxConstants.RESULT_BUNDLE)
        val result = if (resultBundle != null) {
            TermuxExecutionResult(
                exitCode = resultBundle.getInt(TermuxConstants.RESULT_EXIT_CODE, -1),
                stdout = resultBundle.getString(TermuxConstants.RESULT_STDOUT, ""),
                stderr = resultBundle.getString(TermuxConstants.RESULT_STDERR, ""),
                internalErrorCode = resultBundle.getInt(TermuxConstants.RESULT_ERR, 0),
                internalErrorMessage = resultBundle.getString(TermuxConstants.RESULT_ERRMSG)
            )
        } else {
            TermuxExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = "No result bundle returned from Termux RUN_COMMAND.",
                internalErrorCode = -2,
                internalErrorMessage = "Missing result bundle"
            )
        }
        TermuxResultBus.complete(executionId, result)
    }
}
