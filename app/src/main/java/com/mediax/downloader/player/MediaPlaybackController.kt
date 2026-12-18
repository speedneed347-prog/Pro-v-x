package com.mediax.downloader.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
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

    val player: ExoPlayer by lazy {
        ExoPlayer.Builder(context)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true
            )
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

    private val _audioTracks = MutableStateFlow<List<MediaTrackChoice>>(emptyList())
    val audioTracks: StateFlow<List<MediaTrackChoice>> = _audioTracks.asStateFlow()

    private val _subtitleTracks = MutableStateFlow<List<MediaTrackChoice>>(emptyList())
    val subtitleTracks: StateFlow<List<MediaTrackChoice>> = _subtitleTracks.asStateFlow()

    private var tickerJob: Job? = null

    private fun attachListener(exo: ExoPlayer) {
        exo.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
                if (isPlaying) startTicker() else stopTicker()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _durationMs.value = exo.duration.coerceAtLeast(0L)
                _positionMs.value = exo.currentPosition.coerceAtLeast(0L)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val idx = exo.currentMediaItemIndex
                _currentIndex.value = idx
                _currentItem.value = _queue.value.getOrNull(idx)
                _durationMs.value = exo.duration.coerceAtLeast(0L)
                _positionMs.value = 0L
            }

            override fun onTracksChanged(tracks: Tracks) {
                updateTrackLists(tracks)
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                _repeatMode.value = repeatMode
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                _shuffleEnabled.value = shuffleModeEnabled
            }
        })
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
        val audio = mutableListOf<MediaTrackChoice>()
        val subs = mutableListOf<MediaTrackChoice>()
        tracks.groups.forEachIndexed { gIdx, group ->
            if (group.type == C.TRACK_TYPE_AUDIO) {
                for (tIdx in 0 until group.length) {
                    val fmt = group.getTrackFormat(tIdx)
                    val label = listOfNotNull(
                        fmt.label,
                        fmt.language?.uppercase(),
                        fmt.codecs
                    ).distinct().joinToString(" • ").ifBlank { "Audio Track ${audio.size + 1}" }
                    audio.add(MediaTrackChoice(gIdx, tIdx, label, group.isTrackSelected(tIdx), group))
                }
            } else if (group.type == C.TRACK_TYPE_TEXT) {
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
        _audioTracks.value = audio
        _subtitleTracks.value = subs
    }

    fun playSingleItem(item: MediaLibraryEntity) {
        playQueue(listOf(item), 0)
    }

    fun playQueue(items: List<MediaLibraryEntity>, startIndex: Int = 0) {
        if (items.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, items.lastIndex)
        _queue.value = items
        _currentIndex.value = safeIndex
        _currentItem.value = items[safeIndex]

        val mediaItems = items.map { entry ->
            MediaItem.Builder()
                .setMediaId(entry.id)
                .setUri(Uri.fromFile(File(entry.filePath)))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(entry.title)
                        .setSubtitle("${entry.resolutionLabel} • ${entry.containerExt.uppercase()}")
                        .setArtworkUri(entry.thumbnailUrl?.let { Uri.parse(it) })
                        .build()
                )
                .build()
        }
        player.setMediaItems(mediaItems, safeIndex, 0L)
        player.prepare()
        player.play()
    }

    fun togglePlayPause() {
        if (player.isPlaying) player.pause() else player.play()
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
}
