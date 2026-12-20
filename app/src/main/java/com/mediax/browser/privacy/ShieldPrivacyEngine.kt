package com.mediax.browser.privacy

import android.net.Uri
import android.webkit.WebResourceResponse
import com.mediax.browser.data.SitePrivacyEntity
import com.mediax.browser.domain.BrowserSettings
import java.io.ByteArrayInputStream

enum class BlockCategory {
    NONE,
    AD,
    TRACKER
}

data class ShieldDecision(
    val blocked: Boolean,
    val category: BlockCategory = BlockCategory.NONE,
    val matchedHost: String = ""
)

/**
 * Fast, real host-based ad & tracker blocker executed inside WebViewClient.shouldInterceptRequest.
 * Never fabricates counters: every increment corresponds to an actually intercepted subresource request.
 */
object ShieldPrivacyEngine {

    private val AD_DOMAINS: Set<String> = hashSetOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "pagead2.googlesyndication.com",
        "adservice.google.com",
        "ads.google.com",
        "amazon-adsystem.com",
        "adnxs.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "casalemedia.com",
        "criteo.com",
        "criteo.net",
        "outbrain.com",
        "taboola.com",
        "moatads.com",
        "doubleverify.com",
        "adsrvr.org",
        "adform.net",
        "media.net",
        "advertising.com",
        "ads.yahoo.com",
        "gemini.yahoo.com",
        "ads-twitter.com",
        "static.ads-twitter.com",
        "ads.linkedin.com",
        "ads.tiktok.com",
        "adcolony.com",
        "applovin.com",
        "unityads.unity3d.com",
        "vungle.com",
        "ironsrc.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "juicyads.com",
        "trafficjunky.net",
        "adsterra.com",
        "mgid.com",
        "revcontent.com",
        "zedo.com",
        "smartadserver.com",
        "yieldmo.com",
        "sharethrough.com",
        "indexww.com",
        "bidswitch.net",
        "contextweb.com",
        "lijit.com",
        "triplelift.com",
        "teads.tv",
        "spotxchange.com",
        "springserve.com",
        "2mdn.net",
        "mathtag.com",
        "rlcdn.com",
        "tapad.com",
        "adroll.com"
    )

    private val TRACKER_DOMAINS: Set<String> = hashSetOf(
        "google-analytics.com",
        "ssl.google-analytics.com",
        "googletagmanager.com",
        "googletagservices.com",
        "app-measurement.com",
        "firebaseinstallations.googleapis.com",
        "connect.facebook.net",
        "pixel.facebook.com",
        "an.facebook.com",
        "scorecardresearch.com",
        "quantserve.com",
        "quantcount.com",
        "hotjar.com",
        "static.hotjar.com",
        "script.hotjar.com",
        "mixpanel.com",
        "api.mixpanel.com",
        "cdn.mxpnl.com",
        "segment.io",
        "segment.com",
        "cdn.segment.com",
        "amplitude.com",
        "api.amplitude.com",
        "clarity.ms",
        "bat.bing.com",
        "analytics.tiktok.com",
        "analytics.twitter.com",
        "analytics.yahoo.com",
        "snap.licdn.com",
        "px.ads.linkedin.com",
        "tr.snapchat.com",
        "sc-static.net",
        "ct.pinterest.com",
        "newrelic.com",
        "nr-data.net",
        "bugsnag.com",
        "adjust.com",
        "appsflyer.com",
        "branch.io",
        "chartbeat.com",
        "chartbeat.net",
        "parsely.com",
        "omtrdc.net",
        "demdex.net",
        "everesttech.net",
        "krxd.net",
        "bluekai.com",
        "exelator.com",
        "eyeota.net",
        "lotame.com",
        "crwdcntrl.net",
        "adsafeprotected.com",
        "fullstory.com",
        "mouseflow.com",
        "luckyorange.com",
        "crazyegg.com",
        "heapanalytics.com",
        "kissmetrics.com",
        "inspectlet.com",
        "statcounter.com",
        "yandex.ru",
        "mc.yandex.ru",
        "beacon.krxd.net"
    )

    private val AD_PATH_MARKERS = listOf(
        "/pagead/",
        "/ads/ga-audiences",
        "/adserver/",
        "/adsbygoogle.js"
    )

    private val TRACKER_PATH_MARKERS = listOf(
        "/tr/",
        "/collect?v=",
        "/analytics.js",
        "/gtag/js",
        "/fbevents.js"
    )

    fun evaluateRequest(
        requestUrl: String,
        pageHost: String,
        isMainFrame: Boolean,
        settings: BrowserSettings,
        siteOverride: SitePrivacyEntity?
    ): ShieldDecision {
        // Never block main-frame navigation
        if (isMainFrame) return ShieldDecision(false)

        // Respect per-site Shields master toggle
        if (siteOverride != null && !siteOverride.shieldsEnabled) {
            return ShieldDecision(false)
        }

        val blockAds = siteOverride?.blockAds ?: settings.blockAds
        val blockTrackers = siteOverride?.blockTrackers ?: settings.blockTrackers
        if (!blockAds && !blockTrackers) return ShieldDecision(false)

        val parsed = try {
            Uri.parse(requestUrl)
        } catch (_: Exception) {
            return ShieldDecision(false)
        }

        val scheme = parsed.scheme?.lowercase() ?: return ShieldDecision(false)
        if (scheme != "http" && scheme != "https") return ShieldDecision(false)

        val host = (parsed.host ?: "").lowercase().removePrefix("www.")
        if (host.isEmpty()) return ShieldDecision(false)

        // Avoid blocking first-party resources on yandex.ru itself when user visits it directly
        val normalizedPageHost = pageHost.lowercase().removePrefix("www.")
        if (normalizedPageHost.isNotEmpty() && (host == normalizedPageHost || host.endsWith(".$normalizedPageHost"))) {
            return ShieldDecision(false)
        }

        val path = (parsed.encodedPath ?: "").lowercase()

        if (blockAds) {
            matchDomain(host, AD_DOMAINS)?.let { matched ->
                return ShieldDecision(blocked = true, category = BlockCategory.AD, matchedHost = matched)
            }
            if (AD_PATH_MARKERS.any { path.contains(it) }) {
                return ShieldDecision(blocked = true, category = BlockCategory.AD, matchedHost = host)
            }
        }

        if (blockTrackers) {
            matchDomain(host, TRACKER_DOMAINS)?.let { matched ->
                return ShieldDecision(blocked = true, category = BlockCategory.TRACKER, matchedHost = matched)
            }
            if (TRACKER_PATH_MARKERS.any { path.contains(it) }) {
                return ShieldDecision(blocked = true, category = BlockCategory.TRACKER, matchedHost = host)
            }
        }

        return ShieldDecision(false)
    }

    private fun matchDomain(host: String, blocklist: Set<String>): String? {
        if (host in blocklist) return host
        var dotIndex = host.indexOf('.')
        while (dotIndex != -1 && dotIndex + 1 < host.length) {
            val suffix = host.substring(dotIndex + 1)
            if (suffix in blocklist) return suffix
            dotIndex = host.indexOf('.', dotIndex + 1)
        }
        return null
    }

    fun emptyBlockedResponse(): WebResourceResponse =
        WebResourceResponse(
            "text/plain",
            "utf-8",
            204,
            "Blocked by ShieldX",
            mapOf("X-ShieldX-Blocked" to "true"),
            ByteArrayInputStream(ByteArray(0))
        )
}
