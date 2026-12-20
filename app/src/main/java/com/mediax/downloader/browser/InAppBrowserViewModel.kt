package com.mediax.downloader.browser

import android.annotation.SuppressLint
import android.app.Application
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.os.Environment
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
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
import org.json.JSONArray
import org.json.JSONTokener
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private val VIDEO_STREAM_REGEX = Regex("""\.(mp4|m3u8|mpd|webm|mov|mkv)(\?|$)""", RegexOption.IGNORE_CASE)
private val VIDEO_ACCEPT_HINTS = listOf("video/", "application/vnd.apple.mpegurl", "application/x-mpegurl", "application/dash+xml")

private const val SAFE_DOM_VIDEO_PROBE = """
(function() {
  var list = [];
  function add(u, lbl) {
    if (!u) return;
    if (u.startsWith('//')) u = window.location.protocol + u;
    if (!u.startsWith('http://') && !u.startsWith('https://')) return;
    if (list.length < 25 && !list.some(function(x){ return x.url === u; })) {
      list.push({url: u, label: lbl});
    }
  }
  document.querySelectorAll('video').forEach(function(v) {
    add(v.currentSrc || v.src, 'HTML5 Video');
    v.querySelectorAll('source').forEach(function(s) { add(s.src, 'Video Source'); });
  });
  document.querySelectorAll('iframe').forEach(function(f) {
    var src = f.src || '';
    if (/embed|player|video|youtube|vimeo|dailymotion|stream/i.test(src)) {
      add(src, 'Embedded Player');
    }
  });
  return JSON.stringify(list);
})();
"""

class InAppBrowserViewModel(application: Application) : AndroidViewModel(application) {

    private val db = Room.databaseBuilder(
        application,
        InAppBrowserDb::class.java,
        "inapp_browser.db"
    ).build()
    private val dao = db.browserDao()
    private val sp = application.getSharedPreferences("inapp_browser_prefs", Context.MODE_PRIVATE)

    private val webViews = ConcurrentHashMap<String, WebView>()
    private val maxLiveBackgroundTabs = 4
    private val desktopUa =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    private val _prefs = MutableStateFlow(loadPrefs())
    val prefs: StateFlow<InAppBrowserPrefs> = _prefs.asStateFlow()

    private val _tabs = MutableStateFlow(listOf(BrowserTabItem()))
    val tabs: StateFlow<List<BrowserTabItem>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow(_tabs.value.first().id)
    val activeTabId: StateFlow<String> = _activeTabId.asStateFlow()

    val activeTab: StateFlow<BrowserTabItem> = combine(_tabs, _activeTabId) { list, id ->
        list.firstOrNull { it.id == id } ?: list.first()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, _tabs.value.first())

    private val _overlay = MutableStateFlow(BrowserOverlay.NONE)
    val overlay: StateFlow<BrowserOverlay> = _overlay.asStateFlow()

    private val _isEditingUrl = MutableStateFlow(false)
    val isEditingUrl: StateFlow<Boolean> = _isEditingUrl.asStateFlow()

    private val _urlDraft = MutableStateFlow("")
    val urlDraft: StateFlow<String> = _urlDraft.asStateFlow()

    private val _longPressLink = MutableStateFlow<LongPressLinkData?>(null)
    val longPressLink: StateFlow<LongPressLinkData?> = _longPressLink.asStateFlow()

    private val _permissionPrompt = MutableStateFlow<SitePermissionPrompt?>(null)
    val permissionPrompt: StateFlow<SitePermissionPrompt?> = _permissionPrompt.asStateFlow()

    private val _totalBlocked = MutableStateFlow(sp.getLong("total_blocked", 0L))
    val totalBlocked: StateFlow<Long> = _totalBlocked.asStateFlow()

    val bookmarks: StateFlow<List<WebBookmarkEntity>> = dao.observeBookmarks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentHistory: StateFlow<List<WebHistoryEntity>> = dao.observeRecentHistory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val frequentHistory: StateFlow<List<WebHistoryEntity>> = dao.observeFrequentHistory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val toast = _toast.asSharedFlow()

    private val _fileChooserRequest = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    val fileChooserRequest = _fileChooserRequest.asSharedFlow()

