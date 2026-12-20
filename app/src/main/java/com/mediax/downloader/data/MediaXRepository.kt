package com.mediax.downloader.data

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.mediax.downloader.domain.DiscoveredMediaItem
import com.mediax.downloader.domain.ExecutionRuntimeMode
import com.mediax.downloader.domain.ExtractionResult
import com.mediax.downloader.domain.MediaXError
import com.mediax.downloader.domain.MediaXErrorType
import com.mediax.downloader.domain.ProcessorCategory
import com.mediax.downloader.domain.ProcessorStatus
import com.mediax.downloader.domain.ProcessorTask
import com.mediax.downloader.domain.UrlValidationResult
import com.mediax.downloader.domain.VideoDownloadConfig
import com.mediax.downloader.runtime.NativeRuntimeMediaEngine
import com.mediax.downloader.termux.TermuxConnectionManager
import com.mediax.downloader.ytdlp.UrlValidator
import com.mediax.downloader.ytdlp.WebViewMediaScanner
import com.mediax.downloader.ytdlp.WebpageDiagnosticProbe
import com.mediax.downloader.ytdlp.WebpageProbeCategory
import com.mediax.downloader.ytdlp.YtDlpJsonParser
import com.mediax.downloader.worker.DownloadPipelineWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID

class MediaXRepository(
    private val context: Context,
    private val dao: MediaXDao,
    val termuxManager: TermuxConnectionManager,
    val storage: PrivateMediaStorage,
    val preferences: MediaXPreferences,
    private val webpageProbe: WebpageDiagnosticProbe = WebpageDiagnosticProbe(),
    private val webViewScanner: WebViewMediaScanner = WebViewMediaScanner(context),
    private val nativeMediaEngine: NativeRuntimeMediaEngine? = null
) {

    val executionRuntimeMode: Flow<ExecutionRuntimeMode> = preferences.executionRuntimeMode

    suspend fun setExecutionRuntimeMode(mode: ExecutionRuntimeMode) {
        preferences.setExecutionRuntimeMode(mode)
    }

    val activeDownloads: Flow<List<DownloadTaskEntity>> = dao.observeActiveDownloads()
    val downloadHistory: Flow<List<DownloadTaskEntity>> = dao.observeDownloadHistory()
    val mediaLibrary: Flow<List<MediaLibraryEntity>> = dao.observeMediaLibrary()

    val runningProcessors: Flow<List<ProcessorTask>> = dao.observeRunningProcessors().map { list ->
        list.mapNotNull { entity ->
            val cat = runCatching { ProcessorCategory.valueOf(entity.categoryName) }.getOrNull() ?: return@mapNotNull null
            val status = runCatching { ProcessorStatus.valueOf(entity.status) }.getOrNull() ?: ProcessorStatus.RUNNING
            ProcessorTask(
                id = entity.id,
                taskId = entity.taskId,
                category = cat,
                currentOperation = entity.currentOperation,
                status = status,
                progressPercent = entity.progressPercent,
                speedText = entity.speedText,
                startedAtMs = entity.startedAtMs,
                updatedAtMs = entity.updatedAtMs,
                errorMessage = entity.errorMessage
            )
        }
    }

    suspend fun recoverInterruptedOnStartup() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        dao.recoverInterruptedDownloads(now)
        dao.markInterruptedProcessorsFailed(now)
        dao.clearInactiveProcessors()
    }

    suspend fun scanUrl(rawInput: String): ExtractionResult = withContext(Dispatchers.IO) {
        val validation = UrlValidator.validate(rawInput)
        if (validation is UrlValidationResult.Invalid) {
            return@withContext ExtractionResult.Failure(rawInput, validation.error)
        }
        val url = (validation as UrlValidationResult.Valid).normalizedUrl
        val scanTaskId = "scan_${UUID.randomUUID().toString().take(8)}"
        val startMs = System.currentTimeMillis()

        dao.upsertProcessorTask(
            ProcessorTaskEntity(
                id = "$scanTaskId:${ProcessorCategory.WEBPAGE_SCANNER.name}",
                taskId = scanTaskId,
                categoryName = ProcessorCategory.WEBPAGE_SCANNER.name,
                currentOperation = ProcessorCategory.WEBPAGE_SCANNER.defaultOperation,
                status = ProcessorStatus.RUNNING.name,
                progressPercent = null,
                speedText = null,
                startedAtMs = startMs,
                updatedAtMs = startMs
            )
        )

        try {
            val runtimeMode = preferences.executionRuntimeMode.first()
            val useNative = runtimeMode == ExecutionRuntimeMode.NATIVE
            val activeNativeEngine = if (useNative) {
                nativeMediaEngine
                    ?: return@withContext ExtractionResult.Failure(
                        sourceUrl = url,
                        error = MediaXError(
                            MediaXErrorType.YTDLP_EXECUTION_FAILURE,
                            message = "Native Runtime engine is unavailable in this build.",
                            recoveryAction = "Switch back to Termux backend."
                        )
                    )
            } else {
                null
            }

            if (activeNativeEngine != null) {
                val issue = activeNativeEngine.ensureReady(requireFfmpeg = false)
                if (issue != null) {
                    return@withContext ExtractionResult.Failure(sourceUrl = url, error = issue.error)
                }
            } else {
                val env = termuxManager.refreshEnvironmentAndHealth()
                if (!env.isConnected) {
                    return@withContext ExtractionResult.Failure(
                        sourceUrl = url,
                        error = env.lastProbeError ?: MediaXError(MediaXErrorType.TERMUX_DISCONNECTED)
                    )
                }
                if (!termuxManager.ytDlpStatus.value.isReady) {
                    return@withContext ExtractionResult.Failure(
                        sourceUrl = url,
                        error = MediaXError(
                            MediaXErrorType.YTDLP_EXECUTION_FAILURE,
                            message = "yt-dlp executable is not installed or failed health check in Termux.",
                            recoveryAction = "Open Engine Manager and install/repair yt-dlp, or switch to Native Runtime."
                        )
                    )
                }
            }

            dao.clearProcessorsForTask(scanTaskId)
            val extractStart = System.currentTimeMillis()
            dao.upsertProcessorTask(
                ProcessorTaskEntity(
                    id = "$scanTaskId:${ProcessorCategory.YTDLP_EXTRACTION.name}",
                    taskId = scanTaskId,
                    categoryName = ProcessorCategory.YTDLP_EXTRACTION.name,
                    currentOperation = if (useNative) {
                        "Scanning via Native Runtime yt-dlp..."
                    } else {
                        ProcessorCategory.YTDLP_EXTRACTION.defaultOperation
                    },
                    status = ProcessorStatus.RUNNING.name,
                    progressPercent = null,
                    speedText = null,
                    startedAtMs = extractStart,
                    updatedAtMs = extractStart
                )
            )

            val firstOutput = if (activeNativeEngine != null) {
                activeNativeEngine.runMetadataExtraction(url)
            } else {
                termuxManager.runMetadataExtraction(url)
            }
            var execResult = firstOutput.executionResult
            var metadataJson = firstOutput.metadataJson
            var verboseLog = firstOutput.verboseLog
            var parsed: ExtractionResult? = if (execResult.isSuccess && !metadataJson.isNullOrBlank()) {
                YtDlpJsonParser.parseMetadata(url, metadataJson, requireIdentifiedMediaUrl = true)
            } else {
                null
            }

            // If static extraction failed or found no videos with identified media URLs, invoke WebView JS sniffer fallback on HTML pages
            if (parsed !is ExtractionResult.Success) {
                val probeCategory = webpageProbe.inspectUrl(url)
                if (probeCategory != WebpageProbeCategory.DIRECT_IMAGE_URL &&
                    probeCategory != WebpageProbeCategory.AUTH_OR_FORBIDDEN &&
                    probeCategory != WebpageProbeCategory.NOT_FOUND
                ) {
                    val webViewUrls = webViewScanner.discoverMediaUrls(url)
                    if (webViewUrls.isNotEmpty()) {
                        val wvOutput = if (activeNativeEngine != null) {
                            activeNativeEngine.runMetadataExtraction(url, webViewUrls)
                        } else {
                            termuxManager.runMetadataExtraction(url, webViewUrls)
                        }
                        if (wvOutput.executionResult.isSuccess && !wvOutput.metadataJson.isNullOrBlank()) {
                            val wvParsed = YtDlpJsonParser.parseMetadata(url, wvOutput.metadataJson, requireIdentifiedMediaUrl = true)
                            if (wvParsed is ExtractionResult.Success) {
                                execResult = wvOutput.executionResult
                                metadataJson = wvOutput.metadataJson
                                verboseLog = wvOutput.verboseLog
                                parsed = wvParsed
                            }
                        } else if (!wvOutput.verboseLog.isNullOrBlank()) {
                            verboseLog = listOfNotNull(verboseLog, wvOutput.verboseLog).joinToString("\n")
                        }
                    }
                }

                if (parsed !is ExtractionResult.Success) {
                    val fullDiagnosticLog = listOfNotNull(
                        verboseLog?.takeIf { it.isNotBlank() },
                        execResult.stderr.takeIf { it.isNotBlank() && it != verboseLog }
                    ).joinToString("\n")

                    if (!execResult.isSuccess || metadataJson.isNullOrBlank()) {
                        val err = YtDlpJsonParser.classifyYtDlpFailure(fullDiagnosticLog, probeCategory)
                        return@withContext ExtractionResult.Failure(
                            sourceUrl = url,
                            error = err,
                            rawStdout = execResult.stdout,
                            rawStderr = fullDiagnosticLog
                        )
                    }
                    val parseFailure = parsed as ExtractionResult.Failure
                    if (probeCategory == WebpageProbeCategory.IMAGE_ONLY ||
                        probeCategory == WebpageProbeCategory.DIRECT_IMAGE_URL
                    ) {
                        return@withContext ExtractionResult.Failure(
                            sourceUrl = url,
                            error = MediaXError(
                                MediaXErrorType.IMAGE_ONLY_WEBPAGE,
                                technicalDetails = fullDiagnosticLog.ifBlank { parseFailure.error.technicalDetails }
                            ),
                            rawStdout = parseFailure.rawStdout,
                            rawStderr = fullDiagnosticLog
                        )
                    }
                    val enrichedError = if (fullDiagnosticLog.isNotBlank() && parseFailure.error.technicalDetails.isNullOrBlank()) {
                        parseFailure.error.copy(technicalDetails = fullDiagnosticLog)
                    } else {
                        parseFailure.error
                    }
                    return@withContext parseFailure.copy(
                        error = enrichedError,
                        rawStderr = fullDiagnosticLog.ifBlank { parseFailure.rawStderr }
                    )
                }
            }
            parsed
        } finally {
            dao.clearProcessorsForTask(scanTaskId)
        }
    }

    suspend fun enqueueDownload(
        item: DiscoveredMediaItem,
        config: VideoDownloadConfig
    ): Result<String> = withContext(Dispatchers.IO) {
        val specResult = YtDlpJsonParser.resolveDownloadSpec(item, config)
        if (specResult.isFailure) {
            return@withContext Result.failure(
                specResult.exceptionOrNull() ?: IllegalArgumentException("Invalid format selection")
            )
        }
        val (targetUrl, formatSelector, targetExt) = specResult.getOrThrow()
        val urlValidation = UrlValidator.validate(targetUrl)
        if (urlValidation is UrlValidationResult.Invalid) {
            return@withContext Result.failure(IllegalArgumentException(urlValidation.error.message))
        }
        val taskId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val resLabel = if (config.streamMode == com.mediax.downloader.domain.StreamMode.AUDIO_ONLY) {
            "Audio"
        } else {
            config.selectedResolution.label
        }

        if (item.webpageUrl != targetUrl && UrlValidator.isValidHttpUrl(item.webpageUrl)) {
            context.getSharedPreferences(PREFS_TASK_HEADERS, Context.MODE_PRIVATE)
                .edit()
                .putString("referer_$taskId", item.webpageUrl)
                .apply()
        }

        val entity = DownloadTaskEntity(
            taskId = taskId,
            title = item.title,
            webpageUrl = (urlValidation as UrlValidationResult.Valid).normalizedUrl,
            thumbnailUrl = item.thumbnailUrl,
            resolutionLabel = resLabel,
            streamMode = config.streamMode.name,
            containerExt = targetExt,
            formatSelector = formatSelector,
            status = DownloadTaskStatus.QUEUED.name,
            progressPercent = null,
            speedText = null,
            etaText = null,
            outputFilePath = null,
            errorType = null,
            errorMessage = null,
            createdAtMs = now,
            updatedAtMs = now
        )
        dao.upsertDownloadTask(entity)
        scheduleWorker(taskId)
        Result.success(taskId)
    }

    suspend fun pauseDownload(taskId: String) = withContext(Dispatchers.IO) {
        nativeMediaEngine?.cancelTask(taskId)
        WorkManager.getInstance(context).cancelUniqueWork("mediax_dl_$taskId")
        val existing = dao.getDownloadTask(taskId) ?: return@withContext
        dao.upsertDownloadTask(
            existing.copy(
                status = DownloadTaskStatus.PAUSED.name,
                speedText = null,
                etaText = null,
                updatedAtMs = System.currentTimeMillis()
            )
        )
        dao.clearProcessorsForTask(taskId)
    }

    suspend fun resumeOrRetryDownload(taskId: String) = withContext(Dispatchers.IO) {
        val existing = dao.getDownloadTask(taskId) ?: return@withContext
        dao.upsertDownloadTask(
            existing.copy(
                status = DownloadTaskStatus.QUEUED.name,
                errorType = null,
                errorMessage = null,
                updatedAtMs = System.currentTimeMillis()
            )
        )
        scheduleWorker(taskId)
    }

    suspend fun cancelDownload(taskId: String) = withContext(Dispatchers.IO) {
        nativeMediaEngine?.cancelTask(taskId)
        WorkManager.getInstance(context).cancelUniqueWork("mediax_dl_$taskId")
        val existing = dao.getDownloadTask(taskId) ?: return@withContext
        dao.upsertDownloadTask(
            existing.copy(
                status = DownloadTaskStatus.CANCELLED.name,
                speedText = null,
                etaText = null,
                updatedAtMs = System.currentTimeMillis()
            )
        )
        dao.clearProcessorsForTask(taskId)
    }

    suspend fun saveItemToGallery(item: MediaLibraryEntity): Result<String> {
        if (item.mediaType == LibraryMediaType.AUDIO.name &&
            item.sourceMediaId != null &&
            dao.countItemsByFilePath(item.filePath) > 1
        ) {
            return Result.failure(
                IllegalStateException("This entry shares the original video file. Save the original video from Library instead.")
            )
        }
        val res = storage.exportToGallery(item)
        if (res.isSuccess) {
            dao.markSavedToGallery(item.id)
        }
        return res
    }

    suspend fun saveAllToGallery(items: List<MediaLibraryEntity>): Int {
        var count = 0
        for (item in items) {
            val isLinkedCopy = item.mediaType == LibraryMediaType.AUDIO.name &&
                item.sourceMediaId != null &&
                items.any { it.id != item.id && it.filePath == item.filePath }
            if (!item.savedToGallery && !item.isLocked && !item.isHidden && !isLinkedCopy) {
                val res = saveItemToGallery(item)
                if (res.isSuccess) count++
            }
        }
        return count
    }

    /**
     * Extracts audio losslessly from an unlocked, non-hidden video into the Audio Library
     * (leaving the original video untouched in Library). Falls back to a linked audio-only
     * entry when the container/codec cannot be remuxed directly on-device.
     */
    suspend fun extractOrAddVideoToAudioLibrary(videoItem: MediaLibraryEntity): Result<MediaLibraryEntity> =
        withContext(Dispatchers.IO) {
            if (videoItem.mediaType != LibraryMediaType.VIDEO.name) {
                return@withContext Result.failure(IllegalArgumentException("Only video items can be extracted to Audio Library."))
            }
            if (videoItem.isLocked || videoItem.isHidden) {
                return@withContext Result.failure(
                    IllegalStateException("Locked or hidden videos cannot be added to the Audio Library.")
                )
            }
            val existing = dao.findExtractedAudioBySourceId(videoItem.id)
            if (existing != null) {
                return@withContext Result.success(existing)
            }

            val outcome = AudioLibraryExtractor.extractAudioFromVideo(storage, videoItem)
            val now = System.currentTimeMillis()
            val audioEntry = when (outcome) {
                is AudioExtractionOutcome.Extracted -> MediaLibraryEntity(
                    id = "aud_${videoItem.id}",
                    title = videoItem.title,
                    filePath = outcome.file.absolutePath,
                    thumbnailUrl = videoItem.thumbnailUrl,
                    mediaType = LibraryMediaType.AUDIO.name,
                    containerExt = outcome.containerExt,
                    resolutionLabel = "Extracted Audio",
                    durationSeconds = videoItem.durationSeconds,
                    fileSizeBytes = outcome.fileSizeBytes,
                    videoCodec = null,
                    audioCodec = outcome.audioCodec ?: videoItem.audioCodec,
                    sourceUrl = videoItem.sourceUrl,
                    savedToGallery = false,
                    isLocked = false,
                    isHidden = false,
                    createdAtMs = now,
                    sourceMediaId = videoItem.id
                )

                is AudioExtractionOutcome.LinkedAudioFallback -> MediaLibraryEntity(
                    id = "aud_${videoItem.id}",
                    title = videoItem.title,
                    filePath = videoItem.filePath,
                    thumbnailUrl = videoItem.thumbnailUrl,
                    mediaType = LibraryMediaType.AUDIO.name,
                    containerExt = videoItem.containerExt,
                    resolutionLabel = "Audio Only",
                    durationSeconds = videoItem.durationSeconds,
                    fileSizeBytes = videoItem.fileSizeBytes,
                    videoCodec = null,
                    audioCodec = videoItem.audioCodec ?: "audio",
                    sourceUrl = videoItem.sourceUrl,
                    savedToGallery = false,
                    isLocked = false,
                    isHidden = false,
                    createdAtMs = now,
                    sourceMediaId = videoItem.id
                )
            }
            dao.upsertLibraryItem(audioEntry)
            Result.success(audioEntry)
        }

    suspend fun setMediaLocked(id: String, locked: Boolean) = withContext(Dispatchers.IO) {
        dao.updateMediaLockState(id, locked)
    }

    suspend fun setMediaHidden(id: String, hidden: Boolean) = withContext(Dispatchers.IO) {
        dao.updateMediaHiddenState(id, hidden)
    }

    suspend fun unlockAndUnhideAllMedia() = withContext(Dispatchers.IO) {
        dao.unlockAndUnhideAllMedia()
    }

    suspend fun deleteLibraryItem(item: MediaLibraryEntity) = withContext(Dispatchers.IO) {
        val referenceCount = dao.countItemsByFilePath(item.filePath)
        if (referenceCount <= 1) {
            storage.deletePrivateFile(item.filePath)
        }
        dao.deleteLibraryItem(item.id)
    }

    suspend fun deleteHistoryTask(taskId: String) = withContext(Dispatchers.IO) {
        dao.deleteDownloadTask(taskId)
    }

    private fun scheduleWorker(taskId: String) {
        val req = OneTimeWorkRequestBuilder<DownloadPipelineWorker>()
            .setInputData(workDataOf(DownloadPipelineWorker.KEY_TASK_ID to taskId))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "mediax_dl_$taskId",
            ExistingWorkPolicy.REPLACE,
            req
        )
    }

    companion object {
        const val PREFS_TASK_HEADERS = "mediax_task_headers"
    }
}
