package com.mediax.downloader.ui.components

import android.annotation.SuppressLint
import android.net.Uri
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mediax.downloader.util.BraveBrowserHelper
import com.mediax.downloader.util.BraveLaunchResult
import org.json.JSONArray

data class ExploredVideoCandidate(
    val url: String,
    val sourceLabel: String
)

private val VIDEO_EXT_REGEX = Regex("""\.(mp4|m3u8|mpd|webm|mov|mkv)(\?|$)""", RegexOption.IGNORE_CASE)
private val VIDEO_MIME_KEYWORDS = listOf("video/", "application/vnd.apple.mpegurl", "application/x-mpegurl", "application/dash+xml")
private val BLOCKED_SCHEMES = setOf("javascript", "file", "content", "vbscript", "blob", "data")

private const val DOM_VIDEO_SCAN_JS = """
(function() {
  var results = [];
  function pushUrl(u, label) {
    if (!u) return;
    if (u.startsWith('//')) u = window.location.protocol + u;
    if (!u.startsWith('http://') && !u.startsWith('https://')) return;
    if (results.length < 30 && !results.some(function(r){ return r.url === u; })) {
      results.push({url: u, label: label});
    }
  }
  document.querySelectorAll('video').forEach(function(v) {
    pushUrl(v.currentSrc || v.src, 'HTML5 <video>');
    v.querySelectorAll('source').forEach(function(s) {
      pushUrl(s.src, 'Video <source>');
    });
  });
  document.querySelectorAll('iframe').forEach(function(f) {
    var src = f.src || '';
    if (/embed|player|video|youtube|vimeo|dailymotion|stream/i.test(src)) {
      pushUrl(src, 'Embedded Player');
    }
  });
  return JSON.stringify(results);
})();
"""

