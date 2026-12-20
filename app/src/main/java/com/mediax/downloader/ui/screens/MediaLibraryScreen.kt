package com.mediax.downloader.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pattern
import androidx.compose.material.icons.rounded.Pin
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.mediax.downloader.data.AudioLibraryExtractor
import com.mediax.downloader.data.DownloadTaskEntity
import com.mediax.downloader.data.DownloadTaskStatus
import com.mediax.downloader.data.LibraryMediaType
import com.mediax.downloader.data.MediaLibraryEntity
import com.mediax.downloader.domain.LockLayer
import com.mediax.downloader.domain.LockType
import com.mediax.downloader.domain.MediaLockState
import com.mediax.downloader.ui.MediaXViewModel
import com.mediax.downloader.ui.components.LockSettingsDialog
import com.mediax.downloader.ui.components.LockSetupDialog
import com.mediax.downloader.ui.components.LockVerificationDialog

enum class LibraryFilter(val label: String) {
    ALL("All"),
    VIDEO("Video"),
    AUDIO("Audio")
}

private sealed class PendingVerificationAction {
    data class PlayItem(val item: MediaLibraryEntity) : PendingVerificationAction()
    data class UnlockItem(val item: MediaLibraryEntity) : PendingVerificationAction()
    data object OpenLockedTab : PendingVerificationAction()
    data object OpenHiddenVault : PendingVerificationAction()
    data object DisablePrimaryLock : PendingVerificationAction()
    data class SetupHiddenVault(val initialType: LockType) : PendingVerificationAction()
}

private data class PendingSetupRequest(
    val layer: LockLayer,
    val initialType: LockType = LockType.PIN,
    val lockItemAfter: MediaLibraryEntity? = null,
    val hideItemAfter: MediaLibraryEntity? = null
)

