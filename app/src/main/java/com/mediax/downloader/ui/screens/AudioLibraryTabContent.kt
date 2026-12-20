package com.mediax.downloader.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.mediax.downloader.data.AudioLibraryExtractor
import com.mediax.downloader.data.MediaLibraryEntity

@Composable
fun AudioLibraryTabContent(
    allLibraryItems: List<MediaLibraryEntity>,
    unlockedAudioItems: List<MediaLibraryEntity>,
    extractableVideos: List<MediaLibraryEntity>,
    skippedLockedVideoCount: Int,
    isExtracting: Boolean,
    onPlayAll: () -> Unit,
    onPlayItem: (MediaLibraryEntity) -> Unit,
    onExtractSelectedVideos: (Set<String>) -> Unit,
    onExtractAllUnlocked: () -> Unit,
    onSaveToGallery: (MediaLibraryEntity) -> Unit,
    onRemoveAudio: (MediaLibraryEntity) -> Unit
) {
    var showPickerDialog by remember { mutableStateOf(false) }

    if (showPickerDialog) {
        SelectUnlockedVideosDialog(
            videos = extractableVideos,
            onDismiss = { showPickerDialog = false },
            onConfirm = { selectedIds ->
                showPickerDialog = false
                if (selectedIds.isNotEmpty()) {
                    onExtractSelectedVideos(selectedIds)
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("audio_library_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("audio_library_header_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.secondaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LibraryMusic,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Audio Library (Unlocked Only)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = buildString {
                                    append("${unlockedAudioItems.size} audio track(s) ready")
                                    if (skippedLockedVideoCount > 0) {
                                        append(" • $skippedLockedVideoCount locked excluded")
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isExtracting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp
                            )
                        }
                    }

                    Text(
                        text = "Original videos stay safe in Library. Selected unlocked videos are extracted or played here as audio-only.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (unlockedAudioItems.isNotEmpty()) {
                            Button(
                                onClick = onPlayAll,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("play_all_audio_button")
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Play All")
                            }
                        }
                        FilledTonalButton(
                            onClick = { showPickerDialog = true },
                            enabled = extractableVideos.isNotEmpty() && !isExtracting,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("add_unlocked_videos_button")
                        ) {
                            Icon(Icons.Rounded.PlaylistAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                if (extractableVideos.isNotEmpty()) "Pick Videos (${extractableVideos.size})"
                                else "All Added"
                            )
                        }
                    }

                    if (extractableVideos.size > 1) {
                        OutlinedButton(
                            onClick = onExtractAllUnlocked,
                            enabled = !isExtracting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("extract_all_unlocked_button")
                        ) {
                            Icon(Icons.Rounded.Audiotrack, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Extract Audio from All ${extractableVideos.size} Unlocked Videos")
                        }
                    }
                }
            }
        }

        if (unlockedAudioItems.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("empty_audio_library_card"),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Audiotrack,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(48.dp)
                        )
                        Text(
                            text = "Your Audio Library Is Empty",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = if (extractableVideos.isNotEmpty()) {
                                "Tap 'Pick Videos' above to extract audio from your unlocked songs. Locked videos are never included."
                            } else {
                                "Download songs or unlock videos in Library, then add them here for audio-only playback."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(unlockedAudioItems, key = { "audio_${it.id}" }) { item ->
                val isLinked = AudioLibraryExtractor.isLinkedAudioCopy(item, allLibraryItems)
                AudioLibraryItemCard(
                    item = item,
                    isLinkedAudioOnly = isLinked,
                    onPlay = { onPlayItem(item) },
                    onSaveToGallery = { onSaveToGallery(item) },
                    onRemove = { onRemoveAudio(item) }
                )
            }
        }
    }
}

@Composable
private fun AudioLibraryItemCard(
    item: MediaLibraryEntity,
    isLinkedAudioOnly: Boolean,
    onPlay: () -> Unit,
    onSaveToGallery: () -> Unit,
    onRemove: () -> Unit
) {
    val sizeMb = item.fileSizeBytes / (1024.0 * 1024.0)
    val durationText = if (item.durationSeconds > 0) {
        String.format("%d:%02d", item.durationSeconds / 60, item.durationSeconds % 60)
    } else "--:--"

    Card(
        onClick = onPlay,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("audio_library_item_${item.id}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp)),
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                if (!item.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = item.thumbnailUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Audiotrack,
                            contentDescription = item.title,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = when {
                                isLinkedAudioOnly -> "AUDIO ONLY"
                                item.sourceMediaId != null -> "EXTRACTED ${item.containerExt.uppercase()}"
                                else -> item.containerExt.uppercase()
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                    Text(
                        text = "$durationText • ${String.format("%.1f MB", sizeMb)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!isLinkedAudioOnly && !item.savedToGallery) {
                IconButton(onClick = onSaveToGallery) {
                    Icon(
                        imageVector = Icons.Rounded.SaveAlt,
                        contentDescription = "Save audio to Gallery",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(
                onClick = onPlay,
                modifier = Modifier.testTag("play_audio_item_${item.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Play audio",
                    tint = MaterialTheme.colorScheme.secondary
                )
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.testTag("remove_audio_item_${item.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Remove from Audio Library",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun SelectUnlockedVideosDialog(
    videos: List<MediaLibraryEntity>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit
) {
    var selectedIds by remember(videos) { mutableStateOf(videos.mapTo(mutableSetOf()) { it.id }) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select Unlocked Videos") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Only unlocked videos are listed. Original videos remain intact in Library.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(videos, key = { it.id }) { video ->
                        val checked = video.id in selectedIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable {
                                    selectedIds = selectedIds.toMutableSet().apply {
                                        if (checked) remove(video.id) else add(video.id)
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    selectedIds = selectedIds.toMutableSet().apply {
                                        if (isChecked) add(video.id) else remove(video.id)
                                    }
                                }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = video.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${video.resolutionLabel} • ${video.containerExt.uppercase()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedIds) },
                enabled = selectedIds.isNotEmpty(),
                modifier = Modifier.testTag("confirm_extract_selected_button")
            ) {
                Text("Add (${selectedIds.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
