package com.mediax.browser.domain

import android.net.Uri
import android.webkit.PermissionRequest
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID

const val BROWSER_HOME_URL = "about:shieldx-home"

enum class SearchEngine(
    val displayName: String,
    val shortName: String,
    val searchUrlTemplate: String,
    val suggestionUrlTemplate: String?
) {
    GOOGLE(
        displayName = "Google",
        shortName = "G",
        searchUrlTemplate = "https://www.google.com/search?q=%s",
        suggestionUrlTemplate = "https://suggestqueries.google.com/complete/search?client=firefox&q=%s"
    ),
    BING(
        displayName = "Bing",
        shortName = "B",
        searchUrlTemplate = "https://www.bing.com/search?q=%s",
        suggestionUrlTemplate = "https://api.bing.com/osjson.aspx?query=%s"
    ),
    DUCKDUCKGO(
        displayName = "DuckDuckGo",
        shortName = "D",
        searchUrlTemplate = "https://duckduckgo.com/?q=%s",
        suggestionUrlTemplate = "https://duckduckgo.com/ac/?q=%s&type=list"
    ),
    BRAVE(
        displayName = "Brave Search",
        shortName = "Br",
        searchUrlTemplate = "https://search.brave.com/search?q=%s",
        suggestionUrlTemplate = "https://search.brave.com/api/suggest?q=%s"
    ),
    YAHOO(
        displayName = "Yahoo",
        shortName = "Y",
        searchUrlTemplate = "https://search.yahoo.com/search?p=%s",
        suggestionUrlTemplate = "https://search.yahoo.com/sugg/gossip/gossip-us-ura/?output=fxjson&command=%s"
    );

    fun buildSearchUrl(query: String): String {
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        return searchUrlTemplate.format(encoded)
    }

    fun buildSuggestionUrl(query: String): String? {
        val template = suggestionUrlTemplate ?: return null
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        return template.format(encoded)
    }
}

enum class BrowserThemeMode(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("System")
}

enum class SiteSecurityState {
    INTERNAL_HOME,
    HTTPS_SECURE,
    HTTP_INSECURE,
    SSL_ERROR
}

enum class BrowserSubScreen {
    NONE,
    TABS,
    BOOKMARKS,
    HISTORY,
    DOWNLOADS,
    SETTINGS,
    PRIVACY_DASHBOARD
}

enum class BrowserDownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    val url: String = BROWSER_HOME_URL,
    val title: String = "New Tab",
    val isIncognito: Boolean = false,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val securityState: SiteSecurityState = SiteSecurityState.INTERNAL_HOME,
    val sslErrorMessage: String? = null,
    val isDesktopMode: Boolean = false,
    val blockedAdsCount: Int = 0,
    val blockedTrackersCount: Int = 0,
    val blockedPopupsCount: Int = 0,
    val blockedHosts: List<String> = emptyList(),
    val crashed: Boolean = false,
    val lastActiveAtMs: Long = System.currentTimeMillis()
) {
    val isHome: Boolean get() = url.isBlank() || url == BROWSER_HOME_URL || url == "about:blank"
    val totalBlockedOnPage: Int get() = blockedAdsCount + blockedTrackersCount
    val host: String
        get() = if (isHome) "" else UrlResolver.extractHost(url)
}

data class SavedTabSnapshot(
    val id: String,
    val url: String,
    val title: String,
    val isDesktopMode: Boolean
)

data class BrowserSettings(
    val defaultSearchEngine: SearchEngine = SearchEngine.GOOGLE,
    val homepageUrl: String = BROWSER_HOME_URL,
    val desktopModeDefault: Boolean = false,
    val javaScriptEnabled: Boolean = true,
    val cookiesEnabled: Boolean = true,
    val thirdPartyCookiesEnabled: Boolean = false,
    val blockAds: Boolean = true,
    val blockTrackers: Boolean = true,
    val blockPopups: Boolean = true,
    val httpsOnlyUpgrade: Boolean = true,
    val safeBrowsingEnabled: Boolean = true,
    val themeMode: BrowserThemeMode = BrowserThemeMode.DARK,
    val fontSizePercent: Int = 100
)

data class PrivacyStats(
    val totalAdsBlocked: Long = 0L,
    val totalTrackersBlocked: Long = 0L,
    val totalHttpsUpgrades: Long = 0L,
    val totalPopupsBlocked: Long = 0L
)

data class ClearDataOptions(
    val history: Boolean = true,
    val searchHistory: Boolean = true,
    val cookies: Boolean = true,
    val cache: Boolean = true,
    val siteData: Boolean = true,
    val downloadsHistory: Boolean = false
)

