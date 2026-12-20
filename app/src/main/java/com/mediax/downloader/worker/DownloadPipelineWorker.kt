package com.mediax.downloader.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.R
import com.mediax.downloader.MediaXApplication
import com.mediax.downloader.data.DownloadTaskStatus
import com.mediax.downloader.data.FfprobeParser
import com.mediax.downloader.data.LibraryMediaType
import com.mediax.downloader.data.MediaLibraryEntity
import com.mediax.downloader.data.ProcessorTaskEntity
import com.mediax.downloader.domain.ExecutionRuntimeMode
import com.mediax.downloader.domain.MediaXError
import com.mediax.downloader.domain.MediaXErrorType
import com.mediax.downloader.domain.ProcessorCategory
import com.mediax.downloader.domain.ProcessorStatus
import com.mediax.downloader.domain.StreamMode
import com.mediax.downloader.data.MediaXRepository
import com.mediax.downloader.termux.IpcEvent
import com.mediax.downloader.ytdlp.YtDlpJsonParser
import kotlinx.coroutines.flow.first
import java.util.UUID

class DownloadPipelineWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.failure()
        val container = (applicationContext as MediaXApplication).container
        val dao = container.database.mediaXDao()
        val storage = container.storage
        val termux = container.termuxManager

        val task = dao.getDownloadTask(taskId) ?: return Result.failure()
        if (task.status == DownloadTaskStatus.CANCELLED.name || task.status == DownloadTaskStatus.PAUSED.name) {
            dao.clearProcessorsForTask(taskId)
            return Result.success()
        }

        val runtimeMode = container.preferences.executionRuntimeMode.first()
        val useNative = runtimeMode == ExecutionRuntimeMode.NATIVE
        val nativeEngine = container.nativeMediaEngine

        try {
            setForeground(
                createForegroundInfo(
                    task.title,
                    if (useNative) "Starting download via Native Runtime..." else "Starting download via Termux..."
                )
            )
        } catch (_: Exception) {
            // Notification permission may be denied on Android 13+; continue execution where OS permits.
        }

        if (!storage.hasMinimumStorage()) {
            val err = MediaXError(MediaXErrorType.INSUFFICIENT_STORAGE)
            dao.upsertDownloadTask(
                task.copy(
                    status = DownloadTaskStatus.FAILED.name,
                    errorType = err.type.name,
                    errorMessage = err.message,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            return Result.failure()
        }

        val needsFfmpeg = task.streamMode == StreamMode.VIDEO_AUDIO.name || task.streamMode == StreamMode.AUDIO_ONLY.name
        if (useNative) {
            val issue = nativeEngine.ensureReady(requireFfmpeg = needsFfmpeg)
            if (issue != null) {
                dao.upsertDownloadTask(
                    task.copy(
                        status = DownloadTaskStatus.FAILED.name,
                        errorType = issue.error.type.name,
                        errorMessage = issue.error.message,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
                return Result.failure()
            }
        } else {
            val env = termux.refreshEnvironmentAndHealth()
            if (!env.isConnected || !termux.ytDlpStatus.value.isReady) {
                val err = env.lastProbeError ?: MediaXError(MediaXErrorType.YTDLP_EXECUTION_FAILURE)
                dao.upsertDownloadTask(
                    task.copy(
                        status = DownloadTaskStatus.FAILED.name,
                        errorType = err.type.name,
                        errorMessage = err.message,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
                return Result.failure()
            }

            if (needsFfmpeg && !termux.ffmpegStatus.value.isReady) {
                val err = MediaXError(MediaXErrorType.FFMPEG_UNAVAILABLE)
                dao.upsertDownloadTask(
                    task.copy(
                        status = DownloadTaskStatus.FAILED.name,
                        errorType = err.type.name,
                        errorMessage = err.message,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
                return Result.failure()
            }

            if (!termux.ffprobeStatus.value.isReady) {
                val err = MediaXError(MediaXErrorType.FFPROBE_UNAVAILABLE)
                dao.upsertDownloadTask(
                    task.copy(
                        status = DownloadTaskStatus.FAILED.name,
                        errorType = err.type.name,
                        errorMessage = err.message,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
                return Result.failure()
            }
        }

        val now = System.currentTimeMillis()
        dao.upsertDownloadTask(
            task.copy(
                status = DownloadTaskStatus.DOWNLOADING.name,
                progressPercent = null,
                errorType = null,
                errorMessage = null,
                updatedAtMs = now
            )
        )

        val initialCategory = if (task.streamMode == StreamMode.AUDIO_ONLY.name) {
            ProcessorCategory.AUDIO_DOWNLOAD
        } else {
            ProcessorCategory.VIDEO_DOWNLOAD
        }
        dao.upsertProcessorTask(
            ProcessorTaskEntity(
                id = "$taskId:${initialCategory.name}",
                taskId = taskId,
                categoryName = initialCategory.name,
                currentOperation = if (useNative) {
                    "Downloading via Native Runtime..."
                } else {
                    initialCategory.defaultOperation
                },
                status = ProcessorStatus.RUNNING.name,
                progressPercent = null,
                speedText = null,
                startedAtMs = now,
                updatedAtMs = now
            )
        )

        val destFile = storage.createDestinationFile(taskId, task.title, task.containerExt)
        val headerPrefs = applicationContext.getSharedPreferences(MediaXRepository.PREFS_TASK_HEADERS, Context.MODE_PRIVATE)
        val refererUrl = headerPrefs.getString("referer_$taskId", null)

        val progressHandler: suspend (IpcEvent) -> Unit = { event ->
            val currentTask = dao.getDownloadTask(taskId)
            if (currentTask?.status != DownloadTaskStatus.CANCELLED.name &&
                currentTask?.status != DownloadTaskStatus.PAUSED.name
            ) {
                val eventTime = System.currentTimeMillis()
                val category = runCatching { ProcessorCategory.valueOf(event.stage) }.getOrNull()
                    ?: initialCategory
                val status = runCatching { ProcessorStatus.valueOf(event.status) }.getOrNull()
                    ?: ProcessorStatus.RUNNING

                if (status == ProcessorStatus.COMPLETED) {
                    dao.upsertProcessorTask(
                        ProcessorTaskEntity(
                            id = "$taskId:${category.name}",
                            taskId = taskId,
                            categoryName = category.name,
                            currentOperation = event.message.ifBlank { category.defaultOperation },
                            status = ProcessorStatus.COMPLETED.name,
                            progressPercent = 100f,
                            speedText = null,
                            startedAtMs = eventTime,
                            updatedAtMs = eventTime
                        )
                    )
                } else {
                    dao.upsertProcessorTask(
                        ProcessorTaskEntity(
                            id = "$taskId:${category.name}",
                            taskId = taskId,
                            categoryName = category.name,
                            currentOperation = event.message.ifBlank { category.defaultOperation },
                            status = status.name,
                            progressPercent = event.progressPercent,
                            speedText = event.speedText,
                            startedAtMs = eventTime,
                            updatedAtMs = eventTime
                        )
                    )
                }

                if (category == ProcessorCategory.VIDEO_DOWNLOAD || category == ProcessorCategory.AUDIO_DOWNLOAD) {
                    dao.upsertDownloadTask(
                        (currentTask ?: task).copy(
                            status = DownloadTaskStatus.DOWNLOADING.name,
                            progressPercent = event.progressPercent,
                            speedText = event.speedText,
                            etaText = event.etaText,
                            updatedAtMs = eventTime
                        )
                    )
                } else if (category == ProcessorCategory.FFMPEG_PROCESSING || category == ProcessorCategory.FFPROBE_VERIFICATION) {
                    dao.upsertDownloadTask(
                        (currentTask ?: task).copy(
                            status = DownloadTaskStatus.PROCESSING.name,
                            progressPercent = event.progressPercent,
                            speedText = null,
                            etaText = null,
                            updatedAtMs = eventTime
                        )
                    )
                }
            }
        }

        val (execResult, ffprobeJson, uploadError) = if (useNative) {
            nativeEngine.runDownloadPipeline(
                taskId = taskId,
                url = task.webpageUrl,
                formatSelector = task.formatSelector,
                targetExtension = task.containerExt,
                streamMode = task.streamMode,
                destinationFile = destFile,
                refererUrl = refererUrl,
                onProgressEvent = progressHandler
            )
        } else {
            termux.runDownloadPipeline(
                taskId = taskId,
                url = task.webpageUrl,
                formatSelector = task.formatSelector,
                targetExtension = task.containerExt,
                streamMode = task.streamMode,
                destinationFile = destFile,
                refererUrl = refererUrl,
                onProgressEvent = progressHandler
            )
        }

        val postTask = dao.getDownloadTask(taskId) ?: task
        if (postTask.status == DownloadTaskStatus.CANCELLED.name || postTask.status == DownloadTaskStatus.PAUSED.name) {
            storage.deletePrivateFile(destFile.absolutePath)
            dao.clearProcessorsForTask(taskId)
            return Result.success()
        }

        if (!execResult.isSuccess || !uploadError.isNullOrBlank()) {
            storage.deletePrivateFile(destFile.absolutePath)
            headerPrefs.edit().remove("referer_$taskId").apply()
            val err = YtDlpJsonParser.classifyYtDlpFailure(
                stderr = listOfNotNull(execResult.stderr, uploadError).joinToString("\n")
            )
            dao.clearProcessorsForTask(taskId)
            dao.upsertDownloadTask(
                postTask.copy(
                    status = DownloadTaskStatus.FAILED.name,
                    errorType = err.type.name,
                    errorMessage = err.message,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            return Result.failure()
        }

        // Verify file existence and FFprobe stream integrity before marking complete
        val fileReady = storage.verifyFileReady(destFile)
        val probe = FfprobeParser.parse(ffprobeJson)
        if (!fileReady || probe == null || !probe.isValid) {
            storage.deletePrivateFile(destFile.absolutePath)
            headerPrefs.edit().remove("referer_$taskId").apply()
            val err = MediaXError(MediaXErrorType.FILE_VERIFICATION_FAILURE)
            dao.clearProcessorsForTask(taskId)
            dao.upsertDownloadTask(
                postTask.copy(
                    status = DownloadTaskStatus.FAILED.name,
                    errorType = err.type.name,
                    errorMessage = err.message,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            return Result.failure()
        }

        // Media Library Indexing processor
        val indexTime = System.currentTimeMillis()
        dao.upsertProcessorTask(
            ProcessorTaskEntity(
                id = "$taskId:${ProcessorCategory.MEDIA_LIBRARY_INDEXING.name}",
                taskId = taskId,
                categoryName = ProcessorCategory.MEDIA_LIBRARY_INDEXING.name,
                currentOperation = ProcessorCategory.MEDIA_LIBRARY_INDEXING.defaultOperation,
                status = ProcessorStatus.RUNNING.name,
                progressPercent = null,
                speedText = null,
                startedAtMs = indexTime,
                updatedAtMs = indexTime
            )
        )

        val isAudio = task.streamMode == StreamMode.AUDIO_ONLY.name || probe.videoCodec == null
        val verifiedRes = when {
            isAudio -> "Audio"
            probe.height != null -> "${probe.height}p"
            else -> task.resolutionLabel
        }

        dao.upsertLibraryItem(
            MediaLibraryEntity(
                id = UUID.randomUUID().toString(),
                title = task.title,
                filePath = destFile.absolutePath,
                thumbnailUrl = task.thumbnailUrl,
                mediaType = if (isAudio) LibraryMediaType.AUDIO.name else LibraryMediaType.VIDEO.name,
                containerExt = task.containerExt,
                resolutionLabel = verifiedRes,
                durationSeconds = probe.durationSeconds,
                fileSizeBytes = destFile.length(),
                videoCodec = probe.videoCodec,
                audioCodec = probe.audioCodec,
                sourceUrl = task.webpageUrl,
                savedToGallery = false,
                createdAtMs = indexTime
            )
        )

        dao.upsertDownloadTask(
            postTask.copy(
                status = DownloadTaskStatus.COMPLETED.name,
                progressPercent = 100f,
                speedText = null,
                etaText = null,
                outputFilePath = destFile.absolutePath,
                updatedAtMs = indexTime
            )
        )

        // Remove finished processor entries so Running Processors returns cleanly to active-only state
        headerPrefs.edit().remove("referer_$taskId").apply()
        dao.clearProcessorsForTask(taskId)
        return Result.success()
    }

    private fun createForegroundInfo(title: String, statusText: String): ForegroundInfo {
        val channelId = CHANNEL_ID
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(channelId) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        channelId,
                        applicationContext.getString(R.string.notification_channel_downloads),
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
        }
        val cancelIntent = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setContentTitle(title)
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, applicationContext.getString(R.string.cancel_download), cancelIntent)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val KEY_TASK_ID = "task_id"
        private const val CHANNEL_ID = "mediax_download_channel"
        private const val NOTIFICATION_ID = 4102
    }
}
