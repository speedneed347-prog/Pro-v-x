package com.mediax.downloader.player

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.mediax.downloader.data.LibraryMediaType
import com.mediax.downloader.data.MediaLibraryEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

data class MediaTrackChoice(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val isSelected: Boolean,
    val trackGroup: Tracks.Group
)

@OptIn(UnstableApi::class)
class MediaPlaybackController(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val trackSelector: DefaultTrackSelector by lazy {
        build4kTrackSelector(context)
    }

    val player: ExoPlayer by lazy {
        val renderersFactory = build4kRenderersFactory(context)
        val loadControl = build4kLoadControl()

        ExoPlayer.Builder(context, renderersFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true
            )
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .also { attachListener(it) }
    }

    private val _queue = MutableStateFlow<List<MediaLibraryEntity>>(emptyList())
    val queue: StateFlow<List<MediaLibraryEntity>> = _queue.asStateFlow()

    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _currentItem = MutableStateFlow<MediaLibraryEntity?>(null)
    val currentItem: StateFlow<MediaLibraryEntity?> = _currentItem.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _repeatMode = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()

    private val _shuffleEnabled = MutableStateFlow(false)
    val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

    private val _videoTracks = MutableStateFlow<List<MediaTrackChoice>>(emptyList())
    val videoTracks: StateFlow<List<MediaTrackChoice>> = _videoTracks.asStateFlow()

    private val _audioTracks = MutableStateFlow<List<MediaTrackChoice>>(emptyList())
    val audioTracks: StateFlow<List<MediaTrackChoice>> = _audioTracks.asStateFlow()

    private val _subtitleTracks = MutableStateFlow<List<MediaTrackChoice>>(emptyList())
    val subtitleTracks: StateFlow<List<MediaTrackChoice>> = _subtitleTracks.asStateFlow()

    private val _videoWidth = MutableStateFlow(0)
    val videoWidth: StateFlow<Int> = _videoWidth.asStateFlow()

    private val _videoHeight = MutableStateFlow(0)
    val videoHeight: StateFlow<Int> = _videoHeight.asStateFlow()

    private val _videoResolutionLabel = MutableStateFlow<String?>(null)
    val videoResolutionLabel: StateFlow<String?> = _videoResolutionLabel.asStateFlow()

    private val _videoCodecLabel = MutableStateFlow<String?>(null)
    val videoCodecLabel: StateFlow<String?> = _videoCodecLabel.asStateFlow()

    private val _is4kVideo = MutableStateFlow(false)
    val is4kVideo: StateFlow<Boolean> = _is4kVideo.asStateFlow()

    private val _playbackError = MutableStateFlow<String?>(null)
    val playbackError: StateFlow<String?> = _playbackError.asStateFlow()

    private val _isAudioOnlySession = MutableStateFlow(false)
    val isAudioOnlySession: StateFlow<Boolean> = _isAudioOnlySession.asStateFlow()

    private var tickerJob: Job? = null

    private fun attachListener(exo: ExoPlayer) {
        exo.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
                if (isPlaying) {
                    _playbackError.value = null
                    startTicker()
                } else {
                    stopTicker()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _durationMs.value = exo.duration.coerceAtLeast(0L)
                _positionMs.value = exo.currentPosition.coerceAtLeast(0L)
                if (playbackState == Player.STATE_READY) {
                    _playbackError.value = null
                    refreshVideoInfo(exo, exo.videoSize)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val idx = exo.currentMediaItemIndex
                _currentIndex.value = idx
                _currentItem.value = _queue.value.getOrNull(idx)
                _durationMs.value = exo.duration.coerceAtLeast(0L)
                _positionMs.value = 0L
                _playbackError.value = null
                resetVideoInfo()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                refreshVideoInfo(exo, videoSize)
            }

            override fun onTracksChanged(tracks: Tracks) {
                updateTrackLists(tracks)
                refreshVideoInfo(exo, exo.videoSize)
            }

            override fun onPlayerError(error: PlaybackException) {
                val codecHint = when (error.errorCode) {
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
                        "This device decoder couldn't play the video format (${_videoCodecLabel.value ?: "4K/high-profile"}). Try opening it in VLC."
                    else ->
                        error.localizedMessage ?: "Playback failed (code ${error.errorCode})."
                }
                _playbackError.value = codecHint
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                _repeatMode.value = repeatMode
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                _shuffleEnabled.value = shuffleModeEnabled
            }
        })
    }

    private fun resetVideoInfo() {
        _videoWidth.value = 0
        _videoHeight.value = 0
        _videoResolutionLabel.value = null
        _videoCodecLabel.value = null
        _is4kVideo.value = false
    }

    private fun refreshVideoInfo(exo: ExoPlayer, size: VideoSize) {
        val format = exo.videoFormat
        val width = if (size.width > 0) size.width else (format?.width ?: 0).coerceAtLeast(0)
        val height = if (size.height > 0) size.height else (format?.height ?: 0).coerceAtLeast(0)
        val fps = format?.frameRate?.takeIf { it > 0f } ?: 0f

        if (width > 0 && height > 0) {
            _videoWidth.value = width
            _videoHeight.value = height
            _videoResolutionLabel.value = formatResolutionBadge(width, height, fps)
            _is4kVideo.value = is4kDimensions(width, height)
        }
        _videoCodecLabel.value = shortCodecLabel(format?.sampleMimeType, format?.codecs)
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                _positionMs.value = player.currentPosition.coerceAtLeast(0L)
                _durationMs.value = player.duration.coerceAtLeast(0L)
                delay(250L)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        _positionMs.value = player.currentPosition.coerceAtLeast(0L)
    }

    private fun updateTrackLists(tracks: Tracks) {
        val videos = mutableListOf<MediaTrackChoice>()
        val audio = mutableListOf<MediaTrackChoice>()
        val subs = mutableListOf<MediaTrackChoice>()
        tracks.groups.forEachIndexed { gIdx, group ->
            when (group.type) {
                C.TRACK_TYPE_VIDEO -> {
                    for (tIdx in 0 until group.length) {
                        val fmt = group.getTrackFormat(tIdx)
                        val res = formatResolutionBadge(fmt.width, fmt.height, fmt.frameRate.coerceAtLeast(0f))
                        val codec = shortCodecLabel(fmt.sampleMimeType, fmt.codecs)
                        val label = listOfNotNull(res, codec)
                            .joinToString(" • ")
                            .ifBlank { "Video Track ${videos.size + 1}" }
                        videos.add(MediaTrackChoice(gIdx, tIdx, label, group.isTrackSelected(tIdx), group))
                    }
                }
                C.TRACK_TYPE_AUDIO -> {
                    for (tIdx in 0 until group.length) {
                        val fmt = group.getTrackFormat(tIdx)
                        val label = listOfNotNull(
                            fmt.label,
                            fmt.language?.uppercase(),
                            fmt.codecs
                        ).distinct().joinToString(" • ").ifBlank { "Audio Track ${audio.size + 1}" }
                        audio.add(MediaTrackChoice(gIdx, tIdx, label, group.isTrackSelected(tIdx), group))
                    }
                }
                C.TRACK_TYPE_TEXT -> {
                    for (tIdx in 0 until group.length) {
                        val fmt = group.getTrackFormat(tIdx)
                        val label = listOfNotNull(
                            fmt.label,
                            fmt.language?.uppercase()
                        ).distinct().joinToString(" • ").ifBlank { "Subtitle ${subs.size + 1}" }
                        subs.add(MediaTrackChoice(gIdx, tIdx, label, group.isTrackSelected(tIdx), group))
                    }
                }
            }
        }
        _videoTracks.value = videos
        _audioTracks.value = audio
        _subtitleTracks.value = subs
    }

    fun playSingleItem(item: MediaLibraryEntity, audioOnly: Boolean = false) {
        playQueue(listOf(item), 0, audioOnly = audioOnly)
    }

    fun playQueue(items: List<MediaLibraryEntity>, startIndex: Int = 0, audioOnly: Boolean = false) {
        if (items.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, items.lastIndex)
        _queue.value = items
        _currentIndex.value = safeIndex
        _currentItem.value = items[safeIndex]
        _isAudioOnlySession.value = audioOnly || items[safeIndex].mediaType == LibraryMediaType.AUDIO.name
        _playbackError.value = null
        resetVideoInfo()

        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, audioOnly)
            .apply {
                if (!audioOnly) {
                    setMaxVideoSize(MAX_4K_WIDTH, MAX_4K_HEIGHT)
                    setMaxVideoFrameRate(MAX_4K_FPS)
                    setViewportSize(Int.MAX_VALUE, Int.MAX_VALUE, true)
                }
            }
            .build()

        val mediaItems = items.map { buildMediaItem(it) }
        player.setMediaItems(mediaItems, safeIndex, 0L)
        player.prepare()
        player.play()
        PlaybackService.ensureStartedForPlayback(context)
    }

    fun retryPlayback() {
        _playbackError.value = null
        player.prepare()
        player.play()
        PlaybackService.ensureStartedForPlayback(context)
    }

    fun togglePlayPause() {
        if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
            PlaybackService.ensureStartedForPlayback(context)
        }
    }

    fun pause() {
        player.pause()
    }

    fun seekTo(positionMs: Long) {
        val target = positionMs.coerceIn(0L, player.duration.coerceAtLeast(0L))
        player.seekTo(target)
        _positionMs.value = target
    }

    fun seekBy(deltaMs: Long) {
        seekTo(player.currentPosition + deltaMs)
    }

    fun next() {
        if (player.hasNextMediaItem()) player.seekToNextMediaItem()
    }

    fun previous() {
        if (player.currentPosition > 4000L) {
            seekTo(0L)
        } else if (player.hasPreviousMediaItem()) {
            player.seekToPreviousMediaItem()
        } else {
            seekTo(0L)
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3.0f)
        player.setPlaybackSpeed(clamped)
        _playbackSpeed.value = clamped
    }

    fun cycleRepeatMode() {
        val nextMode = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        player.repeatMode = nextMode
    }

    fun toggleShuffle() {
        player.shuffleModeEnabled = !player.shuffleModeEnabled
    }

    fun selectVideoTrack(choice: MediaTrackChoice) {
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setOverrideForType(TrackSelectionOverride(choice.trackGroup.mediaTrackGroup, choice.trackIndex))
            .build()
    }

    fun selectAutoVideoTrack() {
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .setMaxVideoSize(MAX_4K_WIDTH, MAX_4K_HEIGHT)
            .setMaxVideoFrameRate(MAX_4K_FPS)
            .setViewportSize(Int.MAX_VALUE, Int.MAX_VALUE, true)
            .build()
    }

    fun selectAudioTrack(choice: MediaTrackChoice) {
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setOverrideForType(TrackSelectionOverride(choice.trackGroup.mediaTrackGroup, choice.trackIndex))
            .build()
    }

    fun selectSubtitleTrack(choice: MediaTrackChoice) {
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(choice.trackGroup.mediaTrackGroup, choice.trackIndex))
            .build()
    }

    fun disableSubtitles() {
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }

    fun removeFromQueue(index: Int) {
        val list = _queue.value.toMutableList()
        if (index !in list.indices) return
        list.removeAt(index)
        _queue.value = list
        if (index < player.mediaItemCount) {
            player.removeMediaItem(index)
        }
        if (list.isEmpty()) {
            _currentIndex.value = -1
            _currentItem.value = null
            resetVideoInfo()
        } else {
            _currentIndex.value = player.currentMediaItemIndex.coerceIn(0, list.lastIndex)
            _currentItem.value = list.getOrNull(_currentIndex.value)
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val list = _queue.value.toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        val item = list.removeAt(fromIndex)
        list.add(toIndex, item)
        _queue.value = list
        player.moveMediaItem(fromIndex, toIndex)
        _currentIndex.value = player.currentMediaItemIndex
    }

    fun jumpToQueueIndex(index: Int) {
        if (index in _queue.value.indices) {
            player.seekToDefaultPosition(index)
            player.play()
        }
    }

    val isCurrentAudioOnly: Boolean
        get() = _currentItem.value?.mediaType == LibraryMediaType.AUDIO.name

    companion object {
        const val MAX_4K_WIDTH = 4096
        const val MAX_4K_HEIGHT = 2160
        const val MAX_4K_FPS = 60
        const val VLC_PACKAGE = "org.videolan.vlc"

        fun buildMediaItem(entry: MediaLibraryEntity): MediaItem {
            val subtitleText = "${entry.resolutionLabel} • ${entry.containerExt.uppercase()}"
            return MediaItem.Builder()
                .setMediaId(entry.id)
                .setUri(Uri.fromFile(File(entry.filePath)))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(entry.title)
                        .setDisplayTitle(entry.title)
                        .setArtist(subtitleText)
                        .setSubtitle(subtitleText)
                        .setIsPlayable(true)
                        .setArtworkUri(entry.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) })
                        .build()
                )
                .build()
        }

        fun build4kRenderersFactory(context: Context): DefaultRenderersFactory {
            return DefaultRenderersFactory(context)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                .setEnableDecoderFallback(true)
        }

        fun build4kTrackSelector(context: Context): DefaultTrackSelector {
            return DefaultTrackSelector(context).apply {
                parameters = buildUponParameters()
                    .setMaxVideoSize(MAX_4K_WIDTH, MAX_4K_HEIGHT)
                    .setMaxVideoFrameRate(MAX_4K_FPS)
                    .setViewportSize(Int.MAX_VALUE, Int.MAX_VALUE, true)
                    .setExceedVideoConstraintsIfNecessary(true)
                    .setExceedRendererCapabilitiesIfNecessary(false)
                    .setAllowVideoMixedMimeTypeAdaptiveness(true)
                    .setAllowVideoNonSeamlessAdaptiveness(true)
                    .build()
            }
        }

        fun build4kLoadControl(): DefaultLoadControl {
            return DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 15_000,
                    /* maxBufferMs = */ 60_000,
                    /* bufferForPlaybackMs = */ 2_500,
                    /* bufferForPlaybackAfterRebufferMs = */ 5_000
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
        }

        fun is4kDimensions(width: Int, height: Int): Boolean {
            if (width <= 0 || height <= 0) return false
            val longSide = maxOf(width, height)
            val shortSide = minOf(width, height)
            return shortSide >= 2160 || longSide >= 3840
        }

        fun formatResolutionBadge(width: Int, height: Int, frameRate: Float = 0f): String? {
            if (width <= 0 || height <= 0) return null
            val longSide = maxOf(width, height)
            val shortSide = minOf(width, height)
            val base = when {
                shortSide >= 2160 || longSide >= 3840 -> "4K • ${shortSide}p"
                shortSide >= 1440 || longSide >= 2560 -> "2K • ${shortSide}p"
                shortSide >= 1080 -> "FHD • ${shortSide}p"
                shortSide >= 720 -> "HD • ${shortSide}p"
                else -> "${shortSide}p"
            }
            val roundedFps = frameRate.roundToInt()
            return if (roundedFps >= 48) "$base ${roundedFps}fps" else base
        }

        fun shortCodecLabel(mimeType: String?, codecs: String?): String? {
            val mime = mimeType?.lowercase().orEmpty()
            val c = codecs?.lowercase().orEmpty()
            return when {
                mime.contains("av01") || c.startsWith("av01") -> "AV1"
                mime.contains("hevc") || c.startsWith("hvc1") || c.startsWith("hev1") -> "HEVC"
                mime.contains("vp9") || c.startsWith("vp09") || c.startsWith("vp9") -> "VP9"
                mime.contains("vp8") || c.startsWith("vp8") -> "VP8"
                mime.contains("avc") || c.startsWith("avc1") || c.startsWith("avc3") -> "H.264"
                mime.contains("mp4v") -> "MPEG-4"
                else -> null
            }
        }

        fun isVlcInstalled(context: Context): Boolean {
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getPackageInfo(
                        VLC_PACKAGE,
                        PackageManager.PackageInfoFlags.of(0)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(VLC_PACKAGE, 0)
                }
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }

        fun openInExternalVlc(context: Context, item: MediaLibraryEntity?): Boolean {
            if (item == null) return false
            val file = File(item.filePath)
            if (!file.exists()) return false
            val contentUri = try {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.media.fileprovider",
                    file
                )
            } catch (_: IllegalArgumentException) {
                return false
            }

            val isAudio = item.mediaType == LibraryMediaType.AUDIO.name
            val mimeType = when (item.containerExt.lowercase()) {
                "mp4", "m4v" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "webm" -> if (isAudio) "audio/webm" else "video/webm"
                "mov" -> "video/quicktime"
                "avi" -> "video/x-msvideo"
                "ts" -> "video/mp2t"
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                else -> if (isAudio) "audio/*" else "video/*"
            }

            val vlcInstalled = isVlcInstalled(context)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("title", item.title)
                if (vlcInstalled) {
                    setPackage(VLC_PACKAGE)
                }
            }
            return try {
                if (vlcInstalled) {
                    context.startActivity(intent)
                } else {
                    val chooser = Intent.createChooser(intent, "Open with VLC or Video Player").apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(chooser)
                }
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}
