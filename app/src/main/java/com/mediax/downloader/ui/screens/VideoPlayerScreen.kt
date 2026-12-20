package com.mediax.downloader.ui.screens

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.util.Rational
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.mediax.downloader.player.MediaPlaybackController

@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerScreen(
    controller: MediaPlaybackController,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    val activity = context as? Activity
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVolume = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

    val currentItem by controller.currentItem.collectAsStateWithLifecycle()
    val isPlaying by controller.isPlaying.collectAsStateWithLifecycle()
    val positionMs by controller.positionMs.collectAsStateWithLifecycle()
    val durationMs by controller.durationMs.collectAsStateWithLifecycle()
    val speed by controller.playbackSpeed.collectAsStateWithLifecycle()
    val videoTracks by controller.videoTracks.collectAsStateWithLifecycle()
    val audioTracks by controller.audioTracks.collectAsStateWithLifecycle()
    val subtitleTracks by controller.subtitleTracks.collectAsStateWithLifecycle()
    val videoResolutionLabel by controller.videoResolutionLabel.collectAsStateWithLifecycle()
    val videoCodecLabel by controller.videoCodecLabel.collectAsStateWithLifecycle()
    val is4kVideo by controller.is4kVideo.collectAsStateWithLifecycle()
    val playbackError by controller.playbackError.collectAsStateWithLifecycle()

    var controlsVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showTracksDialog by remember { mutableStateOf(false) }
    var gestureHudText by remember { mutableStateOf<String?>(null) }
    var brightnessLevel by remember { mutableFloatStateOf(0.5f) }

    val launchExternalVlc = {
        val opened = MediaPlaybackController.openInExternalVlc(context, currentItem)
        if (!opened) {
            Toast.makeText(
                context,
                "Could not open this media in an external player.",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            controller.pause()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activity?.window?.attributes = activity?.window?.attributes?.apply {
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }
    }

    if (showTracksDialog) {
        AlertDialog(
            onDismissRequest = { showTracksDialog = false },
            title = { Text("Quality, Audio & Subtitles") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Video Quality (Up to 4K)", style = MaterialTheme.typography.titleMedium)
                    val activeInfo = listOfNotNull(videoResolutionLabel, videoCodecLabel).joinToString(" • ")
                    if (activeInfo.isNotBlank()) {
                        Text(
                            text = "Playing: $activeInfo",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = {
                            controller.selectAutoVideoTrack()
                            showTracksDialog = false
                        }
                    ) {
                        Text("Auto (Up to 4K • 2160p)")
                    }
                    videoTracks.forEach { track ->
                        TextButton(onClick = {
                            controller.selectVideoTrack(track)
                            showTracksDialog = false
                        }) {
                            Text(if (track.isSelected) "✓ ${track.label}" else track.label)
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Audio Tracks", style = MaterialTheme.typography.titleMedium)
                    if (audioTracks.isEmpty()) {
                        Text("Default audio track", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        audioTracks.forEach { track ->
                            TextButton(onClick = {
                                controller.selectAudioTrack(track)
                                showTracksDialog = false
                            }) {
                                Text(if (track.isSelected) "✓ ${track.label}" else track.label)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Subtitles", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = {
                        controller.disableSubtitles()
                        showTracksDialog = false
                    }) {
                        Text("Disable Subtitles")
                    }
                    subtitleTracks.forEach { track ->
                        TextButton(onClick = {
                            controller.selectSubtitleTrack(track)
                            showTracksDialog = false
                        }) {
                            Text(if (track.isSelected) "✓ ${track.label}" else track.label)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTracksDialog = false }) { Text("Close") }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("video_player_screen")
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    player = controller.player
                    keepScreenOn = isPlaying
                }
            },
            update = { view ->
                view.player = controller.player
                view.resizeMode = resizeMode
                view.keepScreenOn = isPlaying
            },
            modifier = Modifier.fillMaxSize()
        )

        // Gesture capture layer (Double-tap seek, left brightness drag, right volume drag, horizontal seek)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(isLocked) {
                    detectTapGestures(
                        onTap = { controlsVisible = !controlsVisible },
                        onDoubleTap = { offset ->
                            if (!isLocked) {
                                if (offset.x < size.width / 2f) {
                                    controller.seekBy(-10_000L)
                                    gestureHudText = "⏪ -10s"
                                } else {
                                    controller.seekBy(10_000L)
                                    gestureHudText = "⏩ +10s"
                                }
                            }
                        }
                    )
                }
                .pointerInput(isLocked) {
                    if (!isLocked) {
                        detectVerticalDragGestures(
                            onDragEnd = { gestureHudText = null },
                            onVerticalDrag = { change, dragAmount ->
                                val x = change.position.x
                                val delta = -dragAmount / size.height.coerceAtLeast(1)
                                if (x < size.width / 2f) {
                                    brightnessLevel = (brightnessLevel + delta * 1.4f).coerceIn(0.05f, 1f)
                                    activity?.window?.attributes = activity?.window?.attributes?.apply {
                                        screenBrightness = brightnessLevel
                                    }
                                    gestureHudText = "Brightness ${(brightnessLevel * 100).toInt()}%"
                                } else {
                                    val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                    val step = if (dragAmount < 0) 1 else -1
                                    if (kotlin.math.abs(dragAmount) > 12f) {
                                        val nextVol = (curVol + step).coerceIn(0, maxVolume)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                                        gestureHudText = "Volume ${(nextVol * 100) / maxVolume}%"
                                    }
                                }
                            }
                        )
                    }
                }
                .pointerInput(isLocked) {
                    if (!isLocked) {
                        detectHorizontalDragGestures(
                            onDragEnd = { gestureHudText = null },
                            onHorizontalDrag = { _, dragAmount ->
                                val deltaMs = (dragAmount * 120f).toLong()
                                controller.seekBy(deltaMs)
                                gestureHudText = if (deltaMs >= 0) "Seek +${deltaMs / 1000}s" else "Seek ${deltaMs / 1000}s"
                            }
                        )
                    }
                }
        )

        // Gesture feedback pill
        gestureHudText?.let { hud ->
            Surface(
                modifier = Modifier.align(Alignment.Center),
                shape = MaterialTheme.shapes.medium,
                color = Color.Black.copy(alpha = 0.72f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = when {
                            hud.contains("Brightness") -> Icons.Rounded.Brightness6
                            hud.contains("Volume") -> Icons.Rounded.VolumeUp
                            else -> Icons.Rounded.Speed
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(hud, color = Color.White, style = MaterialTheme.typography.titleMedium)
                }
            }
        }

        // Playback error / 4K codec fallback recovery card
        playbackError?.let { errorMessage ->
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
                    .widthIn(max = 420.dp)
                    .testTag("playback_error_card"),
                shape = RoundedCornerShape(20.dp),
                color = Color.Black.copy(alpha = 0.88f)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = "Playback error",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(40.dp)
                    )
                    Text(
                        text = "Playback Issue",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { controller.retryPlayback() },
                            modifier = Modifier.testTag("retry_playback_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retry")
                        }
                        Button(
                            onClick = launchExternalVlc,
                            modifier = Modifier.testTag("error_open_vlc_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open in VLC")
                        }
                    }
                }
            }
        }

        // VLC-inspired overlay controls
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f))
                    .safeDrawingPadding()
                    .padding(14.dp)
            ) {
                // Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = currentItem?.title ?: "MediaX Player",
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val badgeLabel = videoResolutionLabel ?: "Up to 4K"
                        Surface(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .testTag("video_quality_badge"),
                            shape = RoundedCornerShape(6.dp),
                            color = if (is4kVideo) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                Color.White.copy(alpha = 0.18f)
                            }
                        ) {
                            Text(
                                text = listOfNotNull(badgeLabel, videoCodecLabel).joinToString(" • "),
                                color = if (is4kVideo) MaterialTheme.colorScheme.onPrimary else Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (!isLocked) {
                        Box {
                            IconButton(onClick = { showSpeedMenu = true }) {
                                Icon(Icons.Rounded.Speed, contentDescription = "Playback speed", tint = Color.White)
                            }
                            DropdownMenu(expanded = showSpeedMenu, onDismissRequest = { showSpeedMenu = false }) {
                                listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                                    DropdownMenuItem(
                                        text = { Text("${spd}x" + if (spd == speed) " ✓" else "") },
                                        onClick = {
                                            controller.setPlaybackSpeed(spd)
                                            showSpeedMenu = false
                                        }
                                    )
                                }
                            }
                        }
                        IconButton(onClick = { showTracksDialog = true }) {
                            Icon(Icons.Rounded.Subtitles, contentDescription = "Quality, tracks & subtitles", tint = Color.White)
                        }
                        if (currentItem != null) {
                            IconButton(
                                onClick = launchExternalVlc,
                                modifier = Modifier.testTag("open_in_vlc_button")
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = "Open in VLC",
                                    tint = Color.White
                                )
                            }
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) {
                            IconButton(onClick = {
                                val params = PictureInPictureParams.Builder()
                                    .setAspectRatio(Rational(16, 9))
                                    .build()
                                activity.enterPictureInPictureMode(params)
                            }) {
                                Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = "Picture in Picture", tint = Color.White)
                            }
                        }
                    }
                    IconButton(onClick = { isLocked = !isLocked }) {
                        Icon(
                            imageVector = if (isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                            contentDescription = "Lock controls",
                            tint = Color.White
                        )
                    }
                }

                // Center playback controls (hidden while error card is displayed)
                if (!isLocked && playbackError == null) {
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { controller.seekBy(-10_000L) }) {
                            Icon(
                                Icons.Rounded.Replay10,
                                contentDescription = "Rewind 10 seconds",
                                tint = Color.White,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                        IconButton(onClick = { controller.togglePlayPause() }) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(48.dp)
                            )
                        }
                        IconButton(onClick = { controller.seekBy(10_000L) }) {
                            Icon(
                                Icons.Rounded.Forward10,
                                contentDescription = "Forward 10 seconds",
                                tint = Color.White,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                    }
                }

                // Bottom scrubber & resize toggle
                if (!isLocked) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                    ) {
                        val safeDuration = durationMs.coerceAtLeast(1L)
                        Slider(
                            value = positionMs.toFloat().coerceIn(0f, safeDuration.toFloat()),
                            onValueChange = { controller.seekTo(it.toLong()) },
                            valueRange = 0f..safeDuration.toFloat()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${formatTime(positionMs)} / ${formatTime(durationMs)} • ${speed}x",
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium
                            )
                            Row {
                                IconButton(onClick = { showTracksDialog = true }) {
                                    Icon(Icons.Rounded.Audiotrack, contentDescription = "Audio track", tint = Color.White)
                                }
                                IconButton(onClick = {
                                    resizeMode = when (resizeMode) {
                                        AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                        AspectRatioFrameLayout.RESIZE_MODE_FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    }
                                }) {
                                    Icon(Icons.Rounded.AspectRatio, contentDescription = "Aspect ratio", tint = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600
    val mins = (totalSec % 3600) / 60
    val secs = totalSec % 60
    return if (hrs > 0) String.format("%d:%02d:%02d", hrs, mins, secs) else String.format("%02d:%02d", mins, secs)
}
