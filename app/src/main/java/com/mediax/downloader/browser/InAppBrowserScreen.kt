package com.mediax.downloader.browser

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
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.graphics.Brush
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
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.EmeraldAccent
import kotlinx.coroutines.flow.collectLatest

@Composable
fun InAppBrowserScreen(
    onSendUrlToDownloader: (String) -> Unit,
    browserViewModel: InAppBrowserViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val tabs by browserViewModel.tabs.collectAsStateWithLifecycle()
    val activeTab by browserViewModel.activeTab.collectAsStateWithLifecycle()
    val prefs by browserViewModel.prefs.collectAsStateWithLifecycle()
    val overlay by browserViewModel.overlay.collectAsStateWithLifecycle()
    val isEditingUrl by browserViewModel.isEditingUrl.collectAsStateWithLifecycle()
    val urlDraft by browserViewModel.urlDraft.collectAsStateWithLifecycle()
    val bookmarks by browserViewModel.bookmarks.collectAsStateWithLifecycle()
    val recentHistory by browserViewModel.recentHistory.collectAsStateWithLifecycle()
    val frequentHistory by browserViewModel.frequentHistory.collectAsStateWithLifecycle()
    val totalBlocked by browserViewModel.totalBlocked.collectAsStateWithLifecycle()
    val longPress by browserViewModel.longPressLink.collectAsStateWithLifecycle()
    val permPrompt by browserViewModel.permissionPrompt.collectAsStateWithLifecycle()

    val isBookmarked = remember(bookmarks, activeTab.url) {
        !activeTab.isHome && bookmarks.any { it.url == activeTab.url }
    }
    var showMenu by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    val fileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        browserViewModel.deliverFileResult(if (uris.isEmpty()) null else uris.toTypedArray())
    }

    LaunchedEffect(Unit) {
        browserViewModel.toast.collectLatest { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        browserViewModel.fileChooserRequest.collectLatest {
            runCatching { fileLauncher.launch(arrayOf("*/*")) }
                .onFailure { browserViewModel.deliverFileResult(null) }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> browserViewModel.onHostPause()
                Lifecycle.Event.ON_RESUME -> browserViewModel.onHostResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            browserViewModel.onHostPause()
        }
    }

    BackHandler(enabled = overlay != BrowserOverlay.NONE || isEditingUrl || !activeTab.isHome) {
        when {
            overlay != BrowserOverlay.NONE -> browserViewModel.setOverlay(BrowserOverlay.NONE)
            isEditingUrl -> browserViewModel.stopEditingUrl()
            else -> browserViewModel.goBack()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("inapp_browser_root")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Address Bar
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
                    val focusRequester = remember { FocusRequester() }
                    LaunchedEffect(isEditingUrl) {
                        if (isEditingUrl) runCatching { focusRequester.requestFocus() }
                    }

                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .clickable(enabled = !isEditingUrl) { browserViewModel.startEditingUrl() }
                            .testTag("inapp_browser_address_bar")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isEditingUrl) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            prefs.searchProvider.shortBadge,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Box(modifier = Modifier.weight(1f)) {
                                    if (urlDraft.isEmpty()) {
                                        Text(
                                            "Search ${prefs.searchProvider.displayName} or enter URL",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    BasicTextField(
                                        value = urlDraft,
                                        onValueChange = browserViewModel::onUrlDraftChanged,
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurface
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                        keyboardActions = KeyboardActions(onGo = { browserViewModel.submitInput(urlDraft) }),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(focusRequester)
                                            .testTag("inapp_browser_url_input")
                                    )
                                }
                                if (urlDraft.isNotEmpty()) {
                                    IconButton(onClick = { browserViewModel.onUrlDraftChanged("") }) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Clear", modifier = Modifier.size(18.dp))
                                    }
                                } else {
                                    IconButton(onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        val txt = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                        if (txt.isNotBlank()) browserViewModel.submitInput(txt)
                                    }) {
                                        Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste and Go", modifier = Modifier.size(18.dp))
                                    }
                                }
                            } else {
                                val (icon, tint) = when {
                                    activeTab.hasSslError -> Icons.Rounded.GppBad to CrimsonError
                                    activeTab.isSecureHttps -> Icons.Rounded.Https to EmeraldAccent
                                    activeTab.isInsecureHttp -> Icons.Rounded.LockOpen to AmberWarning
                                    activeTab.isIncognito -> Icons.Rounded.VisibilityOff to MaterialTheme.colorScheme.tertiary
                                    else -> Icons.Rounded.Search to MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Icon(icon, contentDescription = "Security status", tint = tint, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (activeTab.isHome) "Search ${prefs.searchProvider.displayName} or type URL"
                                    else activeTab.host.ifBlank { activeTab.url },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (activeTab.isHome) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (!activeTab.isHome) {
                                    IconButton(onClick = { browserViewModel.reloadOrStop() }) {
                                        Icon(
                                            if (activeTab.isLoading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                                            contentDescription = if (activeTab.isLoading) "Stop" else "Reload",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (isEditingUrl) {
                        TextButton(onClick = { browserViewModel.stopEditingUrl() }) {
                            Text("Cancel")
                        }
                    } else {
                        // Video Grab / Send-to-Downloader button with live count badge
                        Box(contentAlignment = Alignment.Center) {
                            IconButton(
                                onClick = { browserViewModel.scanPageForVideosAndOpenSheet() },
                                modifier = Modifier.testTag("inapp_browser_grab_video_button")
                            ) {
                                Icon(
                                    Icons.Rounded.VideoLibrary,
                                    contentDescription = "Find videos to download",
                                    tint = if (activeTab.detectedVideos.isNotEmpty()) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            }
                            if (activeTab.detectedVideos.isNotEmpty()) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 6.dp, end = 6.dp)
                                ) {
                                    Text(
                                        activeTab.detectedVideos.size.coerceAtMost(99).toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 4.dp)
                                    )
                                }
                            }
                        }

                        Box {
                            IconButton(
                                onClick = { showMenu = true },
                                modifier = Modifier.testTag("inapp_browser_menu_button")
                            ) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = "Browser menu")
                            }
                            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("New Tab") },
                                    leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                                    onClick = { showMenu = false; browserViewModel.openNewTab() }
                                )
                                DropdownMenuItem(
                                    text = { Text("New Private Tab") },
                                    leadingIcon = { Icon(Icons.Rounded.VisibilityOff, contentDescription = null) },
                                    onClick = { showMenu = false; browserViewModel.openNewTab(isIncognito = true) }
                                )
                                if (!activeTab.isHome) {
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text("Download via MediaX") },
                                        leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                                        onClick = {
                                            showMenu = false
                                            onSendUrlToDownloader(activeTab.url)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (isBookmarked) "Remove Bookmark" else "Add Bookmark") },
                                        leadingIcon = {
                                            Icon(
                                                if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                                contentDescription = null
                                            )
                                        },
                                        onClick = { showMenu = false; browserViewModel.toggleBookmarkForActivePage() }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (activeTab.isDesktopMode) "Mobile Site" else "Desktop Site") },
                                        leadingIcon = {
                                            Icon(
                                                if (activeTab.isDesktopMode) Icons.Rounded.Smartphone else Icons.Rounded.DesktopWindows,
                                                contentDescription = null
                                            )
                                        },
                                        onClick = { showMenu = false; browserViewModel.toggleDesktopMode() }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Share Link") },
                                        leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                                        onClick = {
                                            showMenu = false
                                            val share = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, activeTab.url)
                                            }
                                            context.startActivity(Intent.createChooser(share, "Share link"))
                                        }
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Bookmarks") },
                                    leadingIcon = { Icon(Icons.Rounded.Bookmark, contentDescription = null) },
                                    onClick = { showMenu = false; browserViewModel.setOverlay(BrowserOverlay.BOOKMARKS) }
                                )
                                DropdownMenuItem(
                                    text = { Text("History") },
                                    leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null) },
                                    onClick = { showMenu = false; browserViewModel.setOverlay(BrowserOverlay.HISTORY) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Clear Data") },
                                    leadingIcon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null) },
                                    onClick = { showMenu = false; browserViewModel.clearBrowsingData() }
                                )
                                DropdownMenuItem(
                                    text = { Text("Browser Settings") },
                                    leadingIcon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                                    onClick = { showMenu = false; browserViewModel.setOverlay(BrowserOverlay.SETTINGS) }
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = activeTab.isLoading && !activeTab.isHome) {
                LinearProgressIndicator(
                    progress = { (activeTab.progress / 100f).coerceIn(0.05f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.5.dp)
                )
            }

            // Content Area
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    activeTab.crashed -> {
                        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Rounded.Warning, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(48.dp))
                                Spacer(Modifier.height(10.dp))
                                Text("Tab stopped responding", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(12.dp))
                                Button(onClick = { browserViewModel.reloadOrStop() }) { Text("Reload Tab") }
                            }
                        }
                    }
                    activeTab.hasSslError -> {
                        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Rounded.GppBad, contentDescription = null, tint = CrimsonError, modifier = Modifier.size(48.dp))
                                Spacer(Modifier.height(10.dp))
                                Text("Connection not private", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                                Text(activeTab.sslErrorText ?: "SSL error", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(12.dp))
                                Button(onClick = { browserViewModel.goBack() }) { Text("Back to Safety") }
                            }
                        }
                    }
                    activeTab.isHome -> {
                        InAppBrowserStartPage(
                            isIncognito = activeTab.isIncognito,
                            searchProvider = prefs.searchProvider,
                            adBlockEnabled = prefs.adBlockEnabled,
                            totalBlocked = totalBlocked,
                            bookmarks = bookmarks,
                            frequentHistory = frequentHistory,
                            onTapSearch = { browserViewModel.startEditingUrl() },
                            onSelectProvider = { p -> browserViewModel.updatePrefs { it.copy(searchProvider = p) } },
                            onOpenUrl = { browserViewModel.navigateActiveTo(it) },
                            onOpenBookmarks = { browserViewModel.setOverlay(BrowserOverlay.BOOKMARKS) },
                            onOpenHistory = { browserViewModel.setOverlay(BrowserOverlay.HISTORY) },
                            onOpenPrivateTab = { browserViewModel.openNewTab(isIncognito = true) },
                            onOpenSettings = { browserViewModel.setOverlay(BrowserOverlay.SETTINGS) }
                        )
                    }
                    else -> {
                        key(activeTab.id) {
                            AndroidView(
                                factory = {
                                    browserViewModel.getOrCreateWebView(activeTab).also { wv ->
                                        (wv.parent as? ViewGroup)?.removeView(wv)
                                    }
                                },
                                update = { it.onResume() },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("inapp_browser_webview")
                            )
                        }
                    }
                }
            }

            // Bottom Navigation Toolbar
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    IconButton(
                        onClick = { browserViewModel.goBack() },
                        enabled = activeTab.canGoBack || !activeTab.isHome,
                        modifier = Modifier.testTag("inapp_browser_back")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    IconButton(
                        onClick = { browserViewModel.goForward() },
                        enabled = activeTab.canGoForward,
                        modifier = Modifier.testTag("inapp_browser_forward")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Forward")
                    }
                    IconButton(
                        onClick = { browserViewModel.goHome() },
                        modifier = Modifier.testTag("inapp_browser_home")
                    ) {
                        Icon(Icons.Rounded.Home, contentDescription = "Home")
                    }
                    IconButton(
                        onClick = { browserViewModel.setOverlay(BrowserOverlay.TABS) },
                        modifier = Modifier.testTag("inapp_browser_tabs_button")
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(
                                1.8.dp,
                                if (activeTab.isIncognito) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
                            ),
                            modifier = Modifier.size(24.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    if (tabs.size > 99) "∞" else tabs.size.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = { showMenu = true },
                        modifier = Modifier.testTag("inapp_browser_bottom_menu")
                    ) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "More")
                    }
                }
            }
        }

        // Overlays
        when (overlay) {
            BrowserOverlay.TABS -> TabsOverlay(
                tabs = tabs,
                activeTabId = activeTab.id,
                onSelect = browserViewModel::selectTab,
                onClose = browserViewModel::closeTab,
                onNewTab = { browserViewModel.openNewTab(isIncognito = it) },
                onCloseAllIncognito = browserViewModel::closeAllIncognito,
                onDismiss = { browserViewModel.setOverlay(BrowserOverlay.NONE) }
            )
            BrowserOverlay.DETECTED_VIDEOS -> DetectedVideosOverlay(
                currentPageUrl = activeTab.url,
                detected = activeTab.detectedVideos,
                onSendToDownloader = { url ->
                    browserViewModel.setOverlay(BrowserOverlay.NONE)
                    onSendUrlToDownloader(url)
                },
                onDismiss = { browserViewModel.setOverlay(BrowserOverlay.NONE) }
            )
            BrowserOverlay.BOOKMARKS -> BookmarksOverlay(
                bookmarks = bookmarks,
                activeUrl = activeTab.url,
                activeTitle = activeTab.title,
                onOpen = browserViewModel::navigateActiveTo,
                onAdd = browserViewModel::saveBookmark,
                onDelete = browserViewModel::deleteBookmark,
                onDismiss = { browserViewModel.setOverlay(BrowserOverlay.NONE) }
            )
            BrowserOverlay.HISTORY -> HistoryOverlay(
                recent = recentHistory,
                frequent = frequentHistory,
                onOpen = browserViewModel::navigateActiveTo,
                onDelete = browserViewModel::deleteHistoryEntry,
                onClearAll = { browserViewModel.clearBrowsingData(history = true, cookies = false, cache = false) },
                onDismiss = { browserViewModel.setOverlay(BrowserOverlay.NONE) }
            )
            BrowserOverlay.SETTINGS -> BrowserSettingsOverlay(
                prefs = prefs,
                totalBlocked = totalBlocked,
                onUpdate = browserViewModel::updatePrefs,
                onClearData = { browserViewModel.clearBrowsingData() },
                onDismiss = { browserViewModel.setOverlay(BrowserOverlay.NONE) }
            )
            BrowserOverlay.NONE -> Unit
        }

        // Long press dialog
        longPress?.let { data ->
            AlertDialog(
                onDismissRequest = { browserViewModel.dismissLongPress() },
                title = { Text(if (data.isImage) "Image Options" else "Link Options") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(data.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(8.dp))
                        SheetActionRow("Open in New Tab", Icons.Rounded.Add) {
                            browserViewModel.openNewTab(data.url, isIncognito = activeTab.isIncognito)
                            browserViewModel.dismissLongPress()
                        }
                        SheetActionRow("Open in Private Tab", Icons.Rounded.VisibilityOff) {
                            browserViewModel.openNewTab(data.url, isIncognito = true)
                            browserViewModel.dismissLongPress()
                        }
                        SheetActionRow("Download via MediaX", Icons.Rounded.VideoLibrary) {
                            browserViewModel.dismissLongPress()
                            onSendUrlToDownloader(data.url)
                        }
                        SheetActionRow("Save File", Icons.Rounded.Download) {
                            browserViewModel.enqueueBrowserFileDownload(data.url)
                            browserViewModel.dismissLongPress()
                        }
                        SheetActionRow("Copy Link", Icons.Rounded.ContentCopy) {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("URL", data.url))
                            browserViewModel.dismissLongPress()
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { browserViewModel.dismissLongPress() }) { Text("Close") }
                }
            )
        }

        // Permission dialog
        permPrompt?.let { prompt ->
            AlertDialog(
                onDismissRequest = { browserViewModel.resolvePermissionPrompt(false) },
                title = { Text("Permission Request") },
                text = { Text("${prompt.origin} requests access to: ${prompt.labels.joinToString(", ")}") },
                confirmButton = {
                    Button(onClick = { browserViewModel.resolvePermissionPrompt(true) }) { Text("Allow") }
                },
                dismissButton = {
                    TextButton(onClick = { browserViewModel.resolvePermissionPrompt(false) }) { Text("Block") }
                }
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 58.dp)
        )
    }
}

