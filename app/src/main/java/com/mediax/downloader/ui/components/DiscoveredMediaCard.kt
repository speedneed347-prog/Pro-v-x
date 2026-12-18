package com.mediax.downloader.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.mediax.downloader.domain.DiscoveredMediaItem
import com.mediax.downloader.domain.OutputContainer
import com.mediax.downloader.domain.ResolutionOption
import com.mediax.downloader.domain.StreamMode
import com.mediax.downloader.domain.VideoDownloadConfig

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiscoveredMediaCard(
    item: DiscoveredMediaItem,
    config: VideoDownloadConfig,
    isAdvancedMode: Boolean,
    onConfigChange: (VideoDownloadConfig) -> Unit,
    onDownloadClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showCustomFormatMenu by remember { mutableStateOf(false) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("discovered_media_card_${item.entryId}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier
                        .size(width = 104.dp, height = 64.dp)
                        .clip(MaterialTheme.shapes.small),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    if (!item.thumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = item.thumbnailUrl,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (item.isAudioOnlySource) Icons.Rounded.Audiotrack else Icons.Rounded.Movie,
                                contentDescription = item.title,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val durationText = item.durationSeconds?.let { dur ->
                        String.format("%d:%02d", dur / 60, dur % 60)
                    } ?: if (item.isLive) "LIVE" else "Stream"
                    Text(
                        text = "${item.extractor} • $durationText • ${item.streamProtocolSummary}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Stream Mode Selector
            Text(
                text = "Stream Mode",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StreamMode.entries.forEach { mode ->
                    val enabled = when (mode) {
                        StreamMode.VIDEO_AUDIO -> item.hasVideoStreams
                        StreamMode.VIDEO_ONLY -> item.hasVideoStreams
                        StreamMode.AUDIO_ONLY -> item.hasAudioStreams
                    }
                    if (enabled) {
                        FilterChip(
                            selected = config.streamMode == mode,
                            onClick = {
                                val nextContainer = if (mode == StreamMode.AUDIO_ONLY && !config.container.isAudioOnly) {
                                    OutputContainer.M4A
                                } else if (mode != StreamMode.AUDIO_ONLY && config.container.isAudioOnly) {
                                    OutputContainer.MP4
                                } else config.container
                                onConfigChange(
                                    config.copy(
                                        streamMode = mode,
                                        container = nextContainer,
                                        customFormatId = null
                                    )
                                )
                            },
                            label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
            }

            // Individual Resolution Selector (only real resolutions extracted from yt-dlp)
            if (config.streamMode != StreamMode.AUDIO_ONLY && item.availableResolutions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.HighQuality,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Available Resolutions (yt-dlp)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item.availableResolutions.forEach { res ->
                        FilterChip(
                            selected = config.selectedResolution == res && config.customFormatId == null,
                            onClick = {
                                onConfigChange(
                                    config.copy(
                                        selectedResolution = res,
                                        customFormatId = null
                                    )
                                )
                            },
                            label = { Text(res.label, style = MaterialTheme.typography.labelMedium) },
                            modifier = Modifier.testTag("res_chip_${item.entryId}_${res.label}")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Output Container Selector
            Text(
                text = "Container Format",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            val containers = if (config.streamMode == StreamMode.AUDIO_ONLY) {
                OutputContainer.audioContainers
            } else {
                OutputContainer.videoContainers
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                containers.forEach { container ->
                    FilterChip(
                        selected = config.container == container,
                        onClick = { onConfigChange(config.copy(container = container)) },
                        label = { Text(container.label, style = MaterialTheme.typography.labelMedium) }
                    )
                }
            }

            if (isAdvancedMode && item.formats.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Box {
                    OutlinedButton(
                        onClick = { showCustomFormatMenu = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = config.customFormatId?.let { id ->
                                "Custom format: ${item.formats.firstOrNull { it.formatId == id }?.summaryLabel ?: id}"
                            } ?: "Select Custom yt-dlp Format ID (${item.formats.size} formats)",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.Rounded.ExpandMore, contentDescription = "Expand formats")
                    }
                    DropdownMenu(
                        expanded = showCustomFormatMenu,
                        onDismissRequest = { showCustomFormatMenu = false }
                    ) {
                        item.formats.forEach { fmt ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = fmt.summaryLabel,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                },
                                onClick = {
                                    showCustomFormatMenu = false
                                    onConfigChange(config.copy(customFormatId = fmt.formatId))
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = onDownloadClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("download_item_button_${item.entryId}"),
                shape = MaterialTheme.shapes.medium
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                val label = if (config.streamMode == StreamMode.AUDIO_ONLY) {
                    "Download Audio (${config.container.label})"
                } else {
                    "Download ${config.selectedResolution.label} ${config.container.label}"
                }
                Text(text = label, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
