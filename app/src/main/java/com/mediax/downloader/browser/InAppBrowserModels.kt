package com.mediax.downloader.browser

import android.net.Uri
import android.webkit.PermissionRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID

const val NOVA_HOME_URL = "about:nova-home"

enum class SearchProvider(
    val displayName: String,
    val shortBadge: String,
    val queryTemplate: String
) {
    GOOGLE("Google", "G", "https://www.google.com/search?q=%s"),
    DUCKDUCKGO("DuckDuckGo", "D", "https://duckduckgo.com/?q=%s"),
    BING("Bing", "B", "https://www.bing.com/search?q=%s"),
    BRAVE_SEARCH("Brave", "Br", "https://search.brave.com/search?q=%s"),
    YAHOO("Yahoo", "Y", "https://search.yahoo.com/search?p=%s");

    fun buildUrl(query: String): String {
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        return queryTemplate.format(encoded)
    }
}

enum class BrowserOverlay {
    NONE,
    TABS,
    BOOKMARKS,
    HISTORY,
    DETECTED_VIDEOS,
    SETTINGS
}

data class BrowserTabItem(
    val id: String = UUID.randomUUID().toString(),
    val url: String = NOVA_HOME_URL,
    val title: String = "New Tab",
    val isIncognito: Boolean = false,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isDesktopMode: Boolean = false,
    val isSecureHttps: Boolean = false,
    val isInsecureHttp: Boolean = false,
    val hasSslError: Boolean = false,
    val sslErrorText: String? = null,
    val detectedVideos: List<DetectedMediaLink> = emptyList(),
    val blockedCount: Int = 0,
    val crashed: Boolean = false,
    val lastActiveMs: Long = System.currentTimeMillis()
) {
    val isHome: Boolean get() = url.isBlank() || url == NOVA_HOME_URL || url == "about:blank"
    val host: String get() = if (isHome) "" else BrowserUrlUtils.extractHost(url)
}

data class DetectedMediaLink(
    val url: String,
    val label: String
)

data class LongPressLinkData(
    val url: String,
    val isImage: Boolean = false
)

data class SitePermissionPrompt(
    val origin: String,
    val labels: List<String>,
    val request: PermissionRequest? = null,
    val isGeolocation: Boolean = false
)

data class InAppBrowserPrefs(
    val searchProvider: SearchProvider = SearchProvider.GOOGLE,
    val adBlockEnabled: Boolean = true,
    val javaScriptEnabled: Boolean = true,
    val cookiesEnabled: Boolean = true,
    val blockPopups: Boolean = true,
    val desktopDefault: Boolean = false,
    val darkMode: Boolean = true
)

sealed interface ParsedBrowserInput {
    data class OpenUrl(val url: String) : ParsedBrowserInput
    data class RunSearch(val query: String, val searchUrl: String) : ParsedBrowserInput
    data class Blocked(val message: String) : ParsedBrowserInput
}

object BrowserUrlUtils {
    private val DANGEROUS_SCHEMES = setOf("javascript", "file", "content", "vbscript", "blob", "data")
    private val IPV4_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}(:\d+)?(/.*)?$""")
    private val DOMAIN_REGEX = Regex("""^[a-zA-Z0-9]([a-zA-Z0-9\-]{0,61}[a-zA-Z0-9])?(\.[a-zA-Z]{2,})+(:\d+)?(/.*)?$""")
    private val LOCAL_REGEX = Regex("""^localhost(:\d+)?(/.*)?$""", RegexOption.IGNORE_CASE)

    fun looksLikeUrl(raw: String): Boolean {
        val text = raw.trim()
        if (text.isEmpty() || text.contains(' ')) return false
        val lower = text.lowercase()
        return lower == NOVA_HOME_URL ||
            lower.startsWith("https://") ||
            lower.startsWith("http://") ||
            lower.startsWith("www.") ||
            LOCAL_REGEX.matches(text) ||
            IPV4_REGEX.matches(text) ||
            DOMAIN_REGEX.matches(text)
    }

    fun parseInput(raw: String, provider: SearchProvider): ParsedBrowserInput {
        val input = raw.trim()
        if (input.isEmpty() || input.equals(NOVA_HOME_URL, ignoreCase = true)) {
            return ParsedBrowserInput.OpenUrl(NOVA_HOME_URL)
        }
        val scheme = input.substringBefore(':', missingDelimiterValue = "").lowercase()
        if (scheme in DANGEROUS_SCHEMES) {
            return ParsedBrowserInput.Blocked("Unsafe URL scheme blocked: $scheme:")
        }
        return if (looksLikeUrl(input)) {
            val normalized = when {
                input.startsWith("https://", ignoreCase = true) ||
                    input.startsWith("http://", ignoreCase = true) -> input
                LOCAL_REGEX.matches(input) || input.startsWith("127.0.0.1") -> "http://$input"
                else -> "https://$input"
            }
            ParsedBrowserInput.OpenUrl(normalized)
        } else {
            ParsedBrowserInput.RunSearch(input, provider.buildUrl(input))
        }
    }

    fun isDangerousScheme(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val scheme = Uri.parse(url).scheme?.lowercase() ?: return false
        return scheme in DANGEROUS_SCHEMES
    }

    fun isSafeHttpUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.trim().lowercase()
        return lower.startsWith("https://") || lower.startsWith("http://")
    }

    fun extractHost(url: String): String {
        return try {
            (URI(url.trim()).host ?: "").lowercase().removePrefix("www.")
        } catch (_: Exception) {
            runCatching {
                (Uri.parse(url.trim()).host ?: "").lowercase().removePrefix("www.")
            }.getOrDefault("")
        }
    }
}

/**
 * Lightweight, real host-based ad & tracker blocker.
 * Counts only genuinely intercepted subresource requests.
 */
object BrowserAdFilter {
    private val BLOCKED_HOSTS = hashSetOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "google-analytics.com",
        "googletagmanager.com",
        "googletagservices.com",
        "adservice.google.com",
        "amazon-adsystem.com",
        "adnxs.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "casalemedia.com",
        "criteo.com",
        "outbrain.com",
        "taboola.com",
        "moatads.com",
        "doubleverify.com",
        "adsrvr.org",
        "adform.net",
        "media.net",
        "advertising.com",
        "ads.yahoo.com",
        "ads-twitter.com",
        "connect.facebook.net",
        "pixel.facebook.com",
        "scorecardresearch.com",
        "quantserve.com",
        "hotjar.com",
        "mixpanel.com",
        "segment.io",
        "amplitude.com",
        "clarity.ms",
        "bat.bing.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "adsterra.com",
        "mgid.com",
        "revcontent.com",
        "adroll.com"
    )

    fun shouldBlock(requestUrl: String, pageHost: String, isMainFrame: Boolean): Boolean {
        if (isMainFrame) return false
        val uri = runCatching { Uri.parse(requestUrl) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = (uri.host ?: "").lowercase().removePrefix("www.")
        if (host.isEmpty()) return false
        if (pageHost.isNotEmpty() && (host == pageHost || host.endsWith(".$pageHost"))) return false

        if (host in BLOCKED_HOSTS) return true
        var idx = host.indexOf('.')
        while (idx != -1 && idx + 1 < host.length) {
            val suffix = host.substring(idx + 1)
            if (suffix in BLOCKED_HOSTS) return true
            idx = host.indexOf('.', idx + 1)
        }
        return false
    }

    fun emptyResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        204,
        "Blocked",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0))
    )
}
