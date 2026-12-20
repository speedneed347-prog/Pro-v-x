package com.mediax.browser.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GppBad
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Https
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mediax.browser.data.BrowserDatabase
import com.mediax.browser.domain.BrowserSubScreen
import com.mediax.browser.domain.BrowserTab
import com.mediax.browser.domain.LongPressTarget
import com.mediax.browser.domain.LongPressTargetType
import com.mediax.browser.domain.SearchEngine
import com.mediax.browser.domain.SearchSuggestionItem
import com.mediax.browser.domain.SiteSecurityState
import com.mediax.browser.domain.SuggestionSource
import com.mediax.browser.domain.UrlResolver
import kotlinx.coroutines.flow.collectLatest

/**
 * Fully standalone Mini Custom Web Browser ("ShieldX Browser").
 * Operates independently from the host app's downloader, database, and preferences.
 */
@Composable
fun BrowserScreen(
    browserViewModel: BrowserViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val systemDark = isSystemInDarkTheme()

    val tabs by browserViewModel.tabs.collectAsStateWithLifecycle()
    val activeTab by browserViewModel.activeTab.collectAsStateWithLifecycle()
    val settings by browserViewModel.settings.collectAsStateWithLifecycle()
    val privacyStats by browserViewModel.privacyStats.collectAsStateWithLifecycle()
    val bookmarks by browserViewModel.bookmarks.collectAsStateWithLifecycle()
    val folders by browserViewModel.folders.collectAsStateWithLifecycle()
    val recentHistory by browserViewModel.recentHistory.collectAsStateWithLifecycle()
    val frequentHistory by browserViewModel.frequentHistory.collectAsStateWithLifecycle()
    val downloads by browserViewModel.downloads.collectAsStateWithLifecycle()
    val sitePrivacyMap by browserViewModel.sitePrivacyMap.collectAsStateWithLifecycle()
    val subScreen by browserViewModel.subScreen.collectAsStateWithLifecycle()
    val isEditingAddress by browserViewModel.isAddressEditing.collectAsStateWithLifecycle()
    val addressInput by browserViewModel.addressInput.collectAsStateWithLifecycle()
    val suggestions by browserViewModel.suggestions.collectAsStateWithLifecycle()
    val longPressTarget by browserViewModel.longPressTarget.collectAsStateWithLifecycle()
    val pendingPermission by browserViewModel.pendingPermission.collectAsStateWithLifecycle()

    val isDark = browserViewModel.isDarkThemeActive(systemDark)
    val isCurrentBookmarked = remember(bookmarks, activeTab.url) {
        !activeTab.isHome && bookmarks.any { it.url == activeTab.url }
    }
    val snackbarHostState = remember { SnackbarHostState() }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showBookmarkDialog by remember { mutableStateOf(false) }
    var showClearDataDialog by remember { mutableStateOf(false) }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        browserViewModel.deliverFileChooserResult(if (uris.isEmpty()) null else uris.toTypedArray())
    }

    LaunchedEffect(Unit) {
        browserViewModel.toastEvents.collectLatest { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(Unit) {
        browserViewModel.fileChooserTrigger.collectLatest {
            runCatching {
                filePickerLauncher.launch(arrayOf("*/*"))
            }.onFailure {
                browserViewModel.deliverFileChooserResult(null)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> browserViewModel.onHostPaused()
                Lifecycle.Event.ON_RESUME -> browserViewModel.onHostResumed()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            browserViewModel.onHostPaused()
        }
    }

    // Intercept system back cleanly within the standalone Browser module
    BackHandler(enabled = subScreen != BrowserSubScreen.NONE || isEditingAddress || !activeTab.isHome) {
        when {
            subScreen != BrowserSubScreen.NONE -> browserViewModel.setSubScreen(BrowserSubScreen.NONE)
            isEditingAddress -> browserViewModel.stopEditingAddress()
            else -> browserViewModel.goBack()
        }
    }

    ShieldXBrowserTheme(
        themeMode = settings.themeMode,
        isIncognito = activeTab.isIncognito
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .testTag("shieldx_browser_root")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top Address / Search Bar
                BrowserTopBar(
                    tab = activeTab,
                    searchEngine = settings.defaultSearchEngine,
                    isEditing = isEditingAddress,
                    addressInput = addressInput,
                    onStartEdit = { browserViewModel.startEditingAddress() },
                    onStopEdit = { browserViewModel.stopEditingAddress() },
                    onAddressChanged = { browserViewModel.onAddressInputChanged(it) },
                    onSubmit = { browserViewModel.submitAddressOrSearch(it, isDark) },
                    onPasteAndGo = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val clipText = cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                        if (clipText.isNotBlank()) {
                            browserViewModel.submitAddressOrSearch(clipText, isDark)
                        }
                    },
                    onOpenShields = { browserViewModel.setSubScreen(BrowserSubScreen.PRIVACY_DASHBOARD) },
                    onReloadOrStop = { browserViewModel.reloadOrStop(isDark) },
                    onOpenMenu = { showOverflowMenu = true },
                    menuContent = {
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("New Tab") },
                                leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    browserViewModel.openNewTab(isIncognito = false)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("New Private Tab") },
                                leadingIcon = { Icon(Icons.Rounded.VisibilityOff, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    browserViewModel.openNewTab(isIncognito = true)
                                }
                            )
                            HorizontalDivider()
                            if (!activeTab.isHome) {
                                DropdownMenuItem(
                                    text = { Text(if (isCurrentBookmarked) "Edit Bookmark" else "Add Bookmark") },
                                    leadingIcon = {
                                        Icon(
                                            if (isCurrentBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        showBookmarkDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (activeTab.isDesktopMode) "Mobile Site" else "Desktop Site") },
                                    leadingIcon = {
                                        Icon(
                                            if (activeTab.isDesktopMode) Icons.Rounded.Smartphone else Icons.Rounded.DesktopWindows,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        browserViewModel.toggleDesktopModeForActiveTab(isDark)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Share Link") },
                                    leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, activeTab.title)
                                            putExtra(Intent.EXTRA_TEXT, activeTab.url)
                                        }
                                        context.startActivity(Intent.createChooser(share, "Share link"))
                                    }
                                )
                                HorizontalDivider()
                            }
                            DropdownMenuItem(
                                text = { Text("Bookmarks") },
                                leadingIcon = { Icon(Icons.Rounded.Bookmark, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    browserViewModel.setSubScreen(BrowserSubScreen.BOOKMARKS)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("History") },
                                leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    browserViewModel.setSubScreen(BrowserSubScreen.HISTORY)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Downloads") },
                                leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    browserViewModel.setSubScreen(BrowserSubScreen.DOWNLOADS)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Privacy Dashboard") },
                                leadingIcon = { Icon(Icons.Rounded.Shield, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    browserViewModel.setSubScreen(BrowserSubScreen.PRIVACY_DASHBOARD)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Clear Browsing Data") },
                                leadingIcon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showClearDataDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Browser Settings") },
                                leadingIcon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    browserViewModel.setSubScreen(BrowserSubScreen.SETTINGS)
                                }
                            )
                        }
                    }
                )

                // Slim loading progress bar
                AnimatedVisibility(visible = activeTab.isLoading && !activeTab.isHome) {
                    LinearProgressIndicator(
                        progress = { (activeTab.progress / 100f).coerceIn(0.05f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                // Main Content Area
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        activeTab.crashed -> {
                            TabCrashCard(
                                onReload = { browserViewModel.reloadOrStop(isDark) }
                            )
                        }
                        activeTab.securityState == SiteSecurityState.SSL_ERROR -> {
                            SslWarningCard(
                                url = activeTab.url,
                                message = activeTab.sslErrorMessage ?: "Certificate validation failed.",
                                onGoBack = { browserViewModel.goBack() }
                            )
                        }
                        activeTab.isHome -> {
                            BrowserStartPage(
                                isIncognito = activeTab.isIncognito,
                                searchEngine = settings.defaultSearchEngine,
                                privacyStats = privacyStats,
                                bookmarks = bookmarks,
                                frequentHistory = frequentHistory,
                                onTapSearch = { browserViewModel.startEditingAddress() },
                                onOpenUrl = { browserViewModel.navigateTabTo(activeTab.id, it, isDark) },
                                onOpenIncognitoTab = { browserViewModel.openNewTab(isIncognito = true) },
                                onSelectSearchEngine = { browserViewModel.selectSearchEngine(it) },
                                onOpenBookmarks = { browserViewModel.setSubScreen(BrowserSubScreen.BOOKMARKS) },
                                onOpenHistory = { browserViewModel.setSubScreen(BrowserSubScreen.HISTORY) },
                                onOpenPrivacyDashboard = { browserViewModel.setSubScreen(BrowserSubScreen.PRIVACY_DASHBOARD) }
                            )
                        }
                        else -> {
                            key(activeTab.id) {
                                AndroidView(
                                    factory = {
                                        browserViewModel.webViewManager.getOrCreateWebView(activeTab, isDark)
                                            .also { wv ->
                                                (wv.parent as? ViewGroup)?.removeView(wv)
                                            }
                                    },
                                    update = { wv ->
                                        wv.onResume()
                                    },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("browser_webview_container")
                                )
                            }
                        }
                    }

                    // Search & URL Suggestions Overlay while editing
                    if (isEditingAddress) {
                        SuggestionsOverlay(
                            query = addressInput,
                            searchEngine = settings.defaultSearchEngine,
                            suggestions = suggestions,
                            onSelectEngine = { browserViewModel.selectSearchEngine(it) },
                            onPickSuggestion = { item ->
                                if (item.url != null) {
                                    browserViewModel.submitAddressOrSearch(item.url, isDark)
                                } else {
                                    browserViewModel.submitAddressOrSearch(item.text, isDark)
                                }
                            },
                            onDeleteSearchQuery = { browserViewModel.deleteSearchQuery(it) },
                            onPasteAndGo = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val clipText = cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                if (clipText.isNotBlank()) {
                                    browserViewModel.submitAddressOrSearch(clipText, isDark)
                                }
                            },
                            onDismiss = { browserViewModel.stopEditingAddress() }
                        )
                    }
                }

                // Bottom Navigation Toolbar
                BrowserBottomToolbar(
                    canGoBack = activeTab.canGoBack || !activeTab.isHome,
                    canGoForward = activeTab.canGoForward,
                    isIncognito = activeTab.isIncognito,
                    tabCount = tabs.size,
                    onBack = { browserViewModel.goBack() },
                    onForward = { browserViewModel.goForward() },
                    onHome = { browserViewModel.goHome() },
                    onNewTab = { browserViewModel.openNewTab(isIncognito = activeTab.isIncognito) },
                    onOpenTabs = { browserViewModel.setSubScreen(BrowserSubScreen.TABS) },
                    onOpenMenu = { showOverflowMenu = true }
                )
            }

            // Full-screen Sub-screens inside the standalone module
            when (subScreen) {
                BrowserSubScreen.TABS -> TabsSwitcherSheet(
                    tabs = tabs,
                    activeTabId = activeTab.id,
                    onSelectTab = { browserViewModel.switchToTab(it) },
                    onCloseTab = { browserViewModel.closeTab(it) },
                    onNewTab = { browserViewModel.openNewTab(isIncognito = it) },
                    onCloseAllIncognito = { browserViewModel.closeAllIncognitoTabs() },
                    onDismiss = { browserViewModel.setSubScreen(BrowserSubScreen.NONE) }
                )
                BrowserSubScreen.PRIVACY_DASHBOARD -> PrivacyDashboardSheet(
                    tab = activeTab,
                    settings = settings,
                    privacyStats = privacyStats,
                    siteOverride = sitePrivacyMap[activeTab.host],
                    onUpdateSitePrivacy = { host, fn -> browserViewModel.updateSitePrivacy(host, fn) },
                    onUpdateGlobalSettings = { fn -> browserViewModel.updateSettings(fn) },
                    onDismiss = { browserViewModel.setSubScreen(BrowserSubScreen.NONE) }
                )
                BrowserSubScreen.BOOKMARKS -> BookmarksSheet(
                    bookmarks = bookmarks,
                    folders = folders,
                    activePageUrl = activeTab.url,
                    activePageTitle = activeTab.title,
                    onOpenUrl = { browserViewModel.navigateTabTo(activeTab.id, it, isDark) },
                    onSaveBookmark = { title, url, folderId, existingId ->
                        browserViewModel.saveBookmark(title, url, folderId, existingId)
                    },
                    onDeleteBookmark = { browserViewModel.deleteBookmark(it) },
                    onCreateFolder = { browserViewModel.addFolder(it) },
                    onDismiss = { browserViewModel.setSubScreen(BrowserSubScreen.NONE) }
                )
                BrowserSubScreen.HISTORY -> HistorySheet(
                    recentHistory = recentHistory,
                    frequentHistory = frequentHistory,
                    onOpenUrl = { browserViewModel.navigateTabTo(activeTab.id, it, isDark) },
                    onDeleteEntry = { browserViewModel.deleteHistoryEntry(it) },
                    onClearAll = { browserViewModel.clearHistory() },
                    onDismiss = { browserViewModel.setSubScreen(BrowserSubScreen.NONE) }
                )
                BrowserSubScreen.DOWNLOADS -> BrowserDownloadsSheet(
                    downloads = downloads,
                    onPause = { browserViewModel.downloadManager.pauseDownload(it) },
                    onResume = { browserViewModel.downloadManager.resumeDownload(it) },
                    onCancel = { browserViewModel.downloadManager.cancelDownload(it) },
                    onDelete = { browserViewModel.downloadManager.deleteDownload(it) },
                    onBuildOpenIntent = { browserViewModel.downloadManager.buildOpenIntent(it) },
                    onDismiss = { browserViewModel.setSubScreen(BrowserSubScreen.NONE) }
                )
                BrowserSubScreen.SETTINGS -> BrowserSettingsSheet(
                    settings = settings,
                    onUpdateSettings = { browserViewModel.updateSettings(it) },
                    onClearData = { browserViewModel.clearData(it) },
                    onDismiss = { browserViewModel.setSubScreen(BrowserSubScreen.NONE) }
                )
                BrowserSubScreen.NONE -> Unit
            }

            // Long press options dialog
            longPressTarget?.let { target ->
                LongPressOptionsDialog(
                    target = target,
                    onOpenInNewTab = {
                        browserViewModel.openNewTab(initialUrl = target.url, isIncognito = activeTab.isIncognito)
                        browserViewModel.dismissLongPress()
                    },
                    onOpenInIncognito = {
                        browserViewModel.openNewTab(initialUrl = target.url, isIncognito = true)
                        browserViewModel.dismissLongPress()
                    },
                    onCopyLink = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("URL", target.url))
                        browserViewModel.dismissLongPress()
                    },
                    onShareLink = {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, target.url)
                        }
                        context.startActivity(Intent.createChooser(share, "Share"))
                        browserViewModel.dismissLongPress()
                    },
                    onDownload = {
                        browserViewModel.downloadManager.enqueueDownload(target.imageUrl ?: target.url)
                        browserViewModel.dismissLongPress()
                    },
                    onBookmark = {
                        browserViewModel.saveBookmark(
                            title = UrlResolver.extractHost(target.url).ifBlank { target.url },
                            url = target.url,
                            folderId = BrowserDatabase.FOLDER_GENERAL
                        )
                        browserViewModel.dismissLongPress()
                    },
                    onDismiss = { browserViewModel.dismissLongPress() }
                )
            }

            // Site permission prompt dialog (Camera / Mic / Location)
            pendingPermission?.let { req ->
                AlertDialog(
                    onDismissRequest = { browserViewModel.resolvePendingPermission(false) },
                    title = { Text("Permission Request") },
                    text = {
                        Text("${req.origin} wants to access: ${req.labels.joinToString(", ")}")
                    },
                    confirmButton = {
                        Button(onClick = { browserViewModel.resolvePendingPermission(true) }) {
                            Text("Allow")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { browserViewModel.resolvePendingPermission(false) }) {
                            Text("Block")
                        }
                    }
                )
            }

            if (showBookmarkDialog) {
                val existing = bookmarks.firstOrNull { it.url == activeTab.url }
                BookmarkEditorDialog(
                    initialTitle = existing?.title ?: activeTab.title,
                    initialUrl = activeTab.url,
                    initialFolderId = existing?.folderId ?: BrowserDatabase.FOLDER_GENERAL,
                    folders = folders,
                    isEdit = existing != null,
                    onConfirm = { title, url, folderId ->
                        browserViewModel.saveBookmark(title, url, folderId, existing?.id)
                        showBookmarkDialog = false
                    },
                    onDismiss = { showBookmarkDialog = false }
                )
            }

            if (showClearDataDialog) {
                ClearDataDialog(
                    onConfirm = { opts ->
                        browserViewModel.clearData(opts)
                        showClearDataDialog = false
                    },
                    onDismiss = { showClearDataDialog = false }
                )
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 64.dp)
            )
        }
    }
}

