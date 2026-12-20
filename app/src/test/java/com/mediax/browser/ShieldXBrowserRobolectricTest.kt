package com.mediax.browser

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.MainActivity
import com.mediax.browser.data.BookmarkEntity
import com.mediax.browser.data.BrowserDatabase
import com.mediax.browser.data.HistoryEntity
import com.mediax.browser.data.SitePrivacyEntity
import com.mediax.browser.domain.BrowserSettings
import com.mediax.browser.domain.ResolvedNavigation
import com.mediax.browser.domain.SearchEngine
import com.mediax.browser.domain.UrlResolver
import com.mediax.browser.privacy.BlockCategory
import com.mediax.browser.privacy.ShieldPrivacyEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShieldXBrowserRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun urlResolver_detectsUrlsUpgradesHttpsAndBlocksUnsafeSchemes() {
        val url = UrlResolver.resolveInput("example.com", SearchEngine.GOOGLE, httpsOnlyUpgrade = true)
        assertEquals(ResolvedNavigation.Url("https://example.com", upgradedToHttps = false), url)

        val upgraded = UrlResolver.resolveInput("http://example.org/news", SearchEngine.GOOGLE, httpsOnlyUpgrade = true)
        assertEquals(ResolvedNavigation.Url("https://example.org/news", upgradedToHttps = true), upgraded)

        val localHttp = UrlResolver.resolveInput("http://localhost:8080", SearchEngine.GOOGLE, httpsOnlyUpgrade = true)
        assertEquals(ResolvedNavigation.Url("http://localhost:8080", upgradedToHttps = false), localHttp)

        val searchGoogle = UrlResolver.resolveInput("kotlin compose browser", SearchEngine.GOOGLE, httpsOnlyUpgrade = true)
        assertTrue(searchGoogle is ResolvedNavigation.Search)
        assertTrue((searchGoogle as ResolvedNavigation.Search).searchUrl.startsWith("https://www.google.com/search?q="))

        val searchBrave = UrlResolver.resolveInput("privacy", SearchEngine.BRAVE, httpsOnlyUpgrade = true)
        assertTrue((searchBrave as ResolvedNavigation.Search).searchUrl.startsWith("https://search.brave.com/search?q="))

        val blockedJs = UrlResolver.resolveInput("javascript:alert(1)", SearchEngine.GOOGLE, httpsOnlyUpgrade = true)
        assertTrue(blockedJs is ResolvedNavigation.Blocked)

        val blockedFile = UrlResolver.resolveInput("file:///etc/passwd", SearchEngine.GOOGLE, httpsOnlyUpgrade = true)
        assertTrue(blockedFile is ResolvedNavigation.Blocked)
    }

    @Test
    fun shieldPrivacyEngine_blocksRealAdsAndTrackersRespectingOverrides() {
        val defaults = BrowserSettings(blockAds = true, blockTrackers = true)

        val adDecision = ShieldPrivacyEngine.evaluateRequest(
            requestUrl = "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
            pageHost = "example.com",
            isMainFrame = false,
            settings = defaults,
            siteOverride = null
        )
        assertTrue(adDecision.blocked)
        assertEquals(BlockCategory.AD, adDecision.category)

        val trackerDecision = ShieldPrivacyEngine.evaluateRequest(
            requestUrl = "https://www.google-analytics.com/analytics.js",
            pageHost = "example.com",
            isMainFrame = false,
            settings = defaults,
            siteOverride = null
        )
        assertTrue(trackerDecision.blocked)
        assertEquals(BlockCategory.TRACKER, trackerDecision.category)

        // Main frame must never be blocked
        val mainFrame = ShieldPrivacyEngine.evaluateRequest(
            requestUrl = "https://doubleclick.net/",
            pageHost = "doubleclick.net",
            isMainFrame = true,
            settings = defaults,
            siteOverride = null
        )
        assertFalse(mainFrame.blocked)

        // Per-site Shields OFF override allows requests
        val disabledSite = SitePrivacyEntity(host = "example.com", shieldsEnabled = false)
        val overridden = ShieldPrivacyEngine.evaluateRequest(
            requestUrl = "https://www.google-analytics.com/analytics.js",
            pageHost = "example.com",
            isMainFrame = false,
            settings = defaults,
            siteOverride = disabledSite
        )
        assertFalse(overridden.blocked)

        // Clean first-party script passes
        val clean = ShieldPrivacyEngine.evaluateRequest(
            requestUrl = "https://cdn.example.com/app.js",
            pageHost = "example.com",
            isMainFrame = false,
            settings = defaults,
            siteOverride = null
        )
        assertFalse(clean.blocked)
    }

    @Test
    fun browserDatabase_supportsBookmarksHistoryAndSiteRules() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, BrowserDatabase::class.java)
            .addCallback(BrowserDatabase.SEED_CALLBACK)
            .allowMainThreadQueries()
            .build()
        val dao = db.browserDao()

        assertEquals(3, dao.observeFolders().first().size)

        dao.upsertBookmark(
            BookmarkEntity(
                id = "bm1",
                title = "Wikipedia",
                url = "https://www.wikipedia.org",
                folderId = BrowserDatabase.FOLDER_FAVORITES,
                createdAtMs = 100L
            )
        )
        assertEquals("Wikipedia", dao.getBookmarkByUrl("https://www.wikipedia.org")?.title)

        dao.upsertHistory(HistoryEntity("https://a.com", "A", visitCount = 2, lastVisitedAtMs = 100L))
        dao.upsertHistory(HistoryEntity("https://b.com", "B", visitCount = 9, lastVisitedAtMs = 50L))
        assertEquals("https://a.com", dao.observeRecentHistory().first().first().url)
        assertEquals("https://b.com", dao.observeFrequentHistory().first().first().url)

        dao.upsertSitePrivacy(SitePrivacyEntity(host = "example.com", shieldsEnabled = false))
        assertFalse(dao.getSitePrivacy("example.com")!!.shieldsEnabled)

        db.close()
    }

    @Test
    fun browserScreen_navigatesAndOpensPrivacyDashboardAndTabs() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_tab_browser").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("shieldx_browser_root").assertIsDisplayed()
        composeTestRule.onNodeWithTag("browser_start_page").assertIsDisplayed()
        composeTestRule.onNodeWithTag("browser_address_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("browser_shields_button").assertIsDisplayed()

        // Open Privacy Dashboard
        composeTestRule.onNodeWithTag("browser_shields_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("privacy_dashboard_sheet").assertIsDisplayed()

        // Navigate back to start page via Tab Switcher
        composeTestRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("browser_nav_tabs").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("browser_tabs_switcher").assertIsDisplayed()
        composeTestRule.onNodeWithTag("new_incognito_tab_button").assertIsDisplayed()
    }
}
