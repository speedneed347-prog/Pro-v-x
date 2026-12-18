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
import com.mediax.downloader.domain.EngineProbeTarget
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
        description = "Authorize MediaX to update yt-dlp inside Termux and re-verify the binary version?",
        shellCommand = "export PATH=\"/data/data/com.termux/files/usr/bin:\$HOME/.local/bin:\$PATH\"; if command -v python3 >/dev/null 2>&1 && python3 -m pip show yt-dlp >/dev/null 2>&1; then python3 -m pip install --upgrade yt-dlp; else pkg update -y && (pkg upgrade -y yt-dlp || pkg install -y yt-dlp); fi && yt-dlp --version"
    ),
    REPAIR_YTDLP(
        title = "Repair yt-dlp",
        description = "Authorize MediaX to repair missing or broken yt-dlp/Python components inside Termux without reinstalling healthy packages?",
        shellCommand = "export PATH=\"/data/data/com.termux/files/usr/bin:\$HOME/.local/bin:\$PATH\"; if ! command -v python3 >/dev/null 2>&1; then pkg update -y && pkg install -y python; fi; if ! command -v yt-dlp >/dev/null 2>&1 || ! yt-dlp --version >/dev/null 2>&1; then python3 -m pip install --upgrade --force-reinstall yt-dlp || pkg install -y yt-dlp; else echo \"yt-dlp already healthy: \$(yt-dlp --version)\"; fi && yt-dlp --version"
    ),
    UPDATE_FFMPEG(
        title = "Update FFmpeg & FFprobe",
        description = "Authorize MediaX to check for FFmpeg/FFprobe package updates in Termux and verify afterward?",
        shellCommand = "export PATH=\"/data/data/com.termux/files/usr/bin:\$HOME/.local/bin:\$PATH\"; pkg update -y && pkg upgrade -y ffmpeg && ffmpeg -version && ffprobe -version"
    ),
    REPAIR_FFMPEG(
        title = "Install / Repair FFmpeg & FFprobe",
        description = "Authorize MediaX to install or repair FFmpeg/FFprobe in Termux if missing or failing health check?",
        shellCommand = "export PATH=\"/data/data/com.termux/files/usr/bin:\$HOME/.local/bin:\$PATH\"; if command -v ffmpeg >/dev/null 2>&1 && ffmpeg -version >/dev/null 2>&1 && command -v ffprobe >/dev/null 2>&1 && ffprobe -version >/dev/null 2>&1; then echo \"FFmpeg and FFprobe are already healthy\"; else pkg update -y && pkg install -y ffmpeg; fi && ffmpeg -version && ffprobe -version"
    ),
    INSTALL_REQUIRED_PACKAGES(
        title = "Install Required Packages",
        description = "Authorize MediaX to install any missing Termux packages needed for HTML multi-video scanning & resolution merging (python, yt-dlp, ffmpeg, beautifulsoup4, requests)? Already healthy packages will not be reinstalled.",
        shellCommand = "export PATH=\"/data/data/com.termux/files/usr/bin:\$HOME/.local/bin:\$PATH\"; NEED_PKG=0; command -v python3 >/dev/null 2>&1 || NEED_PKG=1; (command -v ffmpeg >/dev/null 2>&1 && command -v ffprobe >/dev/null 2>&1) || NEED_PKG=1; if [ \"\$NEED_PKG\" = \"1\" ]; then pkg update -y; command -v python3 >/dev/null 2>&1 || pkg install -y python; (command -v ffmpeg >/dev/null 2>&1 && command -v ffprobe >/dev/null 2>&1) || pkg install -y ffmpeg; fi; if ! command -v yt-dlp >/dev/null 2>&1; then python3 -m pip install --upgrade yt-dlp || pkg install -y yt-dlp; fi; if ! python3 -c \"import bs4, requests\" >/dev/null 2>&1; then python3 -m pip install --upgrade beautifulsoup4 requests; fi; yt-dlp --version && ffmpeg -version | head -n 1 && python3 -c \"import bs4, requests; print('HTML_DEPS_OK')\""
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

    fun checkEngineTool(target: EngineProbeTarget) {
        viewModelScope.launch {
            termuxManager.checkSingleEngineTool(target)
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
                if (res.isSuccess) "${action.title} completed and verified"
                else "${action.title} failed: ${res.detailedDiagnostic()}"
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
