package com.mediax.downloader.ytdlp

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.util.Collections

/**
 * Headless Android WebView resource/DOM sniffer used only as a fallback when static HTML + yt-dlp
 * finds zero videos on a JavaScript-rendered webpage. Discovers real video/stream/embed URLs and
 * feeds them back into yt-dlp inside Termux for resolution extraction and downloading.
 */
class WebViewMediaScanner(private val context: Context) {

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun discoverMediaUrls(pageUrl: String, timeoutMs: Long = 10_000L): List<String> {
        return withContext(Dispatchers.Main) {
            val discovered = Collections.synchronizedList(mutableListOf<String>())
            val pageFinished = CompletableDeferred<Unit>()
            var webView: WebView? = null

            try {
                webView = WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.loadsImagesAutomatically = false
                    settings.userAgentString =
                        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val reqUrl = request?.url?.toString()?.trim()
                            if (!reqUrl.isNullOrBlank() && isLikelyVideoOrStreamUrl(reqUrl)) {
                                discovered.add(reqUrl)
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            if (!pageFinished.isCompleted) {
                                pageFinished.complete(Unit)
                            }
                        }
                    }
                    loadUrl(pageUrl)
                }

                withTimeoutOrNull(timeoutMs) {
                    pageFinished.await()
                    delay(1_500L)
                }

                val jsDeferred = CompletableDeferred<String?>()
                val js = """
                    (function() {
                        var urls = [];
                        document.querySelectorAll('video').forEach(function(v) {
                            if (v.currentSrc) urls.push(v.currentSrc);
                            if (v.src) urls.push(v.src);
                            if (v.dataset && v.dataset.src) urls.push(v.dataset.src);
                            if (v.dataset && v.dataset.videoSrc) urls.push(v.dataset.videoSrc);
                            if (v.dataset && v.dataset.setup) {
                                try {
                                    var ds = JSON.parse(v.dataset.setup);
                                    if (ds && Array.isArray(ds.sources)) {
                                        ds.sources.forEach(function(s) { if (s && s.src) urls.push(s.src); });
                                    }
                                } catch (e) {}
                            }
                        });
                        document.querySelectorAll('video source, source').forEach(function(s) {
                            if (s.src) urls.push(s.src);
                            if (s.dataset && s.dataset.src) urls.push(s.dataset.src);
                        });
                        document.querySelectorAll('iframe[src], embed[src]').forEach(function(f) {
                            if (f.src) urls.push(f.src);
                        });
                        document.querySelectorAll('meta[property="og:video"], meta[property="og:video:url"], meta[property="og:video:secure_url"]').forEach(function(m) {
                            if (m.content) urls.push(m.content);
                        });
                        if (window.flashvars && typeof window.flashvars === 'object') {
                            ['video_url', 'video_alt_url', 'video_alt_url2', 'video_alt_url3', 'video_alt_url4'].forEach(function(k) {
                                var v = window.flashvars[k];
                                if (typeof v === 'string' && v.indexOf('http') === 0 && v.indexOf('function/0/') === -1) {
                                    urls.push(v);
                                }
                            });
                        }
                        return JSON.stringify(urls);
                    })();
                """.trimIndent()
                webView.evaluateJavascript(js) { value ->
                    jsDeferred.complete(value)
                }
                val rawJsResult = withTimeoutOrNull(2_000L) { jsDeferred.await() }
                parseJsUrlArray(rawJsResult).forEach { discovered.add(it) }

                discovered
                    .map { it.trim() }
                    .filter { it.startsWith("http://") || it.startsWith("https://") }
                    .filterNot { isIgnoredTrackerOrAsset(it) }
                    .distinct()
                    .take(25)
            } catch (_: Throwable) {
                emptyList()
            } finally {
                try {
                    webView?.stopLoading()
                    webView?.destroy()
                } catch (_: Throwable) {
                }
            }
        }
    }

    companion object {
        private val VIDEO_EXT_REGEX = Regex("""(\.(mp4|m3u8|mpd|webm|mov|m4v|ts)([/?#]|$)|/get_file/)""", RegexOption.IGNORE_CASE)
        private val TRACKER_DOMAINS = listOf(
            "doubleclick.net",
            "googlesyndication.com",
            "googletagmanager.com",
            "google-analytics.com",
            "facebook.com/tr",
            "connect.facebook.net"
        )

        fun isLikelyVideoOrStreamUrl(url: String): Boolean {
            if (!UrlValidator.isValidHttpUrl(url)) return false
            if (isIgnoredTrackerOrAsset(url)) return false
            return VIDEO_EXT_REGEX.containsMatchIn(url)
        }

        private fun isIgnoredTrackerOrAsset(url: String): Boolean {
            val lower = url.lowercase()
            if (TRACKER_DOMAINS.any { lower.contains(it) }) return true
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") ||
                lower.endsWith(".gif") || lower.endsWith(".webp") || lower.endsWith(".svg") ||
                lower.endsWith(".css") || lower.endsWith(".woff2")
            ) {
                return true
            }
            return false
        }

        fun parseJsUrlArray(rawEvaluateResult: String?): List<String> {
            if (rawEvaluateResult.isNullOrBlank() || rawEvaluateResult == "null") return emptyList()
            return try {
                val unquoted = if (rawEvaluateResult.startsWith("\"") && rawEvaluateResult.endsWith("\"")) {
                    org.json.JSONTokener(rawEvaluateResult).nextValue() as? String ?: return emptyList()
                } else {
                    rawEvaluateResult
                }
                val arr = JSONArray(unquoted)
                buildList {
                    for (i in 0 until arr.length()) {
                        val item = arr.optString(i).trim()
                        if (item.startsWith("http://") || item.startsWith("https://")) {
                            add(item)
                        }
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}