    private var geoCallback: GeolocationPermissions.Callback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    private fun loadPrefs(): InAppBrowserPrefs {
        val providerName = sp.getString("search_provider", SearchProvider.GOOGLE.name)
        val provider = SearchProvider.entries.firstOrNull { it.name == providerName } ?: SearchProvider.GOOGLE
        return InAppBrowserPrefs(
            searchProvider = provider,
            adBlockEnabled = sp.getBoolean("ad_block", true),
            javaScriptEnabled = sp.getBoolean("js_enabled", true),
            cookiesEnabled = sp.getBoolean("cookies_enabled", true),
            blockPopups = sp.getBoolean("block_popups", true),
            desktopDefault = sp.getBoolean("desktop_default", false),
            darkMode = sp.getBoolean("dark_mode", true)
        )
    }

    fun updatePrefs(transform: (InAppBrowserPrefs) -> InAppBrowserPrefs) {
        val updated = transform(_prefs.value)
        _prefs.value = updated
        sp.edit()
            .putString("search_provider", updated.searchProvider.name)
            .putBoolean("ad_block", updated.adBlockEnabled)
            .putBoolean("js_enabled", updated.javaScriptEnabled)
            .putBoolean("cookies_enabled", updated.cookiesEnabled)
            .putBoolean("block_popups", updated.blockPopups)
            .putBoolean("desktop_default", updated.desktopDefault)
            .putBoolean("dark_mode", updated.darkMode)
            .apply()
        _tabs.value.forEach { tab ->
            webViews[tab.id]?.let { applyWebSettings(it, tab) }
        }
    }

    fun setOverlay(target: BrowserOverlay) {
        _overlay.value = target
        if (target != BrowserOverlay.NONE) _isEditingUrl.value = false
    }

    fun startEditingUrl() {
        _urlDraft.value = if (activeTab.value.isHome) "" else activeTab.value.url
        _isEditingUrl.value = true
    }

    fun stopEditingUrl() {
        _isEditingUrl.value = false
    }

    fun onUrlDraftChanged(text: String) {
        _urlDraft.value = text
    }

    fun submitInput(raw: String) {
        when (val parsed = BrowserUrlUtils.parseInput(raw, _prefs.value.searchProvider)) {
            is ParsedBrowserInput.OpenUrl -> navigateActiveTo(parsed.url)
            is ParsedBrowserInput.RunSearch -> navigateActiveTo(parsed.searchUrl)
            is ParsedBrowserInput.Blocked -> _toast.tryEmit(parsed.message)
        }
        _isEditingUrl.value = false
    }

    fun navigateActiveTo(url: String) {
        val id = activeTab.value.id
        _overlay.value = BrowserOverlay.NONE
        _isEditingUrl.value = false
        updateTab(id) {
            it.copy(
                url = url,
                title = if (url == NOVA_HOME_URL) "New Tab" else it.title,
                isLoading = url != NOVA_HOME_URL,
                progress = if (url == NOVA_HOME_URL) 0 else 8,
                hasSslError = false,
                sslErrorText = null,
                detectedVideos = emptyList(),
                blockedCount = 0,
                crashed = false,
                lastActiveMs = System.currentTimeMillis()
            )
        }
        if (url == NOVA_HOME_URL) {
            webViews[id]?.stopLoading()
        } else {
            getOrCreateWebView(activeTab.value).loadUrl(url)
        }
    }

    fun openNewTab(initialUrl: String = NOVA_HOME_URL, isIncognito: Boolean = false) {
        val newTab = BrowserTabItem(
            url = initialUrl.ifBlank { NOVA_HOME_URL },
            title = if (isIncognito) "Private Tab" else "New Tab",
            isIncognito = isIncognito,
            isDesktopMode = _prefs.value.desktopDefault
        )
        _tabs.update { it + newTab }
        _activeTabId.value = newTab.id
        _overlay.value = BrowserOverlay.NONE
        _isEditingUrl.value = false
        pauseInactiveTabs(newTab.id)
    }

    fun selectTab(tabId: String) {
        if (_tabs.value.none { it.id == tabId }) return
        _activeTabId.value = tabId
        updateTab(tabId) { it.copy(lastActiveMs = System.currentTimeMillis()) }
        pauseInactiveTabs(tabId)
        _overlay.value = BrowserOverlay.NONE
        _isEditingUrl.value = false
    }

