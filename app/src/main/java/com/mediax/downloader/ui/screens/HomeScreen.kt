package com.mediax.downloader.ui.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material3.SwitchDefaults
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.ui.theme.BannerGoldAccent
import com.example.ui.theme.BannerNavyDeep
import com.example.ui.theme.BannerNavyMid
import com.example.ui.theme.BannerNeonBlue
import com.example.ui.theme.BannerNeonCyan
import com.example.ui.theme.BannerNeonMagenta
import com.example.ui.theme.BannerSubtleText
import com.example.ui.theme.BannerWhiteText
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldAccent
import com.mediax.downloader.data.DownloadTaskEntity
import com.mediax.downloader.data.DownloadTaskStatus
import com.mediax.downloader.domain.ExecutionRuntimeMode
import com.mediax.downloader.domain.ExtractionResult
import com.mediax.downloader.domain.InstallState
import com.mediax.downloader.domain.MediaXError
import com.mediax.downloader.runtime.RuntimeOverallStatus
import com.mediax.downloader.runtime.RuntimePackageId
import com.mediax.downloader.ui.DownloaderMode
import com.mediax.downloader.ui.MediaXViewModel
import com.mediax.downloader.ui.components.DiscoveredMediaCard
import com.mediax.downloader.ui.components.RunningProcessorsSection
import com.mediax.downloader.ui.components.RuntimeModeSwitcher
import com.mediax.downloader.ui.components.WebViewPageExplorerDialog