@Composable
private fun InAppBrowserStartPage(
    isIncognito: Boolean,
    searchProvider: SearchProvider,
    adBlockEnabled: Boolean,
    totalBlocked: Long,
    bookmarks: List<WebBookmarkEntity>,
    frequentHistory: List<WebHistoryEntity>,
    onTapSearch: () -> Unit,
    onSelectProvider: (SearchProvider) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenBookmarks: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenPrivateTab: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val bgBrush = Brush.verticalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
            MaterialTheme.colorScheme.background
        )
    )
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
            .testTag("inapp_browser_start_page"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(60.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            if (isIncognito) Icons.Rounded.VisibilityOff else Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    if (isIncognito) "Private Browser" else "MediaX Browser",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    if (isIncognito) "History & cookies are not saved in this tab"
                    else if (adBlockEnabled) "Ad & Tracker Shield ON • $totalBlocked blocked"
                    else "Ad & Tracker Shield OFF",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(onClick = onTapSearch)
                    .testTag("inapp_browser_start_search")
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Search ${searchProvider.displayName} or enter URL",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SearchProvider.entries) { p ->
                    FilterChip(
                        selected = p == searchProvider,
                        onClick = { onSelectProvider(p) },
                        label = { Text(p.displayName) }
                    )
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StartTile("Bookmarks", Icons.Rounded.Bookmark, onOpenBookmarks, Modifier.weight(1f))
                StartTile("History", Icons.Rounded.History, onOpenHistory, Modifier.weight(1f))
                StartTile("Private", Icons.Rounded.VisibilityOff, onOpenPrivateTab, Modifier.weight(1f))
                StartTile("Settings", Icons.Rounded.Settings, onOpenSettings, Modifier.weight(1f))
            }
        }

        if (bookmarks.isNotEmpty()) {
            item { Text("Bookmarks", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(bookmarks.take(8), key = { it.id }) { bm ->
                        SiteChipCard(bm.title, bm.url) { onOpenUrl(bm.url) }
                    }
                }
            }
        }

        if (frequentHistory.isNotEmpty()) {
            item { Text("Frequently Visited", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(frequentHistory.take(8), key = { it.url }) { h ->
                        SiteChipCard(h.title, h.url) { onOpenUrl(h.url) }
                    }
                }
            }
        } else if (bookmarks.isEmpty()) {
            item { Text("Quick Sites", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
            val defaults = listOf(
                "Wikipedia" to "https://www.wikipedia.org",
                "DuckDuckGo" to "https://duckduckgo.com",
                "GitHub" to "https://github.com",
                "YouTube" to "https://m.youtube.com"
            )
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(defaults) { (name, url) ->
                        SiteChipCard(name, url) { onOpenUrl(url) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StartTile(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier
            .height(68.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(4.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@Composable
private fun SiteChipCard(title: String, url: String, onClick: () -> Unit) {
    val host = BrowserUrlUtils.extractHost(url).ifBlank { url }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier
            .width(104.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(host.firstOrNull()?.uppercase() ?: "W", fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SheetActionRow(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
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
