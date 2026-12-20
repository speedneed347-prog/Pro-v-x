package com.mediax.browser.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.mediax.browser.data.BookmarkEntity
import com.mediax.browser.data.BookmarkFolderEntity
import com.mediax.browser.data.BrowserDatabase
import com.mediax.browser.data.BrowserDownloadEntity
import com.mediax.browser.data.BrowserPreferences
import com.mediax.browser.data.BrowserRepository
import com.mediax.browser.data.HistoryEntity
import com.mediax.browser.data.SearchHistoryEntity
import com.mediax.browser.data.SitePrivacyEntity
import com.mediax.browser.domain.BROWSER_HOME_URL
import com.mediax.browser.domain.BrowserSettings
import com.mediax.browser.domain.BrowserSubScreen
import com.mediax.browser.domain.BrowserTab
import com.mediax.browser.domain.BrowserThemeMode
import com.mediax.browser.domain.ClearDataOptions
import com.mediax.browser.domain.LongPressTarget
import com.mediax.browser.domain.PendingWebPermission
import com.mediax.browser.domain.PrivacyStats
import com.mediax.browser.domain.ResolvedNavigation
import com.mediax.browser.domain.SavedTabSnapshot
import com.mediax.browser.domain.SearchEngine
import com.mediax.browser.domain.SearchSuggestionItem
import com.mediax.browser.domain.SuggestionSource
import com.mediax.browser.domain.UrlResolver
import com.mediax.browser.download.BrowserDownloadManager
import com.mediax.browser.privacy.BlockCategory
import com.mediax.browser.privacy.SearchSuggestionsClient
import com.mediax.browser.webview.BrowserWebCallbacks
import com.mediax.browser.webview.BrowserWebViewManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Completely standalone ViewModel for ShieldX Mini Browser.
 * Owns its own Room database (`browser_database.db`), DataStore (`mediax_browser_prefs`),
 * WebView pool, and Scoped-Storage download manager.
 */
class BrowserViewModel(application: Application) : AndroidViewModel(application) {

    private val database: BrowserDatabase = Room.databaseBuilder(
        application,
        BrowserDatabase::class.java,
        "browser_database.db"
    ).addCallback(BrowserDatabase.SEED_CALLBACK)
        .build()

    private val preferences = BrowserPreferences(application)
    val repository = BrowserRepository(database.browserDao(), preferences)
    val downloadManager = BrowserDownloadManager(application, repository)

    private val _tabs = MutableStateFlow(listOf(BrowserTab(url = BROWSER_HOME_URL, title = "New Tab")))
    val tabs: StateFlow<List<BrowserTab>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow(_tabs.value.first().id)
    val activeTabId: StateFlow<String> = _activeTabId.asStateFlow()

    val activeTab: StateFlow<BrowserTab> = combine(_tabs, _activeTabId) { list, activeId ->
        list.firstOrNull { it.id == activeId } ?: list.firstOrNull() ?: BrowserTab()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, _tabs.value.first())