@Composable
fun HomeScreen(
    viewModel: MediaXViewModel,
    onOpenEngineManager: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val urlInput by viewModel.urlInput.collectAsStateWithLifecycle()
    val downloaderMode by viewModel.downloaderMode.collectAsStateWithLifecycle()
    val isPageExplorerOpen by viewModel.isPageExplorerOpen.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val extractionResult by viewModel.extractionResult.collectAsStateWithLifecycle()
    val videoConfigs by viewModel.videoConfigs.collectAsStateWithLifecycle()
    val uiError by viewModel.uiError.collectAsStateWithLifecycle()
    val runningProcessors by viewModel.runningProcessors.collectAsStateWithLifecycle()
    val activeDownloads by viewModel.activeDownloads.collectAsStateWithLifecycle()
    val termuxStatus by viewModel.termuxStatus.collectAsStateWithLifecycle()
    val ytDlpStatus by viewModel.ytDlpStatus.collectAsStateWithLifecycle()
    val ffmpegStatus by viewModel.ffmpegStatus.collectAsStateWithLifecycle()
    val isAdvancedMode by viewModel.isAdvancedMode.collectAsStateWithLifecycle()
    val executionRuntimeMode by viewModel.executionRuntimeMode.collectAsStateWithLifecycle()
    val runtimeUiState by viewModel.runtimeUiState.collectAsStateWithLifecycle()

    val nativeYtDlpPkg = runtimeUiState.packages.firstOrNull { it.packageId == RuntimePackageId.YTDLP }
    val isNativeReady = runtimeUiState.overallStatus == RuntimeOverallStatus.READY ||
        runtimeUiState.overallStatus == RuntimeOverallStatus.PARTIAL

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .testTag("home_screen_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // 1. Header: Logo, Name, active runtime status, yt-dlp status, Simple/Advanced mode switch
            item {
                val useNative = executionRuntimeMode == ExecutionRuntimeMode.NATIVE
                HomeHeaderSection(
                    runtimeMode = executionRuntimeMode,
                    isBackendConnected = if (useNative) isNativeReady else termuxStatus.isConnected,
                    isYtDlpReady = if (useNative) (nativeYtDlpPkg?.installedVersion != null) else ytDlpStatus.isReady,
                    ytDlpVersion = if (useNative) nativeYtDlpPkg?.installedVersion else ytDlpStatus.version,
                    isChecking = if (useNative) runtimeUiState.isBusy else (ytDlpStatus.state == InstallState.CHECKING),
                    isAdvancedMode = isAdvancedMode,
                    onToggleAdvanced = { viewModel.toggleAdvancedMode() },
                    onStatusClick = onOpenEngineManager
                )
            }

            // 2. Two-Mode Downloader Section (Single Video vs WebView Page Explorer)
            item {
                UrlInputSection(
                    mode = downloaderMode,
                    runtimeMode = executionRuntimeMode,
                    urlInput = urlInput,
                    isScanning = isScanning,
                    onModeChanged = viewModel::setDownloaderMode,
                    onRuntimeModeChanged = viewModel::setExecutionRuntimeMode,
                    onUrlChanged = viewModel::onUrlInputChanged,
                    onPasteClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                        if (!clip.isNullOrBlank()) {
                            viewModel.onUrlInputChanged(clip)
                        }
                    },
                    onClearClick = viewModel::clearUrl,
                    onScanClick = viewModel::scanWebpage,
                    onQuickDownloadClick = viewModel::quickDownload,
                    onOpenExplorerClick = { viewModel.openInPageExplorer(urlInput) }
                )
            }

            val needsPackageSetup = executionRuntimeMode == ExecutionRuntimeMode.TERMUX &&
                termuxStatus.isConnected &&
                (!ytDlpStatus.isReady || !ffmpegStatus.isReady || !termuxStatus.hasHtmlExtractorPackages)
            if (needsPackageSetup) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("package_setup_banner"),
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "HTML Video & Engine Packages",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                val missingList = buildList {
                                    if (!ytDlpStatus.isReady) add("yt-dlp")
                                    if (!ffmpegStatus.isReady) add("FFmpeg")
                                    if (!termuxStatus.hasHtmlExtractorPackages) add("bs4 + requests")
                                }.joinToString(", ")
                                Text(
                                    text = "Recommended missing packages: $missingList",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            FilledTonalButton(
                                onClick = {
                                    viewModel.requestMaintenance(com.mediax.downloader.ui.MaintenanceType.INSTALL_REQUIRED_PACKAGES)
                                    onOpenEngineManager()
                                },
                                modifier = Modifier.testTag("home_install_packages_button")
                            ) {
                                Text("Install")
                            }
                        }
                    }
                }
            }

            // Error Recovery Banner (when present)
            uiError?.let { error ->
                item {
                    ErrorRecoveryCard(
                        error = error,
                        isAdvancedMode = isAdvancedMode,
                        onOpenEngines = onOpenEngineManager,
                        onDismiss = viewModel::dismissError
                    )
                }
            }

            // 3. RUNNING PROCESSORS (Replaces Recent Discover Media)
            item {
                RunningProcessorsSection(processors = runningProcessors)
            }

            // 4. Discovered Media & Individual Resolution Selector
            val successResult = extractionResult as? ExtractionResult.Success
            if (successResult != null && successResult.items.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    successResult.isPlaylist -> "Discovered Playlist (${successResult.items.size})"
                                    successResult.items.size > 1 -> "Discovered Videos (${successResult.items.size})"
                                    else -> stringResource(R.string.section_discovered_media)
                                },
                                style = MaterialTheme.typography.titleLarge
                            )
                            successResult.collectionTitle?.let { title ->
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (successResult.items.size > 1) {
                            FilledTonalButton(
                                onClick = viewModel::downloadAllItems,
                                modifier = Modifier.testTag("download_all_discovered_button")
                            ) {
                                Text("Download All")
                            }
                        }
                    }
                }

                items(successResult.items, key = { it.entryId }) { item ->
                    val cfg = videoConfigs[item.entryId] ?: com.mediax.downloader.domain.VideoDownloadConfig(
                        entryId = item.entryId,
                        selectedResolution = item.availableResolutions.lastOrNull()
                            ?: com.mediax.downloader.domain.ResolutionOption.BEST_AVAILABLE
                    )
                    DiscoveredMediaCard(
                        item = item,
                        config = cfg,
                        isAdvancedMode = isAdvancedMode,
                        onConfigChange = { updated ->
                            viewModel.updateVideoConfig(item.entryId) { updated }
                        },
                        onDownloadClick = { viewModel.downloadItem(item) }
                    )
                }
            }

            // 5. Active Downloads Section
            if (activeDownloads.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.section_active_downloads),
                        style = MaterialTheme.typography.titleLarge
                    )
                }
                items(activeDownloads, key = { it.taskId }) { task ->
                    ActiveDownloadCard(
                        task = task,
                        onPause = { viewModel.pauseDownload(task.taskId) },
                        onResume = { viewModel.resumeOrRetryDownload(task.taskId) },
                        onCancel = { viewModel.cancelDownload(task.taskId) }
                    )
                }
            }
        }

        if (isPageExplorerOpen) {
            WebViewPageExplorerDialog(
                initialUrlOrQuery = urlInput,
                onExtractMetadata = { targetUrl ->
                    viewModel.scanSpecificUrl(targetUrl)
                },
                onMessage = viewModel::showSnackbar,
                onClose = { viewModel.setPageExplorerOpen(false) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeHeaderSection(
    runtimeMode: ExecutionRuntimeMode,
    isBackendConnected: Boolean,
    isYtDlpReady: Boolean,
    ytDlpVersion: String?,
    isChecking: Boolean,
    isAdvancedMode: Boolean,
    onToggleAdvanced: () -> Unit,
    onStatusClick: () -> Unit
) {
    val bannerBorderBrush = Brush.linearGradient(
        colors = listOf(BannerNeonCyan, BannerNeonBlue, BannerNeonMagenta)
    )
    val bannerBackgroundBrush = Brush.linearGradient(
        colors = listOf(BannerNavyDeep, BannerNavyMid, BannerNavyDeep)
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_hero_banner"),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = BannerNavyDeep),
        border = BorderStroke(2.dp, bannerBorderBrush),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(bannerBackgroundBrush)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                // Top bar: Engine identity badge + Simple/Advanced switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = BannerNeonBlue.copy(alpha = 0.28f),
                        border = BorderStroke(1.dp, BannerNeonCyan.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = stringResource(R.string.banner_engine_subtitle),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = BannerSubtleText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (isAdvancedMode) stringResource(R.string.mode_advanced) else stringResource(R.string.mode_simple),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isAdvancedMode) BannerNeonCyan else BannerSubtleText
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Switch(
                            checked = isAdvancedMode,
                            onCheckedChange = { onToggleAdvanced() },
                            modifier = Modifier.testTag("mode_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = BannerNavyDeep,
                                checkedTrackColor = BannerNeonCyan,
                                uncheckedThumbColor = BannerSubtleText,
                                uncheckedTrackColor = BannerNavyMid
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Centerpiece Hero Banner Content: Attached artwork + "Media Downloader" + Gold bolt motif + feature pills
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(96.dp)
                            .background(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        BannerNeonCyan.copy(alpha = 0.28f),
                                        BannerNeonMagenta.copy(alpha = 0.14f),
                                        BannerNavyDeep.copy(alpha = 0f)
                                    )
                                ),
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_mediax_icon_fg),
                            contentDescription = stringResource(R.string.banner_logo_desc),
                            modifier = Modifier
                                .size(90.dp)
                                .clip(MaterialTheme.shapes.medium),
                            contentScale = ContentScale.Fit
                        )
                    }

                    Spacer(modifier = Modifier.width(14.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.banner_brand_media),
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 25.sp,
                                lineHeight = 27.sp
                            ),
                            fontWeight = FontWeight.ExtraBold,
                            color = BannerWhiteText
                        )
                        Text(
                            text = stringResource(R.string.banner_brand_downloader),
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontSize = 21.sp,
                                lineHeight = 24.sp
                            ),
                            fontWeight = FontWeight.ExtraBold,
                            color = BannerGoldAccent
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        // Gold lightning divider mirroring the brand emblem
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(0.92f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(2.dp)
                                    .background(
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(BannerGoldAccent.copy(alpha = 0.1f), BannerGoldAccent)
                                        ),
                                        shape = CircleShape
                                    )
                            )
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = BannerGoldAccent,
                                modifier = Modifier
                                    .padding(horizontal = 6.dp)
                                    .size(16.dp)
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(2.dp)
                                    .background(
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(BannerGoldAccent, BannerGoldAccent.copy(alpha = 0.1f))
                                        ),
                                        shape = CircleShape
                                    )
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BannerMediaChip(
                                icon = Icons.Rounded.PlayCircle,
                                label = stringResource(R.string.banner_tag_video)
                            )
                            BannerMediaChip(
                                icon = Icons.Rounded.MusicNote,
                                label = stringResource(R.string.banner_tag_audio)
                            )
                            BannerMediaChip(
                                icon = Icons.Rounded.Image,
                                label = stringResource(R.string.banner_tag_photo)
                            )
                            BannerMediaChip(
                                icon = Icons.Rounded.Language,
                                label = stringResource(R.string.banner_tag_html)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusPill(
                        label = if (runtimeMode == ExecutionRuntimeMode.NATIVE) {
                            if (isBackendConnected) "Native Ready" else "Native Setup"
                        } else {
                            if (isBackendConnected) "Termux Connected" else "Termux Disconnected"
                        },
                        isHealthy = isBackendConnected,
                        isChecking = isChecking,
                        onClick = onStatusClick,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("termux_status_pill")
                    )
                    StatusPill(
                        label = when {
                            isChecking -> "Checking yt-dlp..."
                            isYtDlpReady -> "yt-dlp ${ytDlpVersion ?: "Ready"}"
                            else -> "yt-dlp Missing"
                        },
                        isHealthy = isYtDlpReady,
                        isChecking = isChecking,
                        onClick = onStatusClick,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ytdlp_status_pill")
                    )
                }
            }
        }
    }
}