@Composable
fun MediaLibraryScreen(
    viewModel: MediaXViewModel,
    onOpenVideoPlayer: () -> Unit,
    onOpenAudioPlayer: () -> Unit,
    modifier: Modifier = Modifier
) {
    val libraryItems by viewModel.mediaLibrary.collectAsStateWithLifecycle()
    val historyItems by viewModel.downloadHistory.collectAsStateWithLifecycle()
    val lockState by viewModel.mediaLockState.collectAsStateWithLifecycle()
    val isExtractingAudio by viewModel.isExtractingAudio.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var pendingDeleteItem by remember { mutableStateOf<MediaLibraryEntity?>(null) }

    var showLockSettings by remember { mutableStateOf(false) }
    var pendingSetup by remember { mutableStateOf<PendingSetupRequest?>(null) }
    var pendingVerify by remember { mutableStateOf<PendingVerificationAction?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.relockVault()
        }
    }

    val visibleLibraryItems = remember(libraryItems) {
        AudioLibraryExtractor.filterMainLibraryItems(libraryItems)
    }
    val lockedVisibleItems = remember(libraryItems) { libraryItems.filter { it.isLocked && !it.isHidden } }
    val hiddenVaultItems = remember(libraryItems) { libraryItems.filter { it.isHidden } }
    val lockedTabCount = lockedVisibleItems.size + hiddenVaultItems.size
    val unlockedAudioLibraryItems = remember(libraryItems) {
        AudioLibraryExtractor.filterUnlockedAudioLibrary(libraryItems)
    }
    val extractableUnlockedVideos = remember(libraryItems) {
        AudioLibraryExtractor.filterExtractableUnlockedVideos(libraryItems)
    }
    val existingAudioSourceIds = remember(libraryItems) {
        AudioLibraryExtractor.existingAudioSourceIds(libraryItems)
    }
    val skippedLockedVideoCount = remember(libraryItems) {
        libraryItems.count { it.mediaType == LibraryMediaType.VIDEO.name && (it.isLocked || it.isHidden) }
    }

    val filteredLibrary = remember(visibleLibraryItems, filter, searchQuery) {
        visibleLibraryItems.filter { item ->
            val matchesFilter = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.VIDEO -> item.mediaType == LibraryMediaType.VIDEO.name
                LibraryFilter.AUDIO -> item.mediaType == LibraryMediaType.AUDIO.name
            }
            val matchesSearch = searchQuery.isBlank() ||
                item.title.contains(searchQuery, ignoreCase = true) ||
                item.containerExt.contains(searchQuery, ignoreCase = true)
            matchesFilter && matchesSearch
        }
    }

    fun requestPlayItem(item: MediaLibraryEntity) {
        if ((item.isLocked || item.isHidden) && lockState.isPrimaryEnabled && !lockState.isPrimaryUnlocked) {
            pendingVerify = PendingVerificationAction.PlayItem(item)
        } else if (item.isHidden && lockState.isPrimaryEnabled && !lockState.isHiddenUnlocked) {
            pendingVerify = PendingVerificationAction.OpenHiddenVault
        } else {
            viewModel.playMediaItem(
                item = item,
                onOpenVideo = onOpenVideoPlayer,
                onOpenAudio = onOpenAudioPlayer
            )
        }
    }

    fun requestToggleLock(item: MediaLibraryEntity) {
        if (!lockState.isPrimaryEnabled) {
            pendingSetup = PendingSetupRequest(
                layer = LockLayer.PRIMARY,
                initialType = LockType.PIN,
                lockItemAfter = item
            )
        } else if (item.isLocked) {
            if (lockState.isPrimaryUnlocked) {
                viewModel.setMediaLocked(item, false)
            } else {
                pendingVerify = PendingVerificationAction.UnlockItem(item)
            }
        } else {
            viewModel.setMediaLocked(item, true)
        }
    }

    fun requestToggleHide(item: MediaLibraryEntity) {
        if (!lockState.isPrimaryEnabled) {
            pendingSetup = PendingSetupRequest(
                layer = LockLayer.PRIMARY,
                initialType = LockType.PIN,
                hideItemAfter = item
            )
        } else {
            viewModel.setMediaHidden(item, !item.isHidden)
        }
    }

    // Delete Confirmation Dialog
    pendingDeleteItem?.let { item ->
        val isExtractedAudioCopy = item.mediaType == LibraryMediaType.AUDIO.name && !item.sourceMediaId.isNullOrBlank()
        AlertDialog(
            onDismissRequest = { pendingDeleteItem = null },
            title = { Text(if (isExtractedAudioCopy) "Remove from Audio Library?" else "Delete Media File?") },
            text = {
                Text(
                    if (isExtractedAudioCopy) {
                        "This removes '${item.title}' from the Audio Library only. Your original video remains untouched in Library."
                    } else {
                        "This permanently deletes '${item.title}' from MediaX private storage. Saved Gallery copies are untouched."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteLibraryItem(item)
                        pendingDeleteItem = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_delete_media_button")
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteItem = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Lock Settings Dialog
    if (showLockSettings) {
        LockSettingsDialog(
            lockState = lockState,
            hiddenCount = hiddenVaultItems.size,
            lockedCount = lockedVisibleItems.size,
            onSetupLayer = { layer, type ->
                showLockSettings = false
                if (layer == LockLayer.HIDDEN_VAULT && lockState.isPrimaryEnabled && !lockState.isPrimaryUnlocked) {
                    pendingVerify = PendingVerificationAction.SetupHiddenVault(type)
                } else {
                    pendingSetup = PendingSetupRequest(layer = layer, initialType = type)
                }
            },
            onDisablePrimaryLock = {
                showLockSettings = false
                pendingVerify = PendingVerificationAction.DisablePrimaryLock
            },
            onDisableHiddenSecondLock = {
                viewModel.disableHiddenVaultSecondLock()
            },
            onLockVaultNow = {
                viewModel.relockVault()
                showLockSettings = false
            },
            onDismiss = { showLockSettings = false }
        )
    }

    // Lock Setup Dialog (PIN / Pattern)
    pendingSetup?.let { req ->
        LockSetupDialog(
            layer = req.layer,
            initialType = req.initialType,
            onDismiss = { pendingSetup = null },
            onSave = { chosenType, secret ->
                viewModel.saveLockCredential(req.layer, chosenType, secret) {
                    req.lockItemAfter?.let { viewModel.setMediaLocked(it, true) }
                    req.hideItemAfter?.let { viewModel.setMediaHidden(it, true) }
                }
                pendingSetup = null
            }
        )
    }

    // Lock Verification Dialog (Layer 1 & Layer 2)
    pendingVerify?.let { action ->
        val isLayerTwo = action is PendingVerificationAction.OpenHiddenVault
        val effectiveType = if (isLayerTwo) lockState.effectiveHiddenLockType else lockState.primaryLockType
        val title = when (action) {
            is PendingVerificationAction.PlayItem -> "Unlock Media to Play"
            is PendingVerificationAction.UnlockItem -> "Verify to Unlock Media"
            PendingVerificationAction.OpenLockedTab -> "Unlock Locked Media"
            PendingVerificationAction.OpenHiddenVault -> "Layer 2 • Hidden Vault"
            PendingVerificationAction.DisablePrimaryLock -> "Verify to Turn Off Lock"
            is PendingVerificationAction.SetupHiddenVault -> "Verify Layer 1 First"
        }
        val subtitle = when (action) {
            is PendingVerificationAction.PlayItem -> "Enter your ${effectiveType.label.lowercase()} to play '${action.item.title}'"
            is PendingVerificationAction.UnlockItem -> "Enter your ${effectiveType.label.lowercase()} to remove lock from this item"
            PendingVerificationAction.OpenLockedTab -> "Enter your Layer 1 ${effectiveType.label.lowercase()}"
            PendingVerificationAction.OpenHiddenVault -> if (lockState.hasSeparateHiddenLock) {
                "Enter your separate Hidden Vault ${effectiveType.label.lowercase()}"
            } else {
                "Re-verify your ${effectiveType.label.lowercase()} to reveal hidden media"
            }
            PendingVerificationAction.DisablePrimaryLock -> "Turning off lock will unlock and unhide all protected media."
            is PendingVerificationAction.SetupHiddenVault -> "Confirm Layer 1 before configuring a separate Hidden Vault lock."
        }
        val verifyLayer = if (isLayerTwo) LockLayer.HIDDEN_VAULT else LockLayer.PRIMARY
        val unlockSession = action is PendingVerificationAction.OpenLockedTab ||
            action is PendingVerificationAction.OpenHiddenVault ||
            action is PendingVerificationAction.SetupHiddenVault

        LockVerificationDialog(
            title = title,
            subtitle = subtitle,
            lockType = effectiveType,
            isLayerTwo = isLayerTwo,
            onVerify = { secret, callback ->
                viewModel.verifyLockCredential(verifyLayer, secret, unlockVaultSession = unlockSession, onResult = callback)
            },
            onSuccess = {
                val completed = pendingVerify
                pendingVerify = null
                when (completed) {
                    is PendingVerificationAction.PlayItem -> {
                        viewModel.playMediaItem(
                            item = completed.item,
                            onOpenVideo = onOpenVideoPlayer,
                            onOpenAudio = onOpenAudioPlayer
                        )
                    }
                    is PendingVerificationAction.UnlockItem -> {
                        viewModel.setMediaLocked(completed.item, false)
                    }
                    PendingVerificationAction.OpenLockedTab -> {
                        selectedTab = 2
                    }
                    PendingVerificationAction.OpenHiddenVault -> Unit
                    PendingVerificationAction.DisablePrimaryLock -> {
                        viewModel.disablePrimaryLock()
                    }
                    is PendingVerificationAction.SetupHiddenVault -> {
                        pendingSetup = PendingSetupRequest(
                            layer = LockLayer.HIDDEN_VAULT,
                            initialType = completed.initialType
                        )
                    }
                    null -> Unit
                }
            },
            onDismiss = { pendingVerify = null }
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.library_title),
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = "${visibleLibraryItems.size} visible" +
                            if (lockedTabCount > 0) " • $lockedTabCount protected" else " • Private storage",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        onClick = { showLockSettings = true },
                        shape = CircleShape,
                        color = if (lockState.isPrimaryEnabled) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        border = BorderStroke(
                            1.dp,
                            if (lockState.isPrimaryEnabled) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                            }
                        ),
                        modifier = Modifier.testTag("library_lock_settings_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (lockState.isPrimaryEnabled) Icons.Rounded.Shield else Icons.Rounded.LockOpen,
                                contentDescription = stringResource(R.string.lock_settings_desc),
                                tint = if (lockState.isPrimaryEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when (lockState.primaryLockType) {
                                    LockType.NONE -> "Lock Off"
                                    LockType.PIN -> "PIN"
                                    LockType.PATTERN -> "Pattern"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (lockState.isPrimaryEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (visibleLibraryItems.any { !it.savedToGallery && !it.isLocked }) {
                        FilledTonalButton(
                            onClick = viewModel::saveAllToGallery,
                            modifier = Modifier.testTag("save_all_gallery_button")
                        ) {
                            Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Save")
                        }
                    }
                }
            }

            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Library (${visibleLibraryItems.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.testTag("tab_library")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        Text(
                            "${stringResource(R.string.tab_audio_library)} (${unlockedAudioLibraryItems.size})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("tab_audio_library")
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = {
                        selectedTab = 2
                        if (lockState.isPrimaryEnabled && !lockState.isPrimaryUnlocked) {
                            pendingVerify = PendingVerificationAction.OpenLockedTab
                        }
                    },
                    text = { Text("Locked ($lockedTabCount)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.testTag("tab_locked_media")
                )
                Tab(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    text = { Text("History (${historyItems.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.testTag("tab_history")
                )
            }

            when (selectedTab) {
                0 -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("media_library_list"),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("Search downloaded videos & audio") },
                                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                                singleLine = true,
                                shape = MaterialTheme.shapes.medium
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                LibraryFilter.entries.forEach { f ->
                                    FilterChip(
                                        selected = filter == f,
                                        onClick = { filter = f },
                                        label = { Text(f.label) }
                                    )
                                }
                            }
                        }

                        if (filteredLibrary.isEmpty()) {
                            item {
                                EmptyLibraryCard()
                            }
                        } else {
                            items(filteredLibrary, key = { it.id }) { item ->
                                val showMasked = item.isLocked && lockState.isPrimaryEnabled && !lockState.isPrimaryUnlocked
                                val canExtractAudio = item.mediaType == LibraryMediaType.VIDEO.name &&
                                    !item.isLocked && !item.isHidden
                                val alreadyInAudioLibrary = item.id in existingAudioSourceIds
                                LibraryItemCard(
                                    item = item,
                                    isMasked = showMasked,
                                    canExtractToAudio = canExtractAudio,
                                    isAlreadyInAudioLibrary = alreadyInAudioLibrary,
                                    onExtractToAudio = { viewModel.extractVideoToAudioLibrary(item) },
                                    onPlay = { requestPlayItem(item) },
                                    onToggleLock = { requestToggleLock(item) },
                                    onToggleHide = { requestToggleHide(item) },
                                    onSaveToGallery = { viewModel.saveToGallery(item) },
                                    onDelete = { pendingDeleteItem = item }
                                )
                            }
                        }
                    }
                }

                1 -> {
                    AudioLibraryTabContent(
                        allLibraryItems = libraryItems,
                        unlockedAudioItems = unlockedAudioLibraryItems,
                        extractableVideos = extractableUnlockedVideos,
                        skippedLockedVideoCount = skippedLockedVideoCount,
                        isExtracting = isExtractingAudio,
                        onPlayAll = {
                            viewModel.playAudioLibraryQueue(
                                audioItems = unlockedAudioLibraryItems,
                                onOpenAudio = onOpenAudioPlayer
                            )
                        },
                        onPlayItem = { audioItem ->
                            viewModel.playAudioLibraryQueue(
                                audioItems = unlockedAudioLibraryItems,
                                startItem = audioItem,
                                onOpenAudio = onOpenAudioPlayer
                            )
                        },
                        onExtractSelectedVideos = { ids ->
                            viewModel.extractUnlockedVideosToAudioLibrary(ids)
                        },
                        onExtractAllUnlocked = {
                            viewModel.extractUnlockedVideosToAudioLibrary(null)
                        },
                        onSaveToGallery = viewModel::saveToGallery,
                        onRemoveAudio = { pendingDeleteItem = it }
                    )
                }

                2 -> {
                    LockedVaultTabContent(
                        lockState = lockState,
                        lockedItems = lockedVisibleItems,
                        hiddenItems = hiddenVaultItems,
                        onSetupPrimary = { type ->
                            pendingSetup = PendingSetupRequest(layer = LockLayer.PRIMARY, initialType = type)
                        },
                        onUnlockPrimary = {
                            pendingVerify = PendingVerificationAction.OpenLockedTab
                        },
                        onUnlockHiddenVault = {
                            pendingVerify = PendingVerificationAction.OpenHiddenVault
                        },
                        onSetupHiddenSecondLock = { type ->
                            pendingSetup = PendingSetupRequest(layer = LockLayer.HIDDEN_VAULT, initialType = type)
                        },
                        onLockVaultNow = viewModel::relockVault,
                        onLockHiddenOnly = viewModel::relockHiddenVaultOnly,
                        onPlay = ::requestPlayItem,
                        onToggleLock = ::requestToggleLock,
                        onToggleHide = ::requestToggleHide,
                        onSaveToGallery = viewModel::saveToGallery,
                        onDelete = { pendingDeleteItem = it }
                    )
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("download_history_list"),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (historyItems.isEmpty()) {
                            item {
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Rounded.History, contentDescription = null)
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text("No download history yet.")
                                    }
                                }
                            }
                        } else {
                            items(historyItems, key = { it.taskId }) { task ->
                                HistoryTaskCard(
                                    task = task,
                                    onRetry = { viewModel.resumeOrRetryDownload(task.taskId) },
                                    onDelete = { viewModel.deleteHistoryItem(task.taskId) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LockedVaultTabContent(
    lockState: MediaLockState,
    lockedItems: List<MediaLibraryEntity>,
    hiddenItems: List<MediaLibraryEntity>,
    onSetupPrimary: (LockType) -> Unit,
    onUnlockPrimary: () -> Unit,
    onUnlockHiddenVault: () -> Unit,
    onSetupHiddenSecondLock: (LockType) -> Unit,
    onLockVaultNow: () -> Unit,
    onLockHiddenOnly: () -> Unit,
    onPlay: (MediaLibraryEntity) -> Unit,
    onToggleLock: (MediaLibraryEntity) -> Unit,
    onToggleHide: (MediaLibraryEntity) -> Unit,
    onSaveToGallery: (MediaLibraryEntity) -> Unit,
    onDelete: (MediaLibraryEntity) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("locked_vault_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!lockState.isPrimaryEnabled) {
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = "Double-Layer Media Security",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Protect downloaded videos & audio with a Simple PIN or Pattern Lock. Once enabled, you can also hide selected files inside the Hidden Vault inside Locked Media.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { onSetupPrimary(LockType.PIN) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("setup_primary_pin_button")
                            ) {
                                Icon(Icons.Rounded.Pin, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Simple PIN")
                            }
                            FilledTonalButton(
                                onClick = { onSetupPrimary(LockType.PATTERN) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("setup_primary_pattern_button")
                            ) {
                                Icon(Icons.Rounded.Pattern, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Pattern Lock")
                            }
                        }
                    }
                }
            }
            return@LazyColumn
        }

        if (!lockState.isPrimaryUnlocked) {
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("locked_vault_gate_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "Locked Media",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        Text(
                            text = "Locked Media Vault",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${lockedItems.size} locked • ${hiddenItems.size} hidden (Layer 2)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onUnlockPrimary,
                            modifier = Modifier.testTag("unlock_locked_media_button")
                        ) {
                            Icon(
                                imageVector = if (lockState.primaryLockType == LockType.PATTERN) Icons.Rounded.Pattern else Icons.Rounded.Pin,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Unlock with ${lockState.primaryLockType.label}")
                        }
                    }
                }
            }
            return@LazyColumn
        }

        // Layer 1 Unlocked Header Bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Layer 1 • Locked Media (${lockedItems.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                OutlinedButton(
                    onClick = onLockVaultNow,
                    modifier = Modifier.testTag("lock_vault_now_button")
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Lock Now")
                }
            }
        }

        // Layer 2: Hidden Vault Section nested INSIDE Locked Media
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.28f)
                ),
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hidden_vault_layer2_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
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
                                imageVector = Icons.Rounded.EnhancedEncryption,
                                contentDescription = "Hidden Vault",
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(26.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Hidden Vault (Layer 2)",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${hiddenItems.size} hidden file(s) • " +
                                        if (lockState.hasSeparateHiddenLock) "2nd ${lockState.hiddenLockType.label}"
                                        else "Re-verifies Layer 1 lock",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (lockState.isHiddenUnlocked) {
                            TextButton(onClick = onLockHiddenOnly) {
                                Text("Hide Again")
                            }
                        }
                    }

                    if (!lockState.isHiddenUnlocked) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onUnlockHiddenVault,
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("open_hidden_vault_button")
                            ) {
                                Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Open Hidden Vault")
                            }
                        }
                    } else if (!lockState.hasSeparateHiddenLock) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onSetupHiddenSecondLock(LockType.PIN) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Set 2nd PIN")
                            }
                            OutlinedButton(
                                onClick = { onSetupHiddenSecondLock(LockType.PATTERN) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Set 2nd Pattern")
                            }
                        }
                    }
                }
            }
        }

        // Hidden Vault Items (only shown after BOTH Layer 1 AND Layer 2 are unlocked)
        if (lockState.isHiddenUnlocked) {
            if (hiddenItems.isEmpty()) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No hidden media yet. Tap the Hide icon (eye-off) on any video or audio in Library to move it here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            } else {
                items(hiddenItems, key = { "hidden_${it.id}" }) { item ->
                    LibraryItemCard(
                        item = item,
                        isMasked = false,
                        isInHiddenVault = true,
                        onPlay = { onPlay(item) },
                        onToggleLock = { onToggleLock(item) },
                        onToggleHide = { onToggleHide(item) },
                        onSaveToGallery = { onSaveToGallery(item) },
                        onDelete = { onDelete(item) }
                    )
                }
            }
        }

        // Locked Visible Items (Layer 1)
        if (lockedItems.isNotEmpty()) {
            items(lockedItems, key = { "locked_${it.id}" }) { item ->
                LibraryItemCard(
                    item = item,
                    isMasked = false,
                    onPlay = { onPlay(item) },
                    onToggleLock = { onToggleLock(item) },
                    onToggleHide = { onToggleHide(item) },
                    onSaveToGallery = { onSaveToGallery(item) },
                    onDelete = { onDelete(item) }
                )
            }
        } else if (!lockState.isHiddenUnlocked) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Tap the Lock icon on any downloaded media item to protect it here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyLibraryCard() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("empty_library_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_library_1797597324303),
                contentDescription = "Empty media vault",
                modifier = Modifier
                    .size(width = 210.dp, height = 150.dp)
                    .clip(MaterialTheme.shapes.medium),
                contentScale = ContentScale.Crop
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.empty_library_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.empty_library_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun LibraryItemCard(
    item: MediaLibraryEntity,
    isMasked: Boolean,
    isInHiddenVault: Boolean = false,
    canExtractToAudio: Boolean = false,
    isAlreadyInAudioLibrary: Boolean = false,
    onExtractToAudio: (() -> Unit)? = null,
    onPlay: () -> Unit,
    onToggleLock: () -> Unit,
    onToggleHide: () -> Unit,
    onSaveToGallery: () -> Unit,
    onDelete: () -> Unit
) {
    val isAudio = item.mediaType == LibraryMediaType.AUDIO.name
    val sizeMb = item.fileSizeBytes / (1024.0 * 1024.0)
    val durationText = if (item.durationSeconds > 0) {
        String.format("%d:%02d", item.durationSeconds / 60, item.durationSeconds % 60)
    } else "--:--"
    var menuExpanded by remember { mutableStateOf(false) }

    val borderColor = when {
        isInHiddenVault -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)
        item.isLocked -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    }

    Card(
        onClick = onPlay,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_item_${item.id}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    modifier = Modifier
                        .size(width = 92.dp, height = 60.dp)
                        .clip(MaterialTheme.shapes.small),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    if (isMasked) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "Locked thumbnail",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    } else if (!item.thumbnailUrl.isNullOrBlank()) {
                        Box {
                            AsyncImage(
                                model = item.thumbnailUrl,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            if (item.isLocked || isInHiddenVault) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.78f),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isInHiddenVault) Icons.Rounded.EnhancedEncryption else Icons.Rounded.Lock,
                                        contentDescription = null,
                                        tint = if (isInHiddenVault) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .padding(4.dp)
                                            .size(12.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isAudio) Icons.Rounded.Audiotrack else Icons.Rounded.Movie,
                                contentDescription = item.title,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = buildString {
                            if (isInHiddenVault) append("HIDDEN • ")
                            else if (item.isLocked) append("LOCKED • ")
                            append("${item.resolutionLabel} • ${item.containerExt.uppercase()} • $durationText • ${String.format("%.1f MB", sizeMb)}")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isInHiddenVault) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                    )
                    AnimatedVisibility(visible = !isMasked) {
                        val codecs = listOfNotNull(item.videoCodec, item.audioCodec).joinToString(" / ")
                        if (codecs.isNotBlank()) {
                            Text(
                                text = "Codecs: $codecs",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = onPlay,
                    modifier = Modifier.testTag("play_media_button_${item.id}")
                ) {
                    Icon(
                        imageVector = if (isMasked) Icons.Rounded.Lock else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        when {
                            isMasked -> "Unlock"
                            isAudio -> "Listen"
                            else -> "Watch"
                        }
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (canExtractToAudio && onExtractToAudio != null) {
                        IconButton(
                            onClick = onExtractToAudio,
                            enabled = !isAlreadyInAudioLibrary,
                            modifier = Modifier.testTag("extract_audio_button_${item.id}")
                        ) {
                            Icon(
                                imageVector = if (isAlreadyInAudioLibrary) Icons.Rounded.Audiotrack else Icons.Rounded.LibraryMusic,
                                contentDescription = if (isAlreadyInAudioLibrary) "Already in Audio Library" else "Extract to Audio Library",
                                tint = if (isAlreadyInAudioLibrary) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Lock / Unlock button
                    IconButton(
                        onClick = onToggleLock,
                        modifier = Modifier.testTag("lock_media_button_${item.id}")
                    ) {
                        Icon(
                            imageVector = if (item.isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                            contentDescription = if (item.isLocked) "Unlock media" else "Lock media",
                            tint = if (item.isLocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Hide / Unhide inside Locked Media Vault (Layer 2)
                    IconButton(
                        onClick = onToggleHide,
                        modifier = Modifier.testTag("hide_media_button_${item.id}")
                    ) {
                        Icon(
                            imageVector = if (item.isHidden) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                            contentDescription = if (item.isHidden) "Restore from Hidden Vault" else "Hide inside Locked Media",
                            tint = if (item.isHidden) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Overflow Menu: Extract Audio, Save to Gallery & Delete
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("media_menu_button_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "More media options"
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            if (canExtractToAudio && onExtractToAudio != null) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (isAlreadyInAudioLibrary) "In Audio Library"
                                            else "Extract to Audio Library"
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            if (isAlreadyInAudioLibrary) Icons.Rounded.CheckCircle else Icons.Rounded.LibraryMusic,
                                            contentDescription = null,
                                            tint = if (isAlreadyInAudioLibrary) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface
                                        )
                                    },
                                    enabled = !isAlreadyInAudioLibrary,
                                    onClick = {
                                        menuExpanded = false
                                        onExtractToAudio()
                                    }
                                )
                            }
                            if (item.savedToGallery) {
                                DropdownMenuItem(
                                    text = { Text("Saved in Gallery") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary
                                        )
                                    },
                                    enabled = false,
                                    onClick = { menuExpanded = false }
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text("Save to Gallery") },
                                    leadingIcon = { Icon(Icons.Rounded.SaveAlt, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        onSaveToGallery()
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.Delete,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onDelete()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryTaskCard(
    task: DownloadTaskEntity,
    onRetry: () -> Unit,
    onDelete: () -> Unit
) {
    val isFailed = task.status == DownloadTaskStatus.FAILED.name || task.status == DownloadTaskStatus.CANCELLED.name
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${task.resolutionLabel} • ${task.containerExt.uppercase()} • ${task.status}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                )
                task.errorMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (isFailed || task.status == DownloadTaskStatus.PAUSED.name) {
                IconButton(onClick = onRetry) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Retry download")
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Rounded.Delete, contentDescription = "Remove from history")
            }
        }
    }
}
