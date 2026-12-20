package com.mediax.downloader.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mediax.downloader.MediaXApplication
import com.mediax.downloader.data.AudioLibraryExtractor
import com.mediax.downloader.data.DownloadTaskEntity
import com.mediax.downloader.data.LibraryMediaType
import com.mediax.downloader.data.MediaLibraryEntity
import com.mediax.downloader.domain.CommandLogEntry
import com.mediax.downloader.domain.DiscoveredMediaItem
import com.mediax.downloader.domain.EngineProbeTarget
import com.mediax.downloader.domain.EngineToolStatus
import com.mediax.downloader.domain.ExecutionRuntimeMode
import com.mediax.downloader.domain.ExtractionResult
import com.mediax.downloader.domain.LockLayer
import com.mediax.downloader.domain.LockType
import com.mediax.downloader.domain.MediaLockState
import com.mediax.downloader.domain.MediaXError
import com.mediax.downloader.domain.OutputContainer
import com.mediax.downloader.domain.ProcessorTask
import com.mediax.downloader.domain.ResolutionOption
import com.mediax.downloader.domain.StreamMode
import com.mediax.downloader.domain.TermuxEnvironmentStatus
import com.mediax.downloader.domain.VideoDownloadConfig
import com.mediax.downloader.runtime.RuntimeUiState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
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
        description = "Authorize MediaX to update yt-dlp inside Termux using /data/data/com.termux/files/usr/bin/python3 and verify /data/data/com.termux/files/usr/bin/yt-dlp?",
        shellCommand = "export PATH=\"/data/data/com.termux/files/usr/bin:\$HOME/.local/bin:\$PATH\"; PY=\"/data/data/com.termux/files/usr/bin/python3\"; YTDLP=\"/data/data/com.termux/files/usr/bin/yt-dlp\"; [ -x \"\$PY\" ] || PY=\$(command -v python3 2>/dev/null || true); if [ -n \"\$PY\" ] && \"\$PY\" -m pip --version >/dev/null 2>&1; then \"\$PY\" -m pip install --upgrade --no-cache-dir yt-dlp || \"\$PY\" -m pip install --upgrade --no-cache-dir --break-system-packages yt-dlp; elif [ -x \"\$YTDLP\" ] && \"\$YTDLP\" -U; then true; else pkg update -y && (pkg upgrade -y yt-dlp || pkg install -y yt-dlp); fi && \"\$YTDLP\" --version && \"\$PY\" -c \"import yt_dlp.version; print('py_yt_dlp=' + yt_dlp.version.__version__)\""
    ),
    REPAIR_YTDLP(
        title = "Repair yt-dlp",
        description = "Authorize MediaX to repair missing or broken /data/data/com.termux/files/usr/bin/yt-dlp using the Termux Python environment?",
        shellCommand = "export PATH=\"/data/data/com.termux/files/usr/bin:\$HOME/.local/bin:\$PATH\"; PY=\"/data/data/com.termux/files/usr/bin/python3\"; YTDLP=\"/data/data/com.termux/files/usr/bin/yt-dlp\"; if [ ! -x \"\$PY\" ]; then pkg update -y && pkg install -y python; fi; if [ ! -x \"\$YTDLP\" ] || ! \"\$YTDLP\" --version >/dev/null 2>&1; then \"\$PY\" -m ensurepip --upgrade >/dev/null 2>&1 || true; \"\$PY\" -m pip install --upgrade --force-reinstall --no-cache-dir yt-dlp || \"\$PY\" -m pip install --upgrade --force-reinstall --no-cache-dir --break-system-packages yt-dlp || pkg install -y yt-dlp; else echo \"yt-dlp already healthy: \$(\"\$YTDLP\" --version)\"; fi && \"\$YTDLP\" --version"
    ),
    UPDATE_FFMPEG(
        title = "Update FFmpeg & FFprobe",
        description = "Authorize MediaX to check for FFmpeg/FFprobe package updates in Termux and verify afterward?",
        shellCommand = "export PATH=\"/data/data/com.termux/files/usr/bin:\$HOME/.local/bin:\$PATH\"; pkg update -y && pkg upgrade -y ffmpeg && /data/data/com.termux/files/usr/bin/ffmpeg -version && /data/data/com.termux/files/usr/bin/ffprobe -version"
    ),
    REPAIR_FFMPEG(
        title = "Install / Repair FFmpeg & FFprobe",
        description = "Authorize MediaX to install or repair FFmpeg/FFprobe in Termux if missing or failing health check?",
        shellCommand = "export PATH=\"/data/data/com.termux/files/usr/bin:\$HOME/.local/bin:\$PATH\"; if [ -x /data/data/com.termux/files/usr/bin/ffmpeg ] && /data/data/com.termux/files/usr/bin/ffmpeg -version >/dev/null 2>&1 && [ -x /data/data/com.termux/files/usr/bin/ffprobe ] && /data/data/com.termux/files/usr/bin/ffprobe -version >/dev/null 2>&1; then echo \"FFmpeg and FFprobe are already healthy\"; else pkg update -y && pkg install -y ffmpeg; fi && /data/data/com.termux/files/usr/bin/ffmpeg -version && /data/data/com.termux/files/usr/bin/ffprobe -version"
    ),
    INSTALL_REQUIRED_PACKAGES(
        title = "Install Required Packages",
        description = "Authorize MediaX to install any missing Termux packages needed for HTML multi-video scanning & resolution merging (python, yt-dlp, ffmpeg, beautifulsoup4, requests)? Already healthy packages will not be reinstalled.",
        shellCommand = "export PATH=\"/data/data/com.termux/files/usr/bin:\$HOME/.local/bin:\$PATH\"; PY=\"/data/data/com.termux/files/usr/bin/python3\"; YTDLP=\"/data/data/com.termux/files/usr/bin/yt-dlp\"; NEED_PKG=0; [ -x \"\$PY\" ] || NEED_PKG=1; ([ -x /data/data/com.termux/files/usr/bin/ffmpeg ] && [ -x /data/data/com.termux/files/usr/bin/ffprobe ]) || NEED_PKG=1; if [ \"\$NEED_PKG\" = \"1\" ]; then pkg update -y; [ -x \"\$PY\" ] || pkg install -y python; ([ -x /data/data/com.termux/files/usr/bin/ffmpeg ] && [ -x /data/data/com.termux/files/usr/bin/ffprobe ]) || pkg install -y ffmpeg; fi; if [ ! -x \"\$YTDLP\" ]; then \"\$PY\" -m pip install --upgrade --no-cache-dir yt-dlp || \"\$PY\" -m pip install --upgrade --no-cache-dir --break-system-packages yt-dlp || pkg install -y yt-dlp; fi; if ! \"\$PY\" -c \"import bs4, requests\" >/dev/null 2>&1; then \"\$PY\" -m pip install --upgrade beautifulsoup4 requests || \"\$PY\" -m pip install --upgrade --break-system-packages beautifulsoup4 requests; fi; \"\$YTDLP\" --version && /data/data/com.termux/files/usr/bin/ffmpeg -version | head -n 1 && \"\$PY\" -c \"import bs4, requests; print('HTML_DEPS_OK')\""
    )
}