@Composable
private fun BannerMediaChip(
    icon: ImageVector,
    label: String
) {
    Surface(
        shape = CircleShape,
        color = BannerNeonBlue.copy(alpha = 0.25f),
        border = BorderStroke(1.dp, BannerNeonCyan.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = BannerGoldAccent,
                modifier = Modifier.size(12.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = BannerWhiteText,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    isHealthy: Boolean,
    isChecking: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = when {
        isChecking -> ElectricCyan
        isHealthy -> EmeraldAccent
        else -> CrimsonError
    }
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.small,
        color = accent.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Terminal,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun UrlInputSection(
    mode: DownloaderMode,
    runtimeMode: ExecutionRuntimeMode,
    urlInput: String,
    isScanning: Boolean,
    onModeChanged: (DownloaderMode) -> Unit,
    onRuntimeModeChanged: (ExecutionRuntimeMode) -> Unit,
    onUrlChanged: (String) -> Unit,
    onPasteClick: () -> Unit,
    onClearClick: () -> Unit,
    onScanClick: () -> Unit,
    onQuickDownloadClick: () -> Unit,
    onOpenExplorerClick: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Runtime Backend Switcher (Termux vs Bundled Native Runtime)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.runtime_mode_label),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = runtimeMode.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            RuntimeModeSwitcher(
                selectedMode = runtimeMode,
                onModeSelected = onRuntimeModeChanged,
                testTagPrefix = "home_runtime_switch"
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Two-mode Downloader Selector
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    DownloaderModeTab(
                        selected = mode == DownloaderMode.SINGLE_VIDEO,
                        icon = Icons.Rounded.Videocam,
                        label = "Single Video",
                        onClick = { onModeChanged(DownloaderMode.SINGLE_VIDEO) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("single_video_mode_tab")
                    )
                    DownloaderModeTab(
                        selected = mode == DownloaderMode.PAGE_EXPLORER,
                        icon = Icons.Rounded.Explore,
                        label = "Page Explorer",
                        onClick = { onModeChanged(DownloaderMode.PAGE_EXPLORER) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("page_explorer_mode_tab")
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (mode == DownloaderMode.SINGLE_VIDEO) {
                Text(
                    text = "Paste a direct video link to fetch metadata or download quickly.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    text = "1. Browse page in WebView  →  2. Find videos  →  3. Extract metadata & download",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = urlInput,
                onValueChange = onUrlChanged,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("url_input_field"),
                placeholder = {
                    Text(
                        if (mode == DownloaderMode.SINGLE_VIDEO) {
                            "Paste single video or audio URL"
                        } else {
                            "Enter webpage URL or search keywords"
                        }
                    )
                },
                singleLine = false,
                maxLines = 3,
                shape = MaterialTheme.shapes.medium,
                trailingIcon = {
                    if (urlInput.isNotEmpty()) {
                        IconButton(
                            onClick = onClearClick,
                            modifier = Modifier.testTag("clear_url_button")
                        ) {
                            Icon(Icons.Rounded.Clear, contentDescription = stringResource(R.string.action_clear))
                        }
                    }
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onPasteClick,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("paste_url_button"),
                    shape = MaterialTheme.shapes.small
                ) {
                    Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_paste))
                }
                OutlinedButton(
                    onClick = onClearClick,
                    enabled = urlInput.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("clear_action_button"),
                    shape = MaterialTheme.shapes.small
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_clear))
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (mode == DownloaderMode.SINGLE_VIDEO) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onScanClick,
                        enabled = !isScanning,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("scan_webpage_button"),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        if (isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Get Metadata")
                    }

                    FilledTonalButton(
                        onClick = onQuickDownloadClick,
                        enabled = !isScanning,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_download_button"),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_quick_download))
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onOpenExplorerClick,
                        modifier = Modifier
                            .weight(1.25f)
                            .testTag("open_page_explorer_button"),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Icon(Icons.Rounded.Explore, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Explore Page")
                    }

                    FilledTonalButton(
                        onClick = onScanClick,
                        enabled = !isScanning,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("scan_webpage_button"),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        if (isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Scan URL")
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloaderModeTab(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ErrorRecoveryCard(
    error: MediaXError,
    isAdvancedMode: Boolean,
    onOpenEngines: () -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("error_recovery_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = "Error",
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = error.type.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Dismiss error")
                }
            }

            Text(
                text = error.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Recovery: ${error.recoveryAction}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )

            if (isAdvancedMode && !error.technicalDetails.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                ) {
                    Text(
                        text = error.technicalDetails.take(4000),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = onOpenEngines,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary)
                ) {
                    Text("Open Engine Manager")
                }
            }
        }
    }
}

@Composable
private fun ActiveDownloadCard(
    task: DownloadTaskEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit
) {
    val isPaused = task.status == DownloadTaskStatus.PAUSED.name
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("active_download_card_${task.taskId}"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    modifier = Modifier
                        .size(width = 76.dp, height = 52.dp)
                        .clip(MaterialTheme.shapes.small),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    if (!task.thumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = task.thumbnailUrl,
                            contentDescription = task.title,
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = task.title,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${task.resolutionLabel} • ${task.containerExt.uppercase()} • ${task.status}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (isPaused) {
                    IconButton(onClick = onResume) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume download")
                    }
                } else {
                    IconButton(onClick = onPause) {
                        Icon(Icons.Rounded.Pause, contentDescription = "Pause download")
                    }
                }
                IconButton(onClick = onCancel) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cancel download")
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            val pct = task.progressPercent
            if (pct != null) {
                LinearProgressIndicator(
                    progress = { (pct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                    strokeCap = StrokeCap.Round
                )
            } else if (!isPaused) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                    strokeCap = StrokeCap.Round
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val pctText = pct?.let { String.format("%.1f%%", it) } ?: if (isPaused) "Paused" else "Working..."
                Text(
                    text = pctText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val telemetry = listOfNotNull(
                    task.speedText,
                    task.etaText?.let { "ETA $it" }
                ).joinToString(" • ")
                if (telemetry.isNotBlank()) {
                    Text(
                        text = telemetry,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }
    }
}