    fun closeTab(tabId: String) {
        val victim = _tabs.value.firstOrNull { it.id == tabId } ?: return
        destroyWebView(tabId, victim.isIncognito)
        val remaining = _tabs.value.filterNot { it.id == tabId }
        if (remaining.isEmpty()) {
            val fresh = BrowserTabItem()
            _tabs.value = listOf(fresh)
            _activeTabId.value = fresh.id
        } else {
            _tabs.value = remaining
            if (_activeTabId.value == tabId) {
                _activeTabId.value = remaining.last().id
            }
        }
    }

    fun closeAllIncognito() {
        val incog = _tabs.value.filter { it.isIncognito }
        incog.forEach { destroyWebView(it.id, wasIncognito = true) }
        val remaining = _tabs.value.filterNot { it.isIncognito }
        if (remaining.isEmpty()) {
            val fresh = BrowserTabItem()
            _tabs.value = listOf(fresh)
            _activeTabId.value = fresh.id
        } else {
            _tabs.value = remaining
            if (_tabs.value.none { it.id == _activeTabId.value }) {
                _activeTabId.value = remaining.last().id
            }
        }
        _toast.tryEmit("Closed all private tabs")
    }

    fun goBack(): Boolean {
        val tab = activeTab.value
        if (tab.isHome) return false
        val wv = webViews[tab.id]
        return if (wv != null && wv.canGoBack()) {
            wv.goBack()
            true
        } else {
            navigateActiveTo(NOVA_HOME_URL)
            true
        }
    }

    fun goForward() {
        val wv = webViews[activeTab.value.id]
        if (wv != null && wv.canGoForward()) wv.goForward()
    }

    fun goHome() {
        navigateActiveTo(NOVA_HOME_URL)
    }

    fun reloadOrStop() {
        val tab = activeTab.value
        if (tab.crashed) {
            navigateActiveTo(tab.url)
            return
        }
        val wv = webViews[tab.id] ?: return
        if (tab.isLoading) {
            wv.stopLoading()
            updateTab(tab.id) { it.copy(isLoading = false) }
        } else if (!tab.isHome) {
            wv.reload()
        }
    }

    fun toggleDesktopMode() {
        val tab = activeTab.value
        val next = !tab.isDesktopMode
        updateTab(tab.id) { it.copy(isDesktopMode = next) }
        webViews[tab.id]?.let {
            applyWebSettings(it, tab.copy(isDesktopMode = next))
            if (!tab.isHome) it.reload()
        }
        _toast.tryEmit(if (next) "Desktop site enabled" else "Mobile site enabled")
    }