@Composable
private fun BrowserTopBar(
    tab: BrowserTab,
    searchEngine: SearchEngine,
    isEditing: Boolean,
    addressInput: String,
    onStartEdit: () -> Unit,
    onStopEdit: () -> Unit,
    onAddressChanged: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onPasteAndGo: () -> Unit,
    onOpenShields: () -> Unit,
    onReloadOrStop: () -> Unit,
    onOpenMenu: () -> Unit,
    menuContent: @Composable () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(isEditing) {
        if (isEditing) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Pill Address & Search Bar
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(enabled = !isEditing, onClick = onStartEdit)
                    .testTag("browser_address_bar")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isEditing) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(26.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = searchEngine.shortName,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (addressInput.isEmpty()) {
                                Text(
                                    text = "Search ${searchEngine.displayName} or type URL",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = addressInput,
                                onValueChange = onAddressChanged,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { onSubmit(addressInput) }),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                                    .testTag("browser_address_input")
                            )
                        }
                        if (addressInput.isNotEmpty()) {
                            IconButton(onClick = { onAddressChanged("") }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear", modifier = Modifier.size(18.dp))
                            }
                        } else {
                            IconButton(onClick = onPasteAndGo) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste and Go", modifier = Modifier.size(18.dp))
                            }
                        }
                    } else {
                        val (secIcon, secTint, secDesc) = when (tab.securityState) {
                            SiteSecurityState.HTTPS_SECURE -> Triple(Icons.Rounded.Https, ShieldXPalette.SecureEmerald, "Secure HTTPS")
                            SiteSecurityState.HTTP_INSECURE -> Triple(Icons.Rounded.LockOpen, ShieldXPalette.WarningAmber, "Not Secure")
                            SiteSecurityState.SSL_ERROR -> Triple(Icons.Rounded.GppBad, ShieldXPalette.DangerRose, "SSL Error")
                            SiteSecurityState.INTERNAL_HOME -> Triple(
                                if (tab.isIncognito) Icons.Rounded.VisibilityOff else Icons.Rounded.Search,
                                MaterialTheme.colorScheme.onSurfaceVariant,
                                "Search or URL"
                            )
                        }
                        Icon(
                            imageVector = secIcon,
                            contentDescription = secDesc,
                            tint = secTint,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (tab.isHome) "Search ${searchEngine.displayName} or type URL" else tab.host.ifBlank { tab.url },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (tab.isHome) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (!tab.isHome) {
                            IconButton(
                                onClick = onReloadOrStop,
                                modifier = Modifier.testTag("browser_reload_button")
                            ) {
                                Icon(
                                    imageVector = if (tab.isLoading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                                    contentDescription = if (tab.isLoading) "Stop loading" else "Reload",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (isEditing) {
                TextButton(
                    onClick = onStopEdit,
                    modifier = Modifier.testTag("browser_cancel_edit")
                ) {
                    Text("Cancel")
                }
            } else {
                // Brave-style Shields Counter Button
                Box(contentAlignment = Alignment.Center) {
                    IconButton(
                        onClick = onOpenShields,
                        modifier = Modifier.testTag("browser_shields_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = "Shields Privacy Dashboard",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (tab.totalBlockedOnPage > 0) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 6.dp, end = 6.dp)
                        ) {
                            Text(
                                text = tab.totalBlockedOnPage.coerceAtMost(99).toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    }
                }
                Box {
                    IconButton(
                        onClick = onOpenMenu,
                        modifier = Modifier.testTag("browser_top_menu_button")
                    ) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "Browser Menu")
                    }
                    menuContent()
                }
            }
        }
    }
}

@Composable
private fun SuggestionsOverlay(
    query: String,
    searchEngine: SearchEngine,
    suggestions: List<SearchSuggestionItem>,
    onSelectEngine: (SearchEngine) -> Unit,
    onPickSuggestion: (SearchSuggestionItem) -> Unit,
    onDeleteSearchQuery: (String) -> Unit,
    onPasteAndGo: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier
            .fillMaxSize()
            .testTag("browser_suggestions_overlay")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(SearchEngine.entries) { engine ->
                    FilterChip(
                        selected = engine == searchEngine,
                        onClick = { onSelectEngine(engine) },
                        label = { Text(engine.displayName) }
                    )
                }
            }
            if (query.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clickable(onClick = onPasteAndGo)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text("Paste & Go from clipboard", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) {
                items(suggestions) { item ->
                    val icon = when (item.source) {
                        SuggestionSource.SEARCH_HISTORY -> Icons.Rounded.History
                        SuggestionSource.BOOKMARK -> Icons.Rounded.Bookmark
                        SuggestionSource.HISTORY -> Icons.Rounded.Public
                        SuggestionSource.DIRECT_URL -> Icons.Rounded.OpenInNew
                        SuggestionSource.ONLINE -> Icons.Rounded.Search
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPickSuggestion(item) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!item.subtitle.isNullOrBlank()) {
                                Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (item.source == SuggestionSource.SEARCH_HISTORY) {
                            IconButton(onClick = { onDeleteSearchQuery(item.text) }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Delete search", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onDismiss)
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Tap to dismiss", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowserBottomToolbar(
    canGoBack: Boolean,
    canGoForward: Boolean,
    isIncognito: Boolean,
    tabCount: Int,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onHome: () -> Unit,
    onNewTab: () -> Unit,
    onOpenTabs: () -> Unit,
    onOpenMenu: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            IconButton(
                onClick = onBack,
                enabled = canGoBack,
                modifier = Modifier.testTag("browser_nav_back")
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
            }
            IconButton(
                onClick = onForward,
                enabled = canGoForward,
                modifier = Modifier.testTag("browser_nav_forward")
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Forward")
            }
            IconButton(
                onClick = onHome,
                modifier = Modifier.testTag("browser_nav_home")
            ) {
                Icon(Icons.Rounded.Home, contentDescription = "Home")
            }
            IconButton(
                onClick = onNewTab,
                modifier = Modifier.testTag("browser_nav_new_tab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "New Tab")
            }
            IconButton(
                onClick = onOpenTabs,
                modifier = Modifier.testTag("browser_nav_tabs")
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isIncognito) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(
                        1.8.dp,
                        if (isIncognito) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier.size(24.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (tabCount > 99) "∞" else tabCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            IconButton(
                onClick = onOpenMenu,
                modifier = Modifier.testTag("browser_nav_menu")
            ) {
                Icon(Icons.Rounded.MoreVert, contentDescription = "More options")
            }
        }
    }
}

@Composable
private fun TabCrashCard(onReload: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.Warning, contentDescription = null, tint = ShieldXPalette.WarningAmber, modifier = Modifier.size(52.dp))
            Spacer(Modifier.height(12.dp))
            Text("This tab stopped responding", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                "ShieldX safely recovered without closing the app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onReload) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Reload Tab")
            }
        }
    }
}

@Composable
private fun SslWarningCard(url: String, message: String, onGoBack: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.GppBad, contentDescription = null, tint = ShieldXPalette.DangerRose, modifier = Modifier.size(52.dp))
            Spacer(Modifier.height(12.dp))
            Text("Your connection is not private", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onGoBack) {
                Text("Back to Safety")
            }
        }
    }
}

@Composable
private fun LongPressOptionsDialog(
    target: LongPressTarget,
    onOpenInNewTab: () -> Unit,
    onOpenInIncognito: () -> Unit,
    onCopyLink: () -> Unit,
    onShareLink: () -> Unit,
    onDownload: () -> Unit,
    onBookmark: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = when (target.type) {
                    LongPressTargetType.IMAGE -> "Image Options"
                    LongPressTargetType.IMAGE_LINK -> "Image & Link Options"
                    LongPressTargetType.LINK -> "Link Options"
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    target.url,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(8.dp))
                LongPressItem("Open in New Tab", Icons.Rounded.Add, onOpenInNewTab)
                LongPressItem("Open in Private Tab", Icons.Rounded.VisibilityOff, onOpenInIncognito)
                LongPressItem("Bookmark Link", Icons.Rounded.BookmarkBorder, onBookmark)
                LongPressItem("Copy Link", Icons.Rounded.ContentCopy, onCopyLink)
                LongPressItem("Share Link", Icons.Rounded.Share, onShareLink)
                LongPressItem(
                    if (target.type == LongPressTargetType.IMAGE) "Download Image" else "Download Link Target",
                    Icons.Rounded.Download,
                    onDownload
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun LongPressItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
