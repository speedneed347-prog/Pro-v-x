package com.mediax.browser.webview

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.mediax.browser.data.SitePrivacyEntity
import com.mediax.browser.domain.BROWSER_HOME_URL
import com.mediax.browser.domain.BrowserSettings
import com.mediax.browser.domain.BrowserTab
import com.mediax.browser.domain.LongPressTarget
import com.mediax.browser.domain.LongPressTargetType
import com.mediax.browser.domain.PendingWebPermission
import com.mediax.browser.domain.SiteSecurityState
import com.mediax.browser.domain.UrlResolver
import com.mediax.browser.privacy.BlockCategory
import com.mediax.browser.privacy.ShieldPrivacyEngine
import java.util.concurrent.ConcurrentHashMap

interface BrowserWebCallbacks {
    fun getSettings(): BrowserSettings
    fun getSitePrivacy(host: String): SitePrivacyEntity?
    fun getTabById(tabId: String): BrowserTab?
    fun onTabUpdated(tabId: String, transform: (BrowserTab) -> BrowserTab)
    fun onPageCommitted(tabId: String, url: String, title: String, isIncognito: Boolean)
    fun onBlockedResource(tabId: String, category: BlockCategory, host: String)
    fun onPopupBlocked(tabId: String, targetUrl: String?)
    fun onOpenUrlInNewTab(url: String, incognito: Boolean)
    fun onExternalScheme(url: String)
    fun onDownloadRequested(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?)
    fun onLongPress(target: LongPressTarget)
    fun onPermissionRequested(request: PendingWebPermission)
    fun onGeolocationRequested(origin: String, callback: GeolocationPermissions.Callback)
    fun onFileChooserRequested(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams?)
    fun onRenderProcessCrashed(tabId: String)
}

/**
 * Manages a pool of independent WebView instances keyed by tab ID.
 * Supports safe configuration, AndroidX WebKit enhancements, background memory trimming,
 * crash recovery, and clean teardown.
 */