    fun scanPageForVideosAndOpenSheet() {
        val tab = activeTab.value
        if (tab.isHome) {
            _toast.tryEmit("Open a webpage first to find videos")
            return
        }
        val wv = webViews[tab.id]
        if (wv == null) {
            _overlay.value = BrowserOverlay.DETECTED_VIDEOS
            return
        }
        wv.evaluateJavascript(SAFE_DOM_VIDEO_PROBE) { raw ->
            runCatching {
                val cleaned = raw?.trim() ?: return@runCatching
                if (cleaned.isEmpty() || cleaned == "null") return@runCatching
                val json = JSONTokener(cleaned).nextValue() as? String ?: return@runCatching
                val arr = JSONArray(json)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val u = obj.optString("url")
                    val lbl = obj.optString("label", "Detected Video")
                    recordDetectedVideo(tab.id, u, lbl)
                }
            }
            _overlay.value = BrowserOverlay.DETECTED_VIDEOS
        }
    }

    fun toggleBookmarkForActivePage() {
        val tab = activeTab.value
        if (tab.isHome || !BrowserUrlUtils.isSafeHttpUrl(tab.url)) return
        viewModelScope.launch {
            val existing = dao.getBookmarkByUrl(tab.url)
            if (existing != null) {
                dao.deleteBookmark(existing.id)
                _toast.tryEmit("Bookmark removed")
            } else {
                dao.upsertBookmark(
                    WebBookmarkEntity(
                        id = UUID.randomUUID().toString(),
                        title = tab.title.ifBlank { tab.host.ifBlank { tab.url } },
                        url = tab.url,
                        createdAtMs = System.currentTimeMillis()
                    )
                )
                _toast.tryEmit("Bookmark saved")
            }
        }
    }

    fun saveBookmark(title: String, url: String) {
        if (!BrowserUrlUtils.isSafeHttpUrl(url)) {
            _toast.tryEmit("Enter a valid http/https URL")
            return
        }
        viewModelScope.launch {
            val existing = dao.getBookmarkByUrl(url)
            dao.upsertBookmark(
                WebBookmarkEntity(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    title = title.trim().ifEmpty { url },
                    url = url.trim(),
                    createdAtMs = existing?.createdAtMs ?: System.currentTimeMillis()
                )
            )
            _toast.tryEmit("Bookmark saved")
        }
    }

    fun deleteBookmark(id: String) {
        viewModelScope.launch { dao.deleteBookmark(id) }
    }

    fun deleteHistoryEntry(url: String) {
        viewModelScope.launch { dao.deleteHistory(url) }
    }

    fun clearBrowsingData(history: Boolean = true, cookies: Boolean = true, cache: Boolean = true) {
        viewModelScope.launch {
            if (history) dao.clearHistory()
            if (cookies) {
                runCatching {
                    CookieManager.getInstance().removeAllCookies(null)
                    CookieManager.getInstance().flush()
                }
            }
            if (cache) {
                webViews.values.forEach { it.clearCache(true) }
                runCatching { WebStorage.getInstance().deleteAllData() }
            }
            _toast.tryEmit("Browsing data cleared")
        }
    }

    fun dismissLongPress() {
        _longPressLink.value = null
    }

    fun resolvePermissionPrompt(grant: Boolean) {
        val prompt = _permissionPrompt.value ?: return
        if (prompt.isGeolocation) {
            geoCallback?.invoke(prompt.origin, grant, false)
            geoCallback = null
        } else {
            if (grant) prompt.request?.grant(prompt.request.resources)
            else prompt.request?.deny()
        }
        _permissionPrompt.value = null
    }

    fun deliverFileResult(uris: Array<Uri>?) {
        fileCallback?.onReceiveValue(uris)
        fileCallback = null
    }

    fun onHostPause() {
        webViews.values.forEach { it.onPause() }
    }

    fun onHostResume() {
        webViews[_activeTabId.value]?.onResume()
    }

    fun getOrCreateWebView(tab: BrowserTabItem): WebView {
        webViews[tab.id]?.let { existing ->
            applyWebSettings(existing, tab)
            return existing
        }

        val wv = WebView(getApplication()).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isFocusable = true
            isFocusableInTouchMode = true
        }
        configureWebView(wv, tab)
        webViews[tab.id] = wv

        if (!tab.isHome && BrowserUrlUtils.isSafeHttpUrl(tab.url)) {
            wv.loadUrl(tab.url)
        }
        trimBackgroundTabs(tab.id)
        return wv
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(wv: WebView, tab: BrowserTabItem) {
        applyWebSettings(wv, tab)

        wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            enqueueBrowserFileDownload(url, userAgent, contentDisposition, mimeType)
        }

        wv.setOnLongClickListener {
            val hit = wv.hitTestResult
            when (hit.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE,
                WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                    val extra = hit.extra
                    if (!extra.isNullOrBlank()) {
                        _longPressLink.value = LongPressLinkData(extra, isImage = false)
                        return@setOnLongClickListener true
                    }
                }
                WebView.HitTestResult.IMAGE_TYPE -> {
                    val extra = hit.extra
                    if (!extra.isNullOrBlank()) {
                        _longPressLink.value = LongPressLinkData(extra, isImage = true)
                        return@setOnLongClickListener true
                    }
                }
            }
            false
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val reqUrl = request?.url?.toString() ?: return null
                val current = _tabs.value.firstOrNull { it.id == tab.id } ?: tab
                if (_prefs.value.adBlockEnabled &&
                    BrowserAdFilter.shouldBlock(reqUrl, current.host, request.isForMainFrame)
                ) {
                    updateTab(tab.id) { it.copy(blockedCount = it.blockedCount + 1) }
                    val nextTotal = _totalBlocked.value + 1L
                    _totalBlocked.value = nextTotal
                    sp.edit().putLong("total_blocked", nextTotal).apply()
                    return BrowserAdFilter.emptyResponse()
                }

                // Real video/stream sniffing while browsing
                val accept = request.requestHeaders?.get("Accept").orEmpty().lowercase()
                val looksVideo = VIDEO_STREAM_REGEX.containsMatchIn(reqUrl) ||
                    VIDEO_ACCEPT_HINTS.any { accept.contains(it) }
                if (looksVideo && BrowserUrlUtils.isSafeHttpUrl(reqUrl)) {
                    val label = when {
                        reqUrl.contains(".m3u8", true) -> "HLS Stream (.m3u8)"
                        reqUrl.contains(".mpd", true) -> "DASH Stream (.mpd)"
                        reqUrl.contains(".mp4", true) -> "Direct Video (.mp4)"
                        reqUrl.contains(".webm", true) -> "WebM Video (.webm)"
                        else -> "Detected Media"
                    }
                    view?.post { recordDetectedVideo(tab.id, reqUrl, label) }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val target = uri.toString()
                if (BrowserUrlUtils.isDangerousScheme(target)) return true
                val scheme = uri.scheme?.lowercase() ?: ""
                if (scheme == "http" || scheme == "https") return false
                if (scheme == "mailto" || scheme == "tel" || scheme == "sms") {
                    runCatching {
                        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        getApplication<Application>().startActivity(intent)
                    }
                }
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                val safe = url ?: return
                updateTab(tab.id) {
                    it.copy(
                        url = safe,
                        isLoading = true,
                        progress = 10,
                        isSecureHttps = safe.startsWith("https://", true),
                        isInsecureHttp = safe.startsWith("http://", true),
                        hasSslError = false,
                        sslErrorText = null,
                        detectedVideos = emptyList(),
                        blockedCount = 0,
                        crashed = false,
                        canGoBack = view?.canGoBack() ?: false,
                        canGoForward = view?.canGoForward() ?: false
                    )
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val safe = url ?: return
                val title = view?.title?.takeIf { it.isNotBlank() } ?: safe
                updateTab(tab.id) {
                    it.copy(
                        url = safe,
                        title = title,
                        isLoading = false,
                        progress = 100,
                        canGoBack = view?.canGoBack() ?: false,
                        canGoForward = view?.canGoForward() ?: false
                    )
                }
                val current = _tabs.value.firstOrNull { it.id == tab.id }
                if (current?.isIncognito != true && BrowserUrlUtils.isSafeHttpUrl(safe)) {
                    viewModelScope.launch {
                        val prev = dao.getHistoryByUrl(safe)
                        dao.upsertHistory(
                            WebHistoryEntity(
                                url = safe,
                                title = title,
                                visitCount = (prev?.visitCount ?: 0) + 1,
                                lastVisitedAtMs = System.currentTimeMillis()
                            )
                        )
                    }
                }
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                handler?.cancel()
                val msg = when (error?.primaryError) {
                    SslError.SSL_EXPIRED -> "SSL certificate expired."
                    SslError.SSL_IDMISMATCH -> "Certificate hostname mismatch."
                    SslError.SSL_UNTRUSTED -> "Untrusted certificate authority."
                    else -> "Insecure SSL/TLS certificate."
                }
                updateTab(tab.id) {
                    it.copy(isLoading = false, hasSslError = true, sslErrorText = msg)
                }
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                webViews.remove(tab.id)
                (view?.parent as? ViewGroup)?.removeView(view)
                view?.destroy()
                updateTab(tab.id) { it.copy(crashed = true, isLoading = false) }
                return true
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                updateTab(tab.id) {
                    it.copy(
                        progress = newProgress,
                        isLoading = newProgress < 100,
                        canGoBack = view?.canGoBack() ?: false,
                        canGoForward = view?.canGoForward() ?: false
                    )
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) {
                    updateTab(tab.id) { it.copy(title = title) }
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val hitUrl = view?.hitTestResult?.extra
                if (_prefs.value.blockPopups && !isUserGesture) {
                    _toast.tryEmit("Pop-up blocked")
                    return false
                }
                if (!hitUrl.isNullOrBlank() && BrowserUrlUtils.isSafeHttpUrl(hitUrl)) {
                    val incog = _tabs.value.firstOrNull { it.id == tab.id }?.isIncognito == true
                    openNewTab(hitUrl, incog)
                }
                return false
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val labels = request.resources.mapNotNull {
                    when (it) {
                        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "Camera"
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> "Microphone"
                        else -> null
                    }
                }
                if (labels.isEmpty()) {
                    request.deny()
                    return
                }
                _permissionPrompt.value = SitePermissionPrompt(
                    origin = request.origin?.toString().orEmpty().ifBlank { "This website" },
                    labels = labels,
                    request = request
                )
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                if (callback == null) return
                geoCallback?.invoke(origin, false, false)
                geoCallback = callback
                _permissionPrompt.value = SitePermissionPrompt(
                    origin = origin ?: "This website",
                    labels = listOf("Location"),
                    isGeolocation = true
                )
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                if (filePathCallback == null) return false
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                _fileChooserRequest.tryEmit(Unit)
                return true
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun applyWebSettings(wv: WebView, tab: BrowserTabItem) {
        val p = _prefs.value
        wv.settings.apply {
            javaScriptEnabled = p.javaScriptEnabled
            javaScriptCanOpenWindowsAutomatically = !p.blockPopups
            setSupportMultipleWindows(true)

            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

            domStorageEnabled = !tab.isIncognito
            databaseEnabled = !tab.isIncognito
            cacheMode = if (tab.isIncognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
            @Suppress("DEPRECATION")
            saveFormData = false

            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false

            userAgentString = if (tab.isDesktopMode) desktopUa else WebSettings.getDefaultUserAgent(getApplication())
        }
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(if (tab.isIncognito) false else p.cookiesEnabled)
            cm.setAcceptThirdPartyCookies(wv, false)
        }
    }

    fun enqueueBrowserFileDownload(
        url: String,
        userAgent: String? = null,
        contentDisposition: String? = null,
        mimeType: String? = null
    ) {
        if (!BrowserUrlUtils.isSafeHttpUrl(url)) {
            _toast.tryEmit("Only http/https downloads are allowed")
            return
        }
        runCatching {
            val ctx = getApplication<Application>()
            val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
                .replace(Regex("""[\\/:*?"<>|]+"""), "_")
            val req = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(fileName)
                setDescription("MediaX Browser download")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
                if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
                runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()?.let { cookie ->
                    if (cookie.isNotBlank()) addRequestHeader("Cookie", cookie)
                }
            }
            dm.enqueue(req)
            _toast.tryEmit("Downloading: $fileName")
        }.onFailure {
            _toast.tryEmit("Could not start download: ${it.message}")
        }
    }

    private fun recordDetectedVideo(tabId: String, url: String, label: String) {
        if (!BrowserUrlUtils.isSafeHttpUrl(url)) return
        updateTab(tabId) { tab ->
            if (tab.detectedVideos.any { it.url == url } || tab.detectedVideos.size >= 30) tab
            else tab.copy(detectedVideos = tab.detectedVideos + DetectedMediaLink(url, label))
        }
    }

    private fun updateTab(tabId: String, transform: (BrowserTabItem) -> BrowserTabItem) {
        _tabs.update { list -> list.map { if (it.id == tabId) transform(it) else it } }
    }

    private fun pauseInactiveTabs(activeId: String) {
        webViews.forEach { (id, wv) ->
            if (id == activeId) wv.onResume() else wv.onPause()
        }
    }

    private fun destroyWebView(tabId: String, wasIncognito: Boolean) {
        val wv = webViews.remove(tabId) ?: return
        (wv.parent as? ViewGroup)?.removeView(wv)
        if (wasIncognito) {
            wv.clearHistory()
            wv.clearFormData()
            wv.clearCache(true)
        }
        wv.stopLoading()
        wv.webChromeClient = null
        wv.destroy()
    }

    private fun trimBackgroundTabs(activeId: String) {
        if (webViews.size <= maxLiveBackgroundTabs + 1) return
        val candidates = webViews.keys
            .filter { it != activeId }
            .sortedBy { id -> _tabs.value.firstOrNull { it.id == id }?.lastActiveMs ?: 0L }
        val dropCount = (webViews.size - (maxLiveBackgroundTabs + 1)).coerceAtLeast(0)
        candidates.take(dropCount).forEach { destroyWebView(it, false) }
    }

    override fun onCleared() {
        super.onCleared()
        webViews.keys.toList().forEach { destroyWebView(it, false) }
        db.close()
    }
}