/**
 * Focused, hardened WebView Page Explorer used solely by the Downloader module
 * to browse a webpage, locate embedded/direct videos, and pass the selected URL
 * to yt-dlp for full metadata extraction & resolution download.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebViewPageExplorerDialog(
    initialUrlOrQuery: String,
    onExtractMetadata: (String) -> Unit,
    onMessage: (String) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val safeInitial = remember(initialUrlOrQuery) {
        BraveBrowserHelper.resolveSafeUrlOrSearch(initialUrlOrQuery) ?: "https://search.brave.com"
    }

    var addressText by remember { mutableStateOf(safeInitial) }
    var currentPageUrl by remember { mutableStateOf(safeInitial) }
    var isLoading by remember { mutableStateOf(true) }
    var progress by remember { mutableIntStateOf(10) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var showDetectedSheet by remember { mutableStateOf(false) }

    val detectedVideos = remember { mutableStateListOf<ExploredVideoCandidate>() }

    fun recordCandidate(url: String, label: String) {
        if (url.isBlank() || !(url.startsWith("http://") || url.startsWith("https://"))) return
        if (detectedVideos.none { it.url == url } && detectedVideos.size < 40) {
            detectedVideos.add(ExploredVideoCandidate(url = url, sourceLabel = label))
        }
    }

    val webViewRef = remember { mutableStateOf<WebView?>(null) }

    fun navigateTo(raw: String) {
        val resolved = BraveBrowserHelper.resolveSafeUrlOrSearch(raw)
        if (resolved == null) {
            onMessage("Blocked unsafe URL scheme")
            return
        }
        addressText = resolved
        currentPageUrl = resolved
        detectedVideos.clear()
        webViewRef.value?.loadUrl(resolved)
    }

    fun scanDomForVideos() {
        val wv = webViewRef.value ?: return
        wv.evaluateJavascript(DOM_VIDEO_SCAN_JS) { rawJson ->
            runCatching {
                val cleaned = rawJson?.trim() ?: return@runCatching
                if (cleaned == "null" || cleaned.isEmpty()) return@runCatching
                // WebView returns a JSON-encoded string literal around the JSON array
                val unescaped = org.json.JSONTokener(cleaned).nextValue() as? String ?: return@runCatching
                val arr = JSONArray(unescaped)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val u = obj.optString("url")
                    val lbl = obj.optString("label", "Detected Video")
                    recordCandidate(u, lbl)
                }
            }
            showDetectedSheet = true
        }
    }

    BackHandler {
        when {
            showDetectedSheet -> showDetectedSheet = false
            webViewRef.value?.canGoBack() == true -> webViewRef.value?.goBack()
            else -> onClose()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef.value?.let { wv ->
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
            }
            webViewRef.value = null
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("webview_page_explorer"),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
        ) {
            // Top Explorer Bar
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("explorer_close_button")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close Explorer")
                    }

                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            BasicTextField(
                                value = addressText,
                                onValueChange = { addressText = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { navigateTo(addressText) }),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("explorer_url_input")
                            )
                            IconButton(
                                onClick = {
                                    if (isLoading) webViewRef.value?.stopLoading()
                                    else webViewRef.value?.reload()
                                }
                            ) {
                                Icon(
                                    imageVector = if (isLoading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                                    contentDescription = if (isLoading) "Stop" else "Reload",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = {
                            when (val r = BraveBrowserHelper.openInBrave(context, currentPageUrl)) {
                                BraveLaunchResult.Opened -> Unit
                                BraveLaunchResult.NotInstalled -> {
                                    onMessage("Brave Browser not installed — opening default browser")
                                    BraveBrowserHelper.openInDefaultBrowser(context, currentPageUrl)
                                }
                                is BraveLaunchResult.Failed -> onMessage(r.reason)
                            }
                        },
                        modifier = Modifier.testTag("explorer_open_in_brave_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = "Open in Brave Browser",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            AnimatedVisibility(visible = isLoading) {
                LinearProgressIndicator(
                    progress = { (progress / 100f).coerceIn(0.05f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.5.dp)
                )
            }

            // Hardened WebView Canvas
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            settings.apply {
                                javaScriptEnabled = true
                                javaScriptCanOpenWindowsAutomatically = false
                                allowFileAccess = false
                                allowContentAccess = false
                                @Suppress("DEPRECATION")
                                allowFileAccessFromFileURLs = false
                                @Suppress("DEPRECATION")
                                allowUniversalAccessFromFileURLs = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                domStorageEnabled = true
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                setSupportZoom(true)
                                builtInZoomControls = true
                                displayZoomControls = false
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): WebResourceResponse? {
                                    val reqUrl = request?.url?.toString() ?: return null
                                    val accept = request.requestHeaders?.get("Accept").orEmpty().lowercase()
                                    val isVideoUrl = VIDEO_EXT_REGEX.containsMatchIn(reqUrl) ||
                                        VIDEO_MIME_KEYWORDS.any { accept.contains(it) }
                                    if (isVideoUrl && (reqUrl.startsWith("http://") || reqUrl.startsWith("https://"))) {
                                        val label = when {
                                            reqUrl.contains(".m3u8", true) -> "HLS Stream (.m3u8)"
                                            reqUrl.contains(".mpd", true) -> "DASH Stream (.mpd)"
                                            reqUrl.contains(".mp4", true) -> "Direct Video (.mp4)"
                                            reqUrl.contains(".webm", true) -> "WebM Video (.webm)"
                                            else -> "Sniffed Media Stream"
                                        }
                                        view?.post { recordCandidate(reqUrl, label) }
                                    }
                                    return super.shouldInterceptRequest(view, request)
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val u = request?.url?.toString() ?: return false
                                    val scheme = Uri.parse(u).scheme?.lowercase() ?: ""
                                    if (scheme in BLOCKED_SCHEMES) return true
                                    return scheme != "http" && scheme != "https"
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                    isLoading = true
                                    progress = 10
                                    if (!url.isNullOrBlank()) {
                                        currentPageUrl = url
                                        addressText = url
                                    }
                                    canGoBack = view?.canGoBack() ?: false
                                    canGoForward = view?.canGoForward() ?: false
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    isLoading = false
                                    progress = 100
                                    if (!url.isNullOrBlank()) {
                                        currentPageUrl = url
                                        addressText = url
                                    }
                                    canGoBack = view?.canGoBack() ?: false
                                    canGoForward = view?.canGoForward() ?: false
                                }

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: SslErrorHandler?,
                                    error: SslError?
                                ) {
                                    handler?.cancel()
                                    onMessage("Blocked insecure SSL certificate")
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                    isLoading = newProgress < 100
                                }
                            }

                            loadUrl(safeInitial)
                            webViewRef.value = this
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Detected Videos Drawer Overlay
                androidx.compose.animation.AnimatedVisibility(
                    visible = showDetectedSheet,
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 8.dp,
                        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .testTag("explorer_detected_videos_sheet")
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Rounded.VideoLibrary,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Detected Videos (${detectedVideos.size})",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                IconButton(onClick = { showDetectedSheet = false }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Close list")
                                }
                            }

                            // Always allow extracting metadata from the active webpage itself via yt-dlp
                            Card(
                                shape = MaterialTheme.shapes.medium,
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Current Webpage (yt-dlp)",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = currentPageUrl,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Button(
                                        onClick = { onExtractMetadata(currentPageUrl) },
                                        modifier = Modifier.testTag("explorer_extract_current_page_button")
                                    ) {
                                        Text("Metadata")
                                    }
                                }
                            }

                            Spacer(Modifier.height(8.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(8.dp))

                            if (detectedVideos.isEmpty()) {
                                Text(
                                    text = "Play the video briefly on the page or tap Find Videos again to capture direct streams.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            } else {
                                LazyColumn(
                                    contentPadding = PaddingValues(bottom = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    itemsIndexed(detectedVideos) { idx, candidate ->
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = MaterialTheme.colorScheme.surfaceVariant,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { onExtractMetadata(candidate.url) }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Videocam,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Spacer(Modifier.width(10.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = candidate.sourceLabel,
                                                        style = MaterialTheme.typography.labelLarge,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                    Text(
                                                        text = candidate.url,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Spacer(Modifier.width(8.dp))
                                                FilledTonalButton(
                                                    onClick = { onExtractMetadata(candidate.url) },
                                                    modifier = Modifier.testTag("explorer_extract_meta_$idx")
                                                ) {
                                                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text("Get Info")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Action Toolbar
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { webViewRef.value?.goBack() },
                            enabled = canGoBack
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                        IconButton(
                            onClick = { webViewRef.value?.goForward() },
                            enabled = canGoForward
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Forward")
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { scanDomForVideos() },
                            modifier = Modifier.testTag("explorer_find_videos_button")
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (detectedVideos.isEmpty()) "Find Videos" else "Videos (${detectedVideos.size})"
                            )
                        }
                        Button(
                            onClick = { onExtractMetadata(currentPageUrl) },
                            modifier = Modifier.testTag("explorer_extract_metadata_button")
                        ) {
                            Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Metadata")
                        }
                    }
                }
            }
        }
    }
}