class BrowserWebViewManager(
    private val context: Context,
    private val callbacks: BrowserWebCallbacks
) {
    private val webViews = ConcurrentHashMap<String, WebView>()
    private val maxLiveBackgroundTabs = 4

    private val mobileUserAgentSuffix = " ShieldXBrowser/1.0"
    private val desktopUserAgent =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36 ShieldXBrowser/1.0"

    fun getOrCreateWebView(
        tab: BrowserTab,
        isDarkTheme: Boolean
    ): WebView {
        val existing = webViews[tab.id]
        if (existing != null) {
            applySettings(existing, tab, isDarkTheme)
            return existing
        }

        val wv = WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isFocusable = true
            isFocusableInTouchMode = true
        }

        configureWebView(wv, tab, isDarkTheme)
        webViews[tab.id] = wv

        if (!tab.isHome && UrlResolver.isSafeWebScheme(tab.url)) {
            wv.loadUrl(tab.url)
        }

        trimBackgroundTabs(activeTabId = tab.id)
        return wv
    }

    fun getExisting(tabId: String): WebView? = webViews[tabId]

    fun loadUrl(tabId: String, url: String, isDarkTheme: Boolean) {
        val tab = callbacks.getTabById(tabId) ?: return
        if (url == BROWSER_HOME_URL || url == "about:blank") {
            webViews[tabId]?.stopLoading()
            return
        }
        val wv = getOrCreateWebView(tab, isDarkTheme)
        applySettings(wv, tab.copy(url = url), isDarkTheme)
        wv.loadUrl(url)
    }

    fun goBack(tabId: String): Boolean {
        val wv = webViews[tabId] ?: return false
        return if (wv.canGoBack()) {
            wv.goBack()
            true
        } else {
            false
        }
    }

    fun goForward(tabId: String): Boolean {
        val wv = webViews[tabId] ?: return false
        return if (wv.canGoForward()) {
            wv.goForward()
            true
        } else {
            false
        }
    }

    fun reload(tabId: String) {
        val wv = webViews[tabId] ?: return
        wv.reload()
    }

    fun stopLoading(tabId: String) {
        webViews[tabId]?.stopLoading()
    }

    fun applySettingsToAll(tabs: List<BrowserTab>, isDarkTheme: Boolean) {
        tabs.forEach { tab ->
            webViews[tab.id]?.let { wv ->
                applySettings(wv, tab, isDarkTheme)
            }
        }
    }

    fun pauseAllExcept(activeTabId: String?) {
        webViews.forEach { (id, wv) ->
            if (id != activeTabId) {
                wv.onPause()
            } else {
                wv.onResume()
            }
        }
    }

    fun pauseAll() {
        webViews.values.forEach { it.onPause() }
    }

    fun resumeActive(activeTabId: String?) {
        activeTabId?.let { webViews[it]?.onResume() }
    }

    fun destroyTab(tabId: String, wasIncognito: Boolean) {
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

    fun clearBrowserData(cookies: Boolean, cache: Boolean, siteData: Boolean) {
        if (cookies) {
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }
        }
        if (siteData) {
            runCatching {
                WebStorage.getInstance().deleteAllData()
            }
        }
        webViews.values.forEach { wv ->
            if (cache) wv.clearCache(true)
            wv.clearFormData()
            if (siteData) wv.clearHistory()
        }
    }

    fun clearIncognitoSession() {
        runCatching {
            CookieManager.getInstance().flush()
        }
        webViews.values.forEach { wv ->
            wv.clearCache(false)
            wv.clearFormData()
        }
    }

    fun trimBackgroundTabs(activeTabId: String?) {
        if (webViews.size <= maxLiveBackgroundTabs + 1) return
        val candidates = webViews.keys
            .filter { it != activeTabId }
            .sortedBy { callbacks.getTabById(it)?.lastActiveAtMs ?: 0L }
        val toEvict = (webViews.size - (maxLiveBackgroundTabs + 1)).coerceAtLeast(0)
        candidates.take(toEvict).forEach { id ->
            val wv = webViews.remove(id) ?: return@forEach
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.stopLoading()
            wv.destroy()
        }
    }

    fun destroyAll() {
        val ids = webViews.keys.toList()
        ids.forEach { id ->
            webViews.remove(id)?.let { wv ->
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(wv: WebView, tab: BrowserTab, isDarkTheme: Boolean) {
        applySettings(wv, tab, isDarkTheme)

        wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            callbacks.onDownloadRequested(url, userAgent, contentDisposition, mimeType)
        }

        wv.setOnLongClickListener {
            val hit = wv.hitTestResult
            when (hit.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                    val extra = hit.extra
                    if (!extra.isNullOrBlank()) {
                        callbacks.onLongPress(LongPressTarget(url = extra, type = LongPressTargetType.LINK))
                        return@setOnLongClickListener true
                    }
                }
                WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                    val extra = hit.extra
                    if (!extra.isNullOrBlank()) {
                        callbacks.onLongPress(
                            LongPressTarget(
                                url = extra,
                                imageUrl = extra,
                                type = LongPressTargetType.IMAGE_LINK
                            )
                        )
                        return@setOnLongClickListener true
                    }
                }
                WebView.HitTestResult.IMAGE_TYPE -> {
                    val extra = hit.extra
                    if (!extra.isNullOrBlank()) {
                        callbacks.onLongPress(
                            LongPressTarget(
                                url = extra,
                                imageUrl = extra,
                                type = LongPressTargetType.IMAGE
                            )
                        )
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
                val currentTab = callbacks.getTabById(tab.id) ?: tab
                val settings = callbacks.getSettings()
                val siteRule = if (currentTab.host.isNotEmpty()) callbacks.getSitePrivacy(currentTab.host) else null

                val decision = ShieldPrivacyEngine.evaluateRequest(
                    requestUrl = reqUrl,
                    pageHost = currentTab.host,
                    isMainFrame = request.isForMainFrame,
                    settings = settings,
                    siteOverride = siteRule
                )

                if (decision.blocked) {
                    callbacks.onBlockedResource(tab.id, decision.category, decision.matchedHost)
                    return ShieldPrivacyEngine.emptyBlockedResponse()
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val targetUri = request?.url ?: return false
                val targetStr = targetUri.toString()

                // Strictly block dangerous top-level schemes
                if (UrlResolver.isDangerousScheme(targetStr)) {
                    return true
                }

                val scheme = targetUri.scheme?.lowercase() ?: ""
                if (scheme == "http" || scheme == "https") {
                    val settings = callbacks.getSettings()
                    if (scheme == "http" && settings.httpsOnlyUpgrade && !UrlResolver.isLocalHost(targetUri.host.orEmpty())) {
                        val upgraded = "https://" + targetStr.removePrefix("http://")
                        view?.loadUrl(upgraded)
                        return true
                    }
                    return false
                }

                // Offer external apps safely for tel:, mailto:, etc.
                callbacks.onExternalScheme(targetStr)
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                val safeUrl = url ?: return
                val sec = when {
                    safeUrl.startsWith("https://", ignoreCase = true) -> SiteSecurityState.HTTPS_SECURE
                    safeUrl.startsWith("http://", ignoreCase = true) -> SiteSecurityState.HTTP_INSECURE
                    else -> SiteSecurityState.INTERNAL_HOME
                }
                callbacks.onTabUpdated(tab.id) { current ->
                    current.copy(
                        url = safeUrl,
                        isLoading = true,
                        progress = 10,
                        securityState = sec,
                        sslErrorMessage = null,
                        blockedAdsCount = 0,
                        blockedTrackersCount = 0,
                        blockedPopupsCount = 0,
                        blockedHosts = emptyList(),
                        crashed = false,
                        canGoBack = view?.canGoBack() ?: false,
                        canGoForward = view?.canGoForward() ?: false
                    )
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val safeUrl = url ?: return
                val pageTitle = view?.title?.takeIf { it.isNotBlank() } ?: safeUrl
                callbacks.onTabUpdated(tab.id) { current ->
                    current.copy(
                        url = safeUrl,
                        title = pageTitle,
                        isLoading = false,
                        progress = 100,
                        canGoBack = view?.canGoBack() ?: false,
                        canGoForward = view?.canGoForward() ?: false
                    )
                }
                val currentTab = callbacks.getTabById(tab.id)
                callbacks.onPageCommitted(tab.id, safeUrl, pageTitle, currentTab?.isIncognito == true)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                if (url.isNullOrBlank()) return
                callbacks.onTabUpdated(tab.id) { current ->
                    current.copy(
                        url = url,
                        canGoBack = view?.canGoBack() ?: false,
                        canGoForward = view?.canGoForward() ?: false
                    )
                }
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                // Never blindly bypass TLS certificate errors.
                handler?.cancel()
                val msg = when (error?.primaryError) {
                    SslError.SSL_EXPIRED -> "SSL certificate has expired."
                    SslError.SSL_IDMISMATCH -> "Certificate hostname mismatch."
                    SslError.SSL_NOTYETVALID -> "SSL certificate is not yet valid."
                    SslError.SSL_UNTRUSTED -> "Certificate authority is not trusted."
                    else -> "Insecure SSL/TLS certificate detected."
                }
                callbacks.onTabUpdated(tab.id) { current ->
                    current.copy(
                        isLoading = false,
                        securityState = SiteSecurityState.SSL_ERROR,
                        sslErrorMessage = msg
                    )
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    callbacks.onTabUpdated(tab.id) { current ->
                        current.copy(isLoading = false, progress = 100)
                    }
                }
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                // Crash recovery: tear down dead WebView and let UI offer instant reload
                webViews.remove(tab.id)
                (view?.parent as? ViewGroup)?.removeView(view)
                view?.destroy()
                callbacks.onRenderProcessCrashed(tab.id)
                return true
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                callbacks.onTabUpdated(tab.id) { current ->
                    current.copy(
                        progress = newProgress,
                        isLoading = newProgress < 100,
                        canGoBack = view?.canGoBack() ?: false,
                        canGoForward = view?.canGoForward() ?: false
                    )
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) {
                    callbacks.onTabUpdated(tab.id) { current -> current.copy(title = title) }
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val settings = callbacks.getSettings()
                val hitUrl = view?.hitTestResult?.extra
                if (settings.blockPopups && !isUserGesture) {
                    callbacks.onPopupBlocked(tab.id, hitUrl)
                    return false
                }
                if (!hitUrl.isNullOrBlank() && UrlResolver.isSafeWebScheme(hitUrl)) {
                    val isIncog = callbacks.getTabById(tab.id)?.isIncognito == true
                    callbacks.onOpenUrlInNewTab(hitUrl, isIncog)
                    return false
                }
                callbacks.onPopupBlocked(tab.id, null)
                return false
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val labels = request.resources.mapNotNull { res ->
                    when (res) {
                        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "Camera"
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> "Microphone"
                        PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> "Protected Media"
                        else -> null
                    }
                }
                if (labels.isEmpty()) {
                    request.deny()
                    return
                }
                val origin = request.origin?.toString().orEmpty().ifBlank { "This website" }
                callbacks.onPermissionRequested(
                    PendingWebPermission(
                        origin = origin,
                        labels = labels,
                        permissionRequest = request
                    )
                )
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                if (callback == null) return
                callbacks.onGeolocationRequested(origin ?: "This website", callback)
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                if (filePathCallback == null) return false
                callbacks.onFileChooserRequested(filePathCallback, fileChooserParams)
                return true
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun applySettings(wv: WebView, tab: BrowserTab, isDarkTheme: Boolean) {
        val settings = callbacks.getSettings()
        val siteRule = if (tab.host.isNotEmpty()) callbacks.getSitePrivacy(tab.host) else null

        val jsEnabled = siteRule?.javaScriptEnabled ?: settings.javaScriptEnabled
        val cookiesEnabled = siteRule?.cookiesEnabled ?: settings.cookiesEnabled
        val useDesktop = siteRule?.desktopMode ?: tab.isDesktopMode

        wv.settings.apply {
            javaScriptEnabled = jsEnabled
            javaScriptCanOpenWindowsAutomatically = !settings.blockPopups
            setSupportMultipleWindows(true)

            // Safe defaults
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
            textZoom = settings.fontSizePercent.coerceIn(75, 150)

            userAgentString = if (useDesktop) {
                desktopUserAgent
            } else {
                val base = WebSettings.getDefaultUserAgent(context)
                if (base.contains("ShieldXBrowser")) base else base + mobileUserAgentSuffix
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = settings.safeBrowsingEnabled
            }
        }

        // AndroidX WebKit algorithmic darkening when available
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            runCatching {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(wv.settings, isDarkTheme)
            }
        } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            @Suppress("DEPRECATION")
            runCatching {
                WebSettingsCompat.setForceDark(
                    wv.settings,
                    if (isDarkTheme) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF
                )
            }
        }

        // Cookie settings
        runCatching {
            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(if (tab.isIncognito) false else cookiesEnabled)
            cookieManager.setAcceptThirdPartyCookies(
                wv,
                if (tab.isIncognito) false else (cookiesEnabled && settings.thirdPartyCookiesEnabled)
            )
        }
    }
}
