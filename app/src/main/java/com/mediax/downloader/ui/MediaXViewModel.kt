package com.mediax.downloader.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mediax.downloader.MediaXApplication
import com.mediax.downloader.data.DownloadTaskEntity
import com.mediax.downloader.data.LibraryMediaType
import com.mediax.downloader.data.MediaLibraryEntity
import com.mediax.downloader.domain.CommandLogEntry
import com.mediax.downloader.domain.DiscoveredMediaItem
import com.mediax.downloader.domain.EngineToolStatus
import com.mediax.downloader.domain.ExtractionResult
import com.mediax.downloader.domain.MediaXError
import com.mediax.downloader.domain.OutputContainer
import com.mediax.downloader.domain.ProcessorTask
import com.mediax.downloader.domain.ResolutionOption
import com.mediax.downloader.domain.StreamMode
import com.mediax.downloader.domain.TermuxEnvironmentStatus
import com.mediax.downloader.domain.VideoDownloadConfig
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class MaintenanceType(
    val title: String,
    val description: String,
    val shellCommand: String
) {
    UPDATE_YTDLP(
        title = "Update yt-dlp",
        description = "Authorize MediaX to run 'pip install -U yt-dlp' (or pkg upgrade) inside Termux?",
        shellCommand = "python3 -m pip install --upgrade yt-dlp || pkg upgrade -y yt-dlp"
    ),
    REPAIR_YTDLP(
        title = "Repair yt-dlp",
        description = "Authorize MediaX to reinstall yt-dlp and Python dependencies inside Termux?",
        shellCommand = "pkg update -y && pkg install -y python && python3 -m pip install --force-reinstall yt-dlp"
    ),
    INSTALL_OR_REPAIR_FFMPEG(
        title = "Install / Repair FFmpeg & FFprobe",
        description = "Authorize MediaX to install or reinstall FFmpeg (includes FFprobe) in Termux via 'pkg install -y ffmpeg'?",
        shellCommand = "pkg update -y && pkg install -y ffmpeg"
    )
}

class MediaXViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as MediaXApplication).container
    private val repository = container.repository
    private val termuxManager = container.termuxManager
    val playbackController = container.playbackController

    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _extractionResult = MutableStateFlow<ExtractionResult?>(null)
    val extractionResult: StateFlow<ExtractionResult?> = _extractionResult.asStateFlow()

    private val _videoConfigs = MutableStateFlow<Map<String, VideoDownloadConfig>>(emptyMap())
    val videoConfigs: StateFlow<Map<String, VideoDownloadConfig>> = _videoConfigs.asStateFlow()

    private val _uiError = MutableStateFlow<MediaXError?>(null)
    val uiError: StateFlow<MediaXError?> = _uiError.asStateFlow()

    private val _pendingMaintenance = MutableStateFlow<MaintenanceType?>(null)
    val pendingMaintenance: StateFlow<MaintenanceType?> = _pendingMaintenance.asStateFlow()

    private val _isMaintenanceRunning = MutableStateFlow(false)
    val isMaintenanceRunning: StateFlow<Boolean> = _isMaintenanceRunning.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    val isAdvancedMode: StateFlow<Boolean> = container.preferences.isAdvancedMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val runningProcessors: StateFlow<List<ProcessorTask>> = repository.runningProcessors
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeDownloads: StateFlow<List<DownloadTaskEntity>> = repository.activeDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadHistory: StateFlow<List<DownloadTaskEntity>> = repository.downloadHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val mediaLibrary: StateFlow<List<MediaLibraryEntity>> = repository.mediaLibrary
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val termuxStatus: StateFlow<TermuxEnvironmentStatus> = termuxManager.termuxStatus
    val ytDlpStatus: StateFlow<EngineToolStatus> = termuxManager.ytDlpStatus
    val ffmpegStatus: StateFlow<EngineToolStatus> = termuxManager.ffmpegStatus
    val ffprobeStatus: StateFlow<EngineToolStatus> = termuxManager.ffprobeStatus
    val commandLogs: StateFlow<List<CommandLogEntry>> = termuxManager.logs

    fun onUrlInputChanged(value: String) {
        _urlInput.value = value
    }

    fun clearUrl() {
        _urlInput.value = ""
        _extractionResult.value = null
        _videoConfigs.value = emptyMap()
        _uiError.value = null
    }

    fun dismissError() {
        _uiError.value = null
    }

    fun toggleAdvancedMode() {
        viewModelScope.launch {
            container.preferences.setAdvancedMode(!isAdvancedMode.value)
        }
    }

    fun scanWebpage() {
        val currentUrl = _urlInput.value
        viewModelScope.launch {
            _isScanning.value = true
            _uiError.value = null
            when (val res = repository.scanUrl(currentUrl)) {
                is ExtractionResult.Success -> {
                    _extractionResult.value = res
                    _videoConfigs.value = res.items.associate { item ->
                        val defaultRes = item.availableResolutions.firstOrNull { it == ResolutionOption.P1080 }
                            ?: item.availableResolutions.firstOrNull { it == ResolutionOption.P720 }
                            ?: item.availableResolutions.lastOrNull()
                            ?: ResolutionOption.BEST_AVAILABLE
                        val defaultMode = if (item.isAudioOnlySource) StreamMode.AUDIO_ONLY else StreamMode.VIDEO_AUDIO
                        val defaultContainer = if (item.isAudioOnlySource) OutputContainer.M4A else OutputContainer.MP4
                        item.entryId to VideoDownloadConfig(
                            entryId = item.entryId,
                            selectedResolution = defaultRes,
                            streamMode = defaultMode,
                            container = defaultContainer
                        )
                    }
                }
                is ExtractionResult.Failure -> {
                    _extractionResult.value = res
                    _uiError.value = res.error
                }
            }
            _isScanning.value = false
        }
    }

    fun quickDownload() {
        val currentUrl = _urlInput.value
        viewModelScope.launch {
            _isScanning.value = true
            _uiError.value = null
            when (val res = repository.scanUrl(currentUrl)) {
                is ExtractionResult.Success -> {
                    _extractionResult.value = res
                    val first = res.items.firstOrNull()
                    if (first != null) {
                        val cfg = VideoDownloadConfig(
                            entryId = first.entryId,
                            selectedResolution = ResolutionOption.BEST_AVAILABLE,
                            streamMode = if (first.isAudioOnlySource) StreamMode.AUDIO_ONLY else StreamMode.VIDEO_AUDIO,
                            container = if (first.isAudioOnlySource) OutputContainer.M4A else OutputContainer.MP4
                        )
                        _videoConfigs.update { it + (first.entryId to cfg) }
                        val enq = repository.enqueueDownload(first, cfg)
                        if (enq.isSuccess) {
                            _snackbarEvents.tryEmit("Download queued: ${first.title}")
                        } else {
                            _snackbarEvents.tryEmit(enq.exceptionOrNull()?.message ?: "Failed to queue download")
                        }
                    }
                }
                is ExtractionResult.Failure -> {
                    _extractionResult.value = res
                    _uiError.value = res.error
                }
            }
            _isScanning.value = false
        }
    }

    fun updateVideoConfig(entryId: String, updater: (VideoDownloadConfig) -> VideoDownloadConfig) {
        _videoConfigs.update { current ->
            val existing = current[entryId] ?: VideoDownloadConfig(entryId, ResolutionOption.BEST_AVAILABLE)
            current + (entryId to updater(existing))
        }
    }

    fun downloadItem(item: DiscoveredMediaItem) {
        val config = _videoConfigs.value[item.entryId] ?: VideoDownloadConfig(
            entryId = item.entryId,
            selectedResolution = ResolutionOption.BEST_AVAILABLE
        )
        viewModelScope.launch {
            val result = repository.enqueueDownload(item, config)
            if (result.isSuccess) {
                _snackbarEvents.tryEmit("Queued ${item.title} (${config.selectedResolution.label})")
            } else {
                _snackbarEvents.tryEmit(result.exceptionOrNull()?.message ?: "Could not enqueue download")
            }
        }
    }

    fun downloadAllItems() {
        val success = _extractionResult.value as? ExtractionResult.Success ?: return
        viewModelScope.launch {
            var count = 0
            success.items.forEach { item ->
                val cfg = _videoConfigs.value[item.entryId] ?: VideoDownloadConfig(
                    entryId = item.entryId,
                    selectedResolution = ResolutionOption.BEST_AVAILABLE
                )
                if (repository.enqueueDownload(item, cfg).isSuccess) count++
            }
            _snackbarEvents.tryEmit("Queued $count item(s) for download")
        }
    }

    fun pauseDownload(taskId: String) {
        viewModelScope.launch { repository.pauseDownload(taskId) }
    }

    fun resumeOrRetryDownload(taskId: String) {
        viewModelScope.launch { repository.resumeOrRetryDownload(taskId) }
    }

    fun cancelDownload(taskId: String) {
        viewModelScope.launch { repository.cancelDownload(taskId) }
    }

    fun refreshEngineHealth() {
        viewModelScope.launch {
            termuxManager.refreshEnvironmentAndHealth()
        }
    }

    fun requestMaintenance(type: MaintenanceType) {
        _pendingMaintenance.value = type
    }

    fun dismissMaintenanceDialog() {
        _pendingMaintenance.value = null
    }

    fun confirmMaintenance() {
        val action = _pendingMaintenance.value ?: return
        _pendingMaintenance.value = null
        viewModelScope.launch {
            _isMaintenanceRunning.value = true
            val res = termuxManager.runAuthorizedMaintenance(action.title, action.shellCommand)
            _isMaintenanceRunning.value = false
            _snackbarEvents.tryEmit(
                if (res.isSuccess) "${action.title} completed" else "${action.title} failed (exit ${res.exitCode})"
            )
        }
    }

    fun openTermux() {
        termuxManager.openTermuxApp()
    }

    fun saveToGallery(item: MediaLibraryEntity) {
        viewModelScope.launch {
            val res = repository.saveItemToGallery(item)
            _snackbarEvents.tryEmit(
                if (res.isSuccess) "Saved '${item.title}' to phone Gallery"
                else "Gallery export failed: ${res.exceptionOrNull()?.message}"
            )
        }
    }

    fun saveAllToGallery() {
        val items = mediaLibrary.value
        viewModelScope.launch {
            val count = repository.saveAllToGallery(items)
            _snackbarEvents.tryEmit(
                if (count > 0) "Saved $count item(s) to Gallery" else "All items are already saved to Gallery"
            )
        }
    }

    fun deleteLibraryItem(item: MediaLibraryEntity) {
        viewModelScope.launch {
            if (playbackController.currentItem.value?.id == item.id) {
                playbackController.pause()
            }
            repository.deleteLibraryItem(item)
            _snackbarEvents.tryEmit("Deleted '${item.title}'")
        }
    }

    fun deleteHistoryItem(taskId: String) {
        viewModelScope.launch { repository.deleteHistoryTask(taskId) }
    }

    fun playMediaItem(item: MediaLibraryEntity, onOpenVideo: () -> Unit, onOpenAudio: () -> Unit) {
        if (item.mediaType == LibraryMediaType.AUDIO.name) {
            val audioList = mediaLibrary.value.filter { it.mediaType == LibraryMediaType.AUDIO.name }
            val idx = audioList.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
            playbackController.playQueue(audioList.ifEmpty { listOf(item) }, idx)
            onOpenAudio()
        } else {
            playbackController.playSingleItem(item)
            onOpenVideo()
        }
    }
}