enum class DownloaderMode {
    SINGLE_VIDEO,
    PAGE_EXPLORER
}

class MediaXViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as MediaXApplication).container
    private val repository = container.repository
    private val termuxManager = container.termuxManager
    val playbackController = container.playbackController

    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _downloaderMode = MutableStateFlow(DownloaderMode.SINGLE_VIDEO)
    val downloaderMode: StateFlow<DownloaderMode> = _downloaderMode.asStateFlow()

    private val _isPageExplorerOpen = MutableStateFlow(false)
    val isPageExplorerOpen: StateFlow<Boolean> = _isPageExplorerOpen.asStateFlow()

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

    private val _isExtractingAudio = MutableStateFlow(false)
    val isExtractingAudio: StateFlow<Boolean> = _isExtractingAudio.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    val isAdvancedMode: StateFlow<Boolean> = container.preferences.isAdvancedMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val executionRuntimeMode: StateFlow<ExecutionRuntimeMode> = container.preferences.executionRuntimeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ExecutionRuntimeMode.TERMUX)

    val runtimeUiState: StateFlow<RuntimeUiState> = container.runtimeManager.uiState

    val runningProcessors: StateFlow<List<ProcessorTask>> = repository.runningProcessors
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeDownloads: StateFlow<List<DownloadTaskEntity>> = repository.activeDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadHistory: StateFlow<List<DownloadTaskEntity>> = repository.downloadHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val mediaLibrary: StateFlow<List<MediaLibraryEntity>> = repository.mediaLibrary
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isPrimaryUnlocked = MutableStateFlow(false)
    private val _isHiddenUnlocked = MutableStateFlow(false)
    private val _failedLockAttempts = MutableStateFlow(0)
    private val _lockoutUntilMs = MutableStateFlow(0L)

    val mediaLockState: StateFlow<MediaLockState> = combine(
        container.preferences.lockMetadata,
        _isPrimaryUnlocked,
        _isHiddenUnlocked,
        _failedLockAttempts,
        _lockoutUntilMs
    ) { meta, primaryUnlocked, hiddenUnlocked, failed, lockoutUntil ->
        MediaLockState(
            primaryLockType = meta.primaryLockType,
            hiddenLockType = meta.hiddenLockType,
            isPrimaryUnlocked = primaryUnlocked,
            isHiddenUnlocked = hiddenUnlocked,
            failedAttempts = failed,
            lockoutUntilMs = lockoutUntil
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MediaLockState())

    val termuxStatus: StateFlow<TermuxEnvironmentStatus> = termuxManager.termuxStatus
    val ytDlpStatus: StateFlow<EngineToolStatus> = termuxManager.ytDlpStatus
    val ffmpegStatus: StateFlow<EngineToolStatus> = termuxManager.ffmpegStatus
    val ffprobeStatus: StateFlow<EngineToolStatus> = termuxManager.ffprobeStatus
    val commandLogs: StateFlow<List<CommandLogEntry>> = termuxManager.logs

    fun onUrlInputChanged(value: String) {
        _urlInput.value = value
    }

    fun setDownloaderMode(mode: DownloaderMode) {
        _downloaderMode.value = mode
    }

    fun setPageExplorerOpen(open: Boolean) {
        _isPageExplorerOpen.value = open
    }

    fun openInPageExplorer(url: String) {
        if (url.isNotBlank()) {
            _urlInput.value = url
        }
        _downloaderMode.value = DownloaderMode.PAGE_EXPLORER
        _isPageExplorerOpen.value = true
    }

    fun scanSpecificUrl(url: String) {
        _urlInput.value = url
        _isPageExplorerOpen.value = false
        scanWebpage()
    }

    fun showSnackbar(message: String) {
        _snackbarEvents.tryEmit(message)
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

    fun setExecutionRuntimeMode(mode: ExecutionRuntimeMode) {
        if (executionRuntimeMode.value == mode) return
        viewModelScope.launch {
            repository.setExecutionRuntimeMode(mode)
            _uiError.value = null
            if (mode == ExecutionRuntimeMode.NATIVE) {
                container.runtimeManager.refreshState()
                _snackbarEvents.tryEmit("Switched to Native Runtime (bundled ARM64)")
            } else {
                _snackbarEvents.tryEmit("Switched to Termux Backend")
            }
        }
    }

    fun setExecutionRuntimeMode(mode: ExecutionRuntimeMode) {
        if (executionRuntimeMode.value == mode) return
        viewModelScope.launch {
            repository.setExecutionRuntimeMode(mode)
            _uiError.value = null
            if (mode == ExecutionRuntimeMode.NATIVE) {
                container.runtimeManager.refreshState()
                _snackbarEvents.tryEmit("Switched to Native Runtime (bundled ARM64)")
            } else {
                _snackbarEvents.tryEmit("Switched to Termux Backend")
            }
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
            val unlockedAudio = AudioLibraryExtractor.filterUnlockedAudioLibrary(mediaLibrary.value)
            val queue = if (unlockedAudio.any { it.id == item.id }) unlockedAudio else listOf(item)
            val idx = queue.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
            playbackController.playQueue(queue, idx, audioOnly = true)
            onOpenAudio()
        } else {
            playbackController.playSingleItem(item, audioOnly = false)
            onOpenVideo()
        }
    }

    fun playAudioLibraryQueue(
        audioItems: List<MediaLibraryEntity>,
        startItem: MediaLibraryEntity? = null,
        onOpenAudio: () -> Unit
    ) {
        val unlockedQueue = AudioLibraryExtractor.filterUnlockedAudioLibrary(audioItems)
        if (unlockedQueue.isEmpty()) {
            _snackbarEvents.tryEmit("No unlocked audio tracks available.")
            return
        }
        val idx = startItem?.let { target -> unlockedQueue.indexOfFirst { it.id == target.id } }
            ?.coerceAtLeast(0) ?: 0
        playbackController.playQueue(unlockedQueue, idx, audioOnly = true)
        onOpenAudio()
    }

    fun extractVideoToAudioLibrary(video: MediaLibraryEntity) {
        if (video.isLocked || video.isHidden) {
            _snackbarEvents.tryEmit("Locked or hidden videos cannot be added to Audio Library.")
            return
        }
        viewModelScope.launch {
            _isExtractingAudio.value = true
            val res = repository.extractOrAddVideoToAudioLibrary(video)
            _isExtractingAudio.value = false
            res.onSuccess { entry ->
                val modeMsg = if (entry.resolutionLabel == "Extracted Audio") {
                    "Extracted audio (${entry.containerExt.uppercase()}) for '${entry.title}'"
                } else {
                    "Added '${entry.title}' to Audio Library (Audio Only)"
                }
                _snackbarEvents.tryEmit(modeMsg)
            }.onFailure { err ->
                _snackbarEvents.tryEmit(err.message ?: "Failed to add audio to library.")
            }
        }
    }

    fun extractUnlockedVideosToAudioLibrary(selectedIds: Set<String>? = null) {
        val candidates = AudioLibraryExtractor.filterExtractableUnlockedVideos(mediaLibrary.value)
            .filter { selectedIds == null || it.id in selectedIds }
        if (candidates.isEmpty()) {
            _snackbarEvents.tryEmit("No new unlocked videos available for Audio Library.")
            return
        }
        viewModelScope.launch {
            _isExtractingAudio.value = true
            var extractedCount = 0
            var linkedCount = 0
            for (video in candidates) {
                val res = repository.extractOrAddVideoToAudioLibrary(video)
                res.onSuccess { entry ->
                    if (entry.resolutionLabel == "Extracted Audio") extractedCount++
                    else linkedCount++
                }
            }
            _isExtractingAudio.value = false
            val total = extractedCount + linkedCount
            _snackbarEvents.tryEmit(
                when {
                    extractedCount > 0 && linkedCount > 0 ->
                        "Added $total songs to Audio Library ($extractedCount extracted, $linkedCount audio-only)."
                    extractedCount > 0 ->
                        "Extracted $extractedCount song(s) to Audio Library."
                    linkedCount > 0 ->
                        "Added $linkedCount song(s) to Audio Library (Audio Only)."
                    else ->
                        "Could not add selected videos to Audio Library."
                }
            )
        }
    }

    fun saveLockCredential(layer: LockLayer, type: LockType, secret: String, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            container.preferences.saveLockCredential(layer, type, secret)
            _failedLockAttempts.value = 0
            _lockoutUntilMs.value = 0L
            if (layer == LockLayer.PRIMARY) {
                _isPrimaryUnlocked.value = true
                _snackbarEvents.tryEmit("${type.label} enabled for Locked Media")
            } else {
                _isHiddenUnlocked.value = true
                _snackbarEvents.tryEmit("Layer 2 ${type.label} enabled for Hidden Vault")
            }
            onComplete()
        }
    }

    fun verifyLockCredential(
        layer: LockLayer,
        secret: String,
        unlockVaultSession: Boolean = true,
        onResult: (Boolean, String?) -> Unit
    ) {
        val now = System.currentTimeMillis()
        if (_lockoutUntilMs.value > now) {
            val secs = ((_lockoutUntilMs.value - now) / 1000L).coerceAtLeast(1L)
            onResult(false, "Too many attempts. Try again in ${secs}s.")
            return
        }
        viewModelScope.launch {
            val ok = container.preferences.verifyLockCredential(layer, secret)
            if (ok) {
                _failedLockAttempts.value = 0
                _lockoutUntilMs.value = 0L
                if (unlockVaultSession) {
                    if (layer == LockLayer.PRIMARY) {
                        _isPrimaryUnlocked.value = true
                    } else {
                        _isPrimaryUnlocked.value = true
                        _isHiddenUnlocked.value = true
                    }
                }
                onResult(true, null)
            } else {
                val nextAttempts = _failedLockAttempts.value + 1
                _failedLockAttempts.value = nextAttempts
                if (nextAttempts >= 5) {
                    _lockoutUntilMs.value = System.currentTimeMillis() + 15_000L
                    _failedLockAttempts.value = 0
                    onResult(false, "Too many wrong attempts. Locked for 15s.")
                } else {
                    val remaining = 5 - nextAttempts
                    onResult(false, "Incorrect code. $remaining attempt(s) left.")
                }
            }
        }
    }

    fun disablePrimaryLock() {
        viewModelScope.launch {
            container.preferences.clearLockCredential(LockLayer.PRIMARY)
            repository.unlockAndUnhideAllMedia()
            _isPrimaryUnlocked.value = false
            _isHiddenUnlocked.value = false
            _failedLockAttempts.value = 0
            _lockoutUntilMs.value = 0L
            _snackbarEvents.tryEmit("Lock turned off. All media unlocked and visible.")
        }
    }

    fun disableHiddenVaultSecondLock() {
        viewModelScope.launch {
            container.preferences.clearLockCredential(LockLayer.HIDDEN_VAULT)
            _snackbarEvents.tryEmit("Hidden Vault now uses Layer 1 lock re-verification.")
        }
    }

    fun relockVault() {
        _isPrimaryUnlocked.value = false
        _isHiddenUnlocked.value = false
    }

    fun relockHiddenVaultOnly() {
        _isHiddenUnlocked.value = false
    }

    fun setMediaLocked(item: MediaLibraryEntity, locked: Boolean) {
        viewModelScope.launch {
            if (!locked && item.isHidden) {
                repository.setMediaHidden(item.id, false)
            }
            repository.setMediaLocked(item.id, locked)
            _snackbarEvents.tryEmit(
                if (locked) "Locked '${item.title}'" else "Unlocked '${item.title}'"
            )
        }
    }

    fun setMediaHidden(item: MediaLibraryEntity, hidden: Boolean) {
        viewModelScope.launch {
            repository.setMediaHidden(item.id, hidden)
            _snackbarEvents.tryEmit(
                if (hidden) "Moved '${item.title}' to Hidden Vault (Layer 2)"
                else "Restored '${item.title}' from Hidden Vault"
            )
        }
    }
}