    val settings: StateFlow<BrowserSettings> = repository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, BrowserSettings())

    val privacyStats: StateFlow<PrivacyStats> = repository.privacyStats
        .stateIn(viewModelScope, SharingStarted.Eagerly, PrivacyStats())

    val folders: StateFlow<List<BookmarkFolderEntity>> = repository.folders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val bookmarks: StateFlow<List<BookmarkEntity>> = repository.bookmarks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentHistory: StateFlow<List<HistoryEntity>> = repository.recentHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val frequentHistory: StateFlow<List<HistoryEntity>> = repository.frequentHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val searchHistory: StateFlow<List<SearchHistoryEntity>> = repository.searchHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloads: StateFlow<List<BrowserDownloadEntity>> = repository.downloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val sitePrivacyCache = MutableStateFlow<Map<String, SitePrivacyEntity>>(emptyMap())
    val sitePrivacyMap: StateFlow<Map<String, SitePrivacyEntity>> = sitePrivacyCache.asStateFlow()

    private val _subScreen = MutableStateFlow(BrowserSubScreen.NONE)
    val subScreen: StateFlow<BrowserSubScreen> = _subScreen.asStateFlow()

    private val _isAddressEditing = MutableStateFlow(false)
    val isAddressEditing: StateFlow<Boolean> = _isAddressEditing.asStateFlow()

    private val _addressInput = MutableStateFlow("")
    val addressInput: StateFlow<String> = _addressInput.asStateFlow()

    private val _suggestions = MutableStateFlow<List<SearchSuggestionItem>>(emptyList())
    val suggestions: StateFlow<List<SearchSuggestionItem>> = _suggestions.asStateFlow()

    private val _longPressTarget = MutableStateFlow<LongPressTarget?>(null)
    val longPressTarget: StateFlow<LongPressTarget?> = _longPressTarget.asStateFlow()

    private val _pendingPermission = MutableStateFlow<PendingWebPermission?>(null)
    val pendingPermission: StateFlow<PendingWebPermission?> = _pendingPermission.asStateFlow()

    private var pendingGeoCallback: GeolocationPermissions.Callback? = null
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null

    private val _fileChooserTrigger = MutableSharedFlow<WebChromeClient.FileChooserParams?>(extraBufferCapacity = 2)
    val fileChooserTrigger = _fileChooserTrigger.asSharedFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val toastEvents = _toastEvents.asSharedFlow()

    private var suggestJob: Job? = null
    private var persistTabsJob: Job? = null
    private var currentSystemDark = true

    val webViewManager: BrowserWebViewManager = BrowserWebViewManager(
        context = application,
        callbacks = object : BrowserWebCallbacks {
            override fun getSettings(): BrowserSettings = settings.value

            override fun getSitePrivacy(host: String): SitePrivacyEntity? =
                sitePrivacyCache.value[host.lowercase().removePrefix("www.")]

            override fun getTabById(tabId: String): BrowserTab? =
                _tabs.value.firstOrNull { it.id == tabId }

            override fun onTabUpdated(tabId: String, transform: (BrowserTab) -> BrowserTab) {
                _tabs.update { list ->
                    list.map { if (it.id == tabId) transform(it) else it }
                }
            }

            override fun onPageCommitted(tabId: String, url: String, title: String, isIncognito: Boolean) {
                if (!isIncognito) {
                    viewModelScope.launch {
                        repository.recordVisit(url, title)
                    }
                    scheduleSaveTabsSnapshot()
                }
            }

            override fun onBlockedResource(tabId: String, category: BlockCategory, host: String) {
                _tabs.update { list ->
                    list.map { tab ->
                        if (tab.id != tabId) return@map tab
                        val updatedHosts = if (host.isNotBlank() && host !in tab.blockedHosts && tab.blockedHosts.size < 40) {
                            tab.blockedHosts + host
                        } else {
                            tab.blockedHosts
                        }
                        when (category) {
                            BlockCategory.AD -> tab.copy(
                                blockedAdsCount = tab.blockedAdsCount + 1,
                                blockedHosts = updatedHosts
                            )
                            BlockCategory.TRACKER -> tab.copy(
                                blockedTrackersCount = tab.blockedTrackersCount + 1,
                                blockedHosts = updatedHosts
                            )
                            BlockCategory.NONE -> tab
                        }
                    }
                }
                viewModelScope.launch {
                    when (category) {
                        BlockCategory.AD -> repository.incrementAdsBlocked()
                        BlockCategory.TRACKER -> repository.incrementTrackersBlocked()
                        BlockCategory.NONE -> Unit
                    }
                }
            }

            override fun onPopupBlocked(tabId: String, targetUrl: String?) {
                _tabs.update { list ->
                    list.map {
                        if (it.id == tabId) it.copy(blockedPopupsCount = it.blockedPopupsCount + 1) else it
                    }
                }
                viewModelScope.launch { repository.incrementPopupsBlocked() }
                _toastEvents.tryEmit("Blocked pop-up window")
            }

            override fun onOpenUrlInNewTab(url: String, incognito: Boolean) {
                openNewTab(initialUrl = url, isIncognito = incognito)
            }

            override fun onExternalScheme(url: String) {
                if (url.startsWith("mailto:", true) || url.startsWith("tel:", true) || url.startsWith("sms:", true)) {
                    runCatching {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        getApplication<Application>().startActivity(intent)
                    }.onFailure {
                        _toastEvents.tryEmit("No app found to open link")
                    }
                } else {
                    _toastEvents.tryEmit("Blocked external link scheme")
                }
            }

            override fun onDownloadRequested(
                url: String,
                userAgent: String?,
                contentDisposition: String?,
                mimeType: String?
            ) {
                val started = downloadManager.enqueueDownload(url, userAgent, contentDisposition, mimeType)
                if (started) {
                    _toastEvents.tryEmit("Download started — check Downloads")
                } else {
                    _toastEvents.tryEmit("Only http/https downloads are allowed")
                }
            }

            override fun onLongPress(target: LongPressTarget) {
                _longPressTarget.value = target
            }

            override fun onPermissionRequested(request: PendingWebPermission) {
                _pendingPermission.value = request
            }

            override fun onGeolocationRequested(origin: String, callback: GeolocationPermissions.Callback) {
                pendingGeoCallback?.invoke(origin, false, false)
                pendingGeoCallback = callback
                _pendingPermission.value = PendingWebPermission(
                    origin = origin,
                    labels = listOf("Location"),
                    isGeolocation = true
                )
            }

            override fun onFileChooserRequested(
                callback: ValueCallback<Array<Uri>>,
                params: WebChromeClient.FileChooserParams?
            ) {
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = callback
                _fileChooserTrigger.tryEmit(params)
            }

            override fun onRenderProcessCrashed(tabId: String) {
                _tabs.update { list ->
                    list.map { if (it.id == tabId) it.copy(crashed = true, isLoading = false) else it }
                }
                _toastEvents.tryEmit("Tab crashed — tap Reload to recover")
            }
        }
    )

    init {
        viewModelScope.launch {
            repository.allSitePrivacy.collect { rules ->
                sitePrivacyCache.value = rules.associateBy { it.host }
            }
        }
        viewModelScope.launch {
            val (saved, activeId) = repository.restoreTabsSnapshot()
            if (saved.isNotEmpty()) {
                val restored = saved.map { snap ->
                    BrowserTab(
                        id = snap.id,
                        url = snap.url.ifBlank { BROWSER_HOME_URL },
                        title = snap.title.ifBlank { "New Tab" },
                        isDesktopMode = snap.isDesktopMode
                    )
                }
                _tabs.value = restored
                _activeTabId.value = restored.firstOrNull { it.id == activeId }?.id ?: restored.first().id
            }
        }
    }

    fun isDarkThemeActive(systemDark: Boolean): Boolean {
        currentSystemDark = systemDark
        return when (settings.value.themeMode) {
            BrowserThemeMode.DARK -> true
            BrowserThemeMode.LIGHT -> false
            BrowserThemeMode.SYSTEM -> systemDark
        }
    }

    fun setSubScreen(screen: BrowserSubScreen) {
        _subScreen.value = screen
        if (screen != BrowserSubScreen.NONE) {
            _isAddressEditing.value = false
        }
    }

    fun startEditingAddress() {
        val current = activeTab.value
        _addressInput.value = UrlResolver.displayUrl(current.url)
        _isAddressEditing.value = true
        updateSuggestions(_addressInput.value)
    }

    fun stopEditingAddress() {
        _isAddressEditing.value = false
        suggestJob?.cancel()
    }

    fun onAddressInputChanged(input: String) {
        _addressInput.value = input
        updateSuggestions(input)
    }

    private fun updateSuggestions(query: String) {
        suggestJob?.cancel()
        val trimmed = query.trim()

        val localItems = buildList {
            if (trimmed.isNotEmpty() && UrlResolver.isUrlInput(trimmed)) {
                add(
                    SearchSuggestionItem(
                        text = trimmed,
                        url = trimmed,
                        subtitle = "Go to website",
                        source = SuggestionSource.DIRECT_URL
                    )
                )
            }
            searchHistory.value
                .filter { trimmed.isEmpty() || it.query.contains(trimmed, ignoreCase = true) }
                .take(4)
                .forEach {
                    add(SearchSuggestionItem(text = it.query, source = SuggestionSource.SEARCH_HISTORY))
                }
            if (trimmed.isNotEmpty()) {
                bookmarks.value
                    .filter {
                        it.title.contains(trimmed, ignoreCase = true) ||
                            it.url.contains(trimmed, ignoreCase = true)
                    }
                    .take(3)
                    .forEach {
                        add(
                            SearchSuggestionItem(
                                text = it.title,
                                url = it.url,
                                subtitle = it.url,
                                source = SuggestionSource.BOOKMARK
                            )
                        )
                    }
                recentHistory.value
                    .filter {
                        it.title.contains(trimmed, ignoreCase = true) ||
                            it.url.contains(trimmed, ignoreCase = true)
                    }
                    .take(3)
                    .forEach {
                        add(
                            SearchSuggestionItem(
                                text = it.title,
                                url = it.url,
                                subtitle = it.url,
                                source = SuggestionSource.HISTORY
                            )
                        )
                    }
            }
        }
        _suggestions.value = localItems

        if (trimmed.length >= 2 && !UrlResolver.isUrlInput(trimmed)) {
            suggestJob = viewModelScope.launch {
                delay(180)
                val engine = settings.value.defaultSearchEngine
                val remote = SearchSuggestionsClient.fetchSuggestions(trimmed, engine)
                val merged = buildList {
                    addAll(localItems)
                    remote.forEach { s ->
                        if (none { it.text.equals(s, ignoreCase = true) && it.url == null }) {
                            add(
                                SearchSuggestionItem(
                                    text = s,
                                    subtitle = "Search ${engine.displayName}",
                                    source = SuggestionSource.ONLINE
                                )
                            )
                        }
                    }
                }.take(12)
                _suggestions.value = merged
            }
        }
    }

    fun submitAddressOrSearch(rawInput: String, isDarkTheme: Boolean = isDarkThemeActive(currentSystemDark)) {
        val currentSettings = settings.value
        val tab = activeTab.value
        when (val resolved = UrlResolver.resolveInput(rawInput, currentSettings.defaultSearchEngine, currentSettings.httpsOnlyUpgrade)) {
            is ResolvedNavigation.Url -> {
                if (resolved.upgradedToHttps) {
                    viewModelScope.launch { repository.incrementHttpsUpgrades() }
                }
                navigateTabTo(tab.id, resolved.url, isDarkTheme)
            }
            is ResolvedNavigation.Search -> {
                if (!tab.isIncognito) {
                    viewModelScope.launch { repository.recordSearch(resolved.query) }
                }
                navigateTabTo(tab.id, resolved.searchUrl, isDarkTheme)
            }
            is ResolvedNavigation.Blocked -> {
                _toastEvents.tryEmit(resolved.reason)
            }
        }
        _isAddressEditing.value = false
    }

    fun navigateTabTo(tabId: String, url: String, isDarkTheme: Boolean = isDarkThemeActive(currentSystemDark)) {
        _subScreen.value = BrowserSubScreen.NONE
        _isAddressEditing.value = false
        _tabs.update { list ->
            list.map {
                if (it.id == tabId) {
                    it.copy(
                        url = url,
                        title = if (url == BROWSER_HOME_URL) "New Tab" else it.title,
                        crashed = false,
                        isLoading = url != BROWSER_HOME_URL,
                        progress = if (url == BROWSER_HOME_URL) 0 else 5,
                        lastActiveAtMs = System.currentTimeMillis()
                    )
                } else it
            }
        }
        webViewManager.loadUrl(tabId, url, isDarkTheme)
        scheduleSaveTabsSnapshot()
    }

    fun openNewTab(
        initialUrl: String = settings.value.homepageUrl,
        isIncognito: Boolean = false
    ) {
        val tab = BrowserTab(
            url = initialUrl.ifBlank { BROWSER_HOME_URL },
            title = if (isIncognito) "Incognito Tab" else "New Tab",
            isIncognito = isIncognito,
            isDesktopMode = settings.value.desktopModeDefault
        )
        _tabs.update { it + tab }
        _activeTabId.value = tab.id
        _subScreen.value = BrowserSubScreen.NONE
        _isAddressEditing.value = false
        webViewManager.pauseAllExcept(tab.id)
        if (!isIncognito) scheduleSaveTabsSnapshot()
    }

    fun switchToTab(tabId: String) {
        if (_tabs.value.none { it.id == tabId }) return
        _activeTabId.value = tabId
        _tabs.update { list ->
            list.map { if (it.id == tabId) it.copy(lastActiveAtMs = System.currentTimeMillis()) else it }
        }
        webViewManager.pauseAllExcept(tabId)
        _subScreen.value = BrowserSubScreen.NONE
        _isAddressEditing.value = false
        scheduleSaveTabsSnapshot()
    }

    fun closeTab(tabId: String) {
        val target = _tabs.value.firstOrNull { it.id == tabId } ?: return
        webViewManager.destroyTab(tabId, target.isIncognito)

        val remaining = _tabs.value.filterNot { it.id == tabId }
        if (target.isIncognito && remaining.none { it.isIncognito }) {
            webViewManager.clearIncognitoSession()
        }

        if (remaining.isEmpty()) {
            val fresh = BrowserTab(url = BROWSER_HOME_URL, title = "New Tab")
            _tabs.value = listOf(fresh)
            _activeTabId.value = fresh.id
        } else {
            _tabs.value = remaining
            if (_activeTabId.value == tabId) {
                _activeTabId.value = remaining.last().id
            }
        }
        scheduleSaveTabsSnapshot()
    }

    fun closeAllIncognitoTabs() {
        val incog = _tabs.value.filter { it.isIncognito }
        incog.forEach { webViewManager.destroyTab(it.id, wasIncognito = true) }
        webViewManager.clearIncognitoSession()
        val remaining = _tabs.value.filterNot { it.isIncognito }
        if (remaining.isEmpty()) {
            val fresh = BrowserTab(url = BROWSER_HOME_URL, title = "New Tab")
            _tabs.value = listOf(fresh)
            _activeTabId.value = fresh.id
        } else {
            _tabs.value = remaining
            if (_tabs.value.none { it.id == _activeTabId.value }) {
                _activeTabId.value = remaining.last().id
            }
        }
        _toastEvents.tryEmit("Closed all Incognito tabs")
        scheduleSaveTabsSnapshot()
    }

    fun goBack(): Boolean {
        val tab = activeTab.value
        if (tab.isHome) return false
        val wentBack = webViewManager.goBack(tab.id)
        if (!wentBack) {
            navigateTabTo(tab.id, BROWSER_HOME_URL)
        }
        return true
    }

    fun goForward() {
        webViewManager.goForward(activeTab.value.id)
    }

    fun reloadOrStop(isDarkTheme: Boolean = isDarkThemeActive(currentSystemDark)) {
        val tab = activeTab.value
        if (tab.crashed) {
            navigateTabTo(tab.id, tab.url, isDarkTheme)
            return
        }
        if (tab.isLoading) {
            webViewManager.stopLoading(tab.id)
            _tabs.update { list -> list.map { if (it.id == tab.id) it.copy(isLoading = false) else it } }
        } else if (!tab.isHome) {
            webViewManager.reload(tab.id)
        }
    }

    fun goHome() {
        navigateTabTo(activeTab.value.id, settings.value.homepageUrl)
    }

    fun toggleDesktopModeForActiveTab(isDarkTheme: Boolean = isDarkThemeActive(currentSystemDark)) {
        val tab = activeTab.value
        val newDesktop = !tab.isDesktopMode
        _tabs.update { list ->
            list.map { if (it.id == tab.id) it.copy(isDesktopMode = newDesktop) else it }
        }
        if (tab.host.isNotEmpty()) {
            viewModelScope.launch {
                val existing = sitePrivacyCache.value[tab.host] ?: SitePrivacyEntity(host = tab.host)
                repository.saveSitePrivacy(existing.copy(desktopMode = newDesktop))
            }
        }
        if (!tab.isHome) {
            webViewManager.applySettingsToAll(listOf(tab.copy(isDesktopMode = newDesktop)), isDarkTheme)
            webViewManager.reload(tab.id)
        }
        _toastEvents.tryEmit(if (newDesktop) "Desktop site enabled" else "Mobile site enabled")
    }

    // Per-site Privacy controls
    fun updateSitePrivacy(host: String, transform: (SitePrivacyEntity) -> SitePrivacyEntity) {
        val clean = host.lowercase().removePrefix("www.")
        if (clean.isBlank()) return
        viewModelScope.launch {
            val current = sitePrivacyCache.value[clean] ?: SitePrivacyEntity(
                host = clean,
                blockAds = settings.value.blockAds,
                blockTrackers = settings.value.blockTrackers,
                javaScriptEnabled = settings.value.javaScriptEnabled,
                cookiesEnabled = settings.value.cookiesEnabled,
                desktopMode = activeTab.value.isDesktopMode
            )
            val updated = transform(current)
            repository.saveSitePrivacy(updated)
            sitePrivacyCache.update { it + (clean to updated) }
            webViewManager.applySettingsToAll(_tabs.value, isDarkThemeActive(currentSystemDark))
            if (activeTab.value.host == clean && !activeTab.value.isHome) {
                webViewManager.reload(activeTab.value.id)
            }
        }
    }

    // Global Settings
    fun updateSettings(transform: (BrowserSettings) -> BrowserSettings) {
        viewModelScope.launch {
            repository.updateSettings(transform)
            val dark = isDarkThemeActive(currentSystemDark)
            webViewManager.applySettingsToAll(_tabs.value, dark)
        }
    }

    fun selectSearchEngine(engine: SearchEngine) {
        updateSettings { it.copy(defaultSearchEngine = engine) }
        _toastEvents.tryEmit("Search engine: ${engine.displayName}")
    }

    // Clear Data
    fun clearData(options: ClearDataOptions) {
        viewModelScope.launch {
            if (options.history) repository.clearHistory()
            if (options.searchHistory) repository.clearSearchHistory()
            if (options.downloadsHistory) repository.clearDownloads()
            if (options.siteData) repository.clearSitePrivacy()
            webViewManager.clearBrowserData(
                cookies = options.cookies,
                cache = options.cache,
                siteData = options.siteData
            )
            if (options.history && options.siteData) {
                repository.resetPrivacyStats()
            }
            _toastEvents.tryEmit("Selected browsing data cleared")
        }
    }

    // Bookmarks & Folders
    fun saveBookmark(title: String, url: String, folderId: String, existingId: String? = null) {
        viewModelScope.launch {
            repository.saveBookmark(title, url, folderId, existingId)
            _toastEvents.tryEmit(if (existingId != null) "Bookmark updated" else "Bookmark added")
        }
    }

    fun deleteBookmark(id: String) {
        viewModelScope.launch {
            repository.deleteBookmark(id)
            _toastEvents.tryEmit("Bookmark deleted")
        }
    }

    fun addFolder(name: String) {
        viewModelScope.launch {
            repository.addFolder(name)
            _toastEvents.tryEmit("Folder created")
        }
    }

    fun deleteCustomFolder(folderId: String) {
        viewModelScope.launch {
            repository.deleteCustomFolder(folderId)
        }
    }

    // History
    fun deleteHistoryEntry(url: String) {
        viewModelScope.launch { repository.deleteHistoryEntry(url) }
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearHistory()
            _toastEvents.tryEmit("History cleared")
        }
    }

    fun deleteSearchQuery(query: String) {
        viewModelScope.launch { repository.deleteSearchQuery(query) }
    }

    // Long press actions
    fun dismissLongPress() {
        _longPressTarget.value = null
    }

    // Permission prompt actions
    fun resolvePendingPermission(granted: Boolean) {
        val pending = _pendingPermission.value ?: return
        if (pending.isGeolocation) {
            pendingGeoCallback?.invoke(pending.origin, granted, false)
            pendingGeoCallback = null
        } else {
            if (granted) {
                pending.permissionRequest?.grant(pending.permissionRequest.resources)
            } else {
                pending.permissionRequest?.deny()
            }
        }
        _pendingPermission.value = null
    }

    fun deliverFileChooserResult(uris: Array<Uri>?) {
        pendingFileCallback?.onReceiveValue(uris)
        pendingFileCallback = null
    }

    fun onHostPaused() {
        webViewManager.pauseAll()
    }

    fun onHostResumed() {
        webViewManager.resumeActive(_activeTabId.value)
    }

    private fun scheduleSaveTabsSnapshot() {
        persistTabsJob?.cancel()
        persistTabsJob = viewModelScope.launch {
            delay(450)
            val normalTabs = _tabs.value.filterNot { it.isIncognito }.map {
                SavedTabSnapshot(it.id, it.url, it.title, it.isDesktopMode)
            }
            val activeNormalId = normalTabs.firstOrNull { it.id == _activeTabId.value }?.id
                ?: normalTabs.firstOrNull()?.id.orEmpty()
            repository.saveTabsSnapshot(normalTabs, activeNormalId)
        }
    }

    override fun onCleared() {
        super.onCleared()
        webViewManager.destroyAll()
        database.close()
    }
}