enum class LongPressTargetType {
    LINK,
    IMAGE,
    IMAGE_LINK
}

data class LongPressTarget(
    val url: String,
    val imageUrl: String? = null,
    val type: LongPressTargetType
)

data class PendingWebPermission(
    val id: String = UUID.randomUUID().toString(),
    val origin: String,
    val labels: List<String>,
    val permissionRequest: PermissionRequest? = null,
    val isGeolocation: Boolean = false
)

data class SearchSuggestionItem(
    val text: String,
    val url: String? = null,
    val subtitle: String? = null,
    val source: SuggestionSource
)

enum class SuggestionSource {
    SEARCH_HISTORY,
    ONLINE,
    HISTORY,
    BOOKMARK,
    DIRECT_URL
}

object UrlResolver {
    private val DANGEROUS_SCHEMES = setOf("javascript", "file", "content", "vbscript", "blob", "data")
    private val IPV4_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}(:\d+)?(/.*)?$""")
    private val DOMAIN_LIKE_REGEX = Regex("""^[a-zA-Z0-9]([a-zA-Z0-9\-]{0,61}[a-zA-Z0-9])?(\.[a-zA-Z]{2,})+(:\d+)?(/.*)?$""")
    private val LOCALHOST_REGEX = Regex("""^localhost(:\d+)?(/.*)?$""", RegexOption.IGNORE_CASE)

    fun isUrlInput(raw: String): Boolean {
        val input = raw.trim()
        if (input.isEmpty() || input.contains(' ')) return false
        val lower = input.lowercase()
        if (lower == BROWSER_HOME_URL) return true
        if (lower.startsWith("http://") || lower.startsWith("https://")) return true
        if (lower.startsWith("www.") && lower.contains('.')) return true
        if (LOCALHOST_REGEX.matches(input)) return true
        if (IPV4_REGEX.matches(input)) return true
        return DOMAIN_LIKE_REGEX.matches(input)
    }

    fun resolveInput(
        raw: String,
        searchEngine: SearchEngine,
        httpsOnlyUpgrade: Boolean
    ): ResolvedNavigation {
        val input = raw.trim()
        if (input.isEmpty() || input.equals(BROWSER_HOME_URL, ignoreCase = true)) {
            return ResolvedNavigation.Url(BROWSER_HOME_URL, upgradedToHttps = false)
        }

        // Block dangerous schemes entered manually in address bar
        val schemePrefix = input.substringBefore(':', missingDelimiterValue = "").lowercase()
        if (schemePrefix in DANGEROUS_SCHEMES) {
            return ResolvedNavigation.Blocked("Blocked unsafe URL scheme: $schemePrefix:")
        }

        return if (isUrlInput(input)) {
            var upgraded = false
            val normalized = when {
                input.startsWith("https://", ignoreCase = true) -> input
                input.startsWith("http://", ignoreCase = true) -> {
                    val host = extractHost(input)
                    if (httpsOnlyUpgrade && !isLocalHost(host)) {
                        upgraded = true
                        "https://" + input.substring("http://".length)
                    } else {
                        input
                    }
                }
                isLocalHost(input.substringBefore('/').substringBefore(':')) -> "http://$input"
                else -> "https://$input"
            }
            ResolvedNavigation.Url(normalized, upgradedToHttps = upgraded)
        } else {
            ResolvedNavigation.Search(
                query = input,
                searchUrl = searchEngine.buildSearchUrl(input)
            )
        }
    }

    fun isSafeWebScheme(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.trim().lowercase()
        return lower.startsWith("https://") || lower.startsWith("http://")
    }

    fun isDangerousScheme(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val scheme = Uri.parse(url).scheme?.lowercase() ?: return false
        return scheme in DANGEROUS_SCHEMES
    }

    fun extractHost(url: String): String {
        return try {
            val uri = URI(url.trim())
            (uri.host ?: "").lowercase().removePrefix("www.")
        } catch (_: Exception) {
            try {
                (Uri.parse(url.trim()).host ?: "").lowercase().removePrefix("www.")
            } catch (_: Exception) {
                ""
            }
        }
    }

    fun displayUrl(url: String): String {
        if (url.isBlank() || url == BROWSER_HOME_URL) return ""
        return url
    }

    fun isLocalHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "localhost" || h == "127.0.0.1" || h == "::1" || h.startsWith("192.168.") || h.startsWith("10.")
    }
}

sealed interface ResolvedNavigation {
    data class Url(val url: String, val upgradedToHttps: Boolean) : ResolvedNavigation
    data class Search(val query: String, val searchUrl: String) : ResolvedNavigation
    data class Blocked(val reason: String) : ResolvedNavigation
}
