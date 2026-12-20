package com.mediax.browser.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mediax.browser.domain.BROWSER_HOME_URL
import com.mediax.browser.domain.BrowserSettings
import com.mediax.browser.domain.BrowserThemeMode
import com.mediax.browser.domain.PrivacyStats
import com.mediax.browser.domain.SavedTabSnapshot
import com.mediax.browser.domain.SearchEngine
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.browserDataStore: DataStore<Preferences> by preferencesDataStore(name = "mediax_browser_prefs")

class BrowserPreferences(private val context: Context) {

    private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
    private val tabListType = Types.newParameterizedType(List::class.java, SavedTabSnapshot::class.java)
    private val tabListAdapter = moshi.adapter<List<SavedTabSnapshot>>(tabListType)

    private object Keys {
        val SEARCH_ENGINE = stringPreferencesKey("search_engine")
        val HOMEPAGE_URL = stringPreferencesKey("homepage_url")
        val DESKTOP_MODE_DEFAULT = booleanPreferencesKey("desktop_mode_default")
        val JS_ENABLED = booleanPreferencesKey("js_enabled")
        val COOKIES_ENABLED = booleanPreferencesKey("cookies_enabled")
        val THIRD_PARTY_COOKIES = booleanPreferencesKey("third_party_cookies")
        val BLOCK_ADS = booleanPreferencesKey("block_ads")
        val BLOCK_TRACKERS = booleanPreferencesKey("block_trackers")
        val BLOCK_POPUPS = booleanPreferencesKey("block_popups")
        val HTTPS_ONLY_UPGRADE = booleanPreferencesKey("https_only_upgrade")
        val SAFE_BROWSING = booleanPreferencesKey("safe_browsing")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val FONT_SIZE_PERCENT = intPreferencesKey("font_size_percent")

        val TOTAL_ADS_BLOCKED = longPreferencesKey("total_ads_blocked")
        val TOTAL_TRACKERS_BLOCKED = longPreferencesKey("total_trackers_blocked")
        val TOTAL_HTTPS_UPGRADES = longPreferencesKey("total_https_upgrades")
        val TOTAL_POPUPS_BLOCKED = longPreferencesKey("total_popups_blocked")

        val SAVED_TABS_JSON = stringPreferencesKey("saved_tabs_json")
        val ACTIVE_TAB_ID = stringPreferencesKey("active_tab_id")
    }

    val settings: Flow<BrowserSettings> = context.browserDataStore.data.map { prefs ->
        val engine = prefs[Keys.SEARCH_ENGINE]?.let { name ->
            SearchEngine.entries.firstOrNull { it.name == name }
        } ?: SearchEngine.GOOGLE
        val theme = prefs[Keys.THEME_MODE]?.let { name ->
            BrowserThemeMode.entries.firstOrNull { it.name == name }
        } ?: BrowserThemeMode.DARK

        BrowserSettings(
            defaultSearchEngine = engine,
            homepageUrl = prefs[Keys.HOMEPAGE_URL]?.takeIf { it.isNotBlank() } ?: BROWSER_HOME_URL,
            desktopModeDefault = prefs[Keys.DESKTOP_MODE_DEFAULT] ?: false,
            javaScriptEnabled = prefs[Keys.JS_ENABLED] ?: true,
            cookiesEnabled = prefs[Keys.COOKIES_ENABLED] ?: true,
            thirdPartyCookiesEnabled = prefs[Keys.THIRD_PARTY_COOKIES] ?: false,
            blockAds = prefs[Keys.BLOCK_ADS] ?: true,
            blockTrackers = prefs[Keys.BLOCK_TRACKERS] ?: true,
            blockPopups = prefs[Keys.BLOCK_POPUPS] ?: true,
            httpsOnlyUpgrade = prefs[Keys.HTTPS_ONLY_UPGRADE] ?: true,
            safeBrowsingEnabled = prefs[Keys.SAFE_BROWSING] ?: true,
            themeMode = theme,
            fontSizePercent = (prefs[Keys.FONT_SIZE_PERCENT] ?: 100).coerceIn(75, 150)
        )
    }

    val privacyStats: Flow<PrivacyStats> = context.browserDataStore.data.map { prefs ->
        PrivacyStats(
            totalAdsBlocked = prefs[Keys.TOTAL_ADS_BLOCKED] ?: 0L,
            totalTrackersBlocked = prefs[Keys.TOTAL_TRACKERS_BLOCKED] ?: 0L,
            totalHttpsUpgrades = prefs[Keys.TOTAL_HTTPS_UPGRADES] ?: 0L,
            totalPopupsBlocked = prefs[Keys.TOTAL_POPUPS_BLOCKED] ?: 0L
        )
    }

    suspend fun updateSettings(transform: (BrowserSettings) -> BrowserSettings) {
        context.browserDataStore.edit { prefs ->
            val current = settings.first()
            val updated = transform(current)
            prefs[Keys.SEARCH_ENGINE] = updated.defaultSearchEngine.name
            prefs[Keys.HOMEPAGE_URL] = updated.homepageUrl
            prefs[Keys.DESKTOP_MODE_DEFAULT] = updated.desktopModeDefault
            prefs[Keys.JS_ENABLED] = updated.javaScriptEnabled
            prefs[Keys.COOKIES_ENABLED] = updated.cookiesEnabled
            prefs[Keys.THIRD_PARTY_COOKIES] = updated.thirdPartyCookiesEnabled
            prefs[Keys.BLOCK_ADS] = updated.blockAds
            prefs[Keys.BLOCK_TRACKERS] = updated.blockTrackers
            prefs[Keys.BLOCK_POPUPS] = updated.blockPopups
            prefs[Keys.HTTPS_ONLY_UPGRADE] = updated.httpsOnlyUpgrade
            prefs[Keys.SAFE_BROWSING] = updated.safeBrowsingEnabled
            prefs[Keys.THEME_MODE] = updated.themeMode.name
            prefs[Keys.FONT_SIZE_PERCENT] = updated.fontSizePercent.coerceIn(75, 150)
        }
    }

    suspend fun incrementAdsBlocked(delta: Long = 1L) {
        if (delta <= 0L) return
        context.browserDataStore.edit { prefs ->
            prefs[Keys.TOTAL_ADS_BLOCKED] = (prefs[Keys.TOTAL_ADS_BLOCKED] ?: 0L) + delta
        }
    }

    suspend fun incrementTrackersBlocked(delta: Long = 1L) {
        if (delta <= 0L) return
        context.browserDataStore.edit { prefs ->
            prefs[Keys.TOTAL_TRACKERS_BLOCKED] = (prefs[Keys.TOTAL_TRACKERS_BLOCKED] ?: 0L) + delta
        }
    }

    suspend fun incrementHttpsUpgrades() {
        context.browserDataStore.edit { prefs ->
            prefs[Keys.TOTAL_HTTPS_UPGRADES] = (prefs[Keys.TOTAL_HTTPS_UPGRADES] ?: 0L) + 1L
        }
    }

    suspend fun incrementPopupsBlocked() {
        context.browserDataStore.edit { prefs ->
            prefs[Keys.TOTAL_POPUPS_BLOCKED] = (prefs[Keys.TOTAL_POPUPS_BLOCKED] ?: 0L) + 1L
        }
    }

    suspend fun resetPrivacyStats() {
        context.browserDataStore.edit { prefs ->
            prefs[Keys.TOTAL_ADS_BLOCKED] = 0L
            prefs[Keys.TOTAL_TRACKERS_BLOCKED] = 0L
            prefs[Keys.TOTAL_HTTPS_UPGRADES] = 0L
            prefs[Keys.TOTAL_POPUPS_BLOCKED] = 0L
        }
    }

    suspend fun saveTabsSnapshot(tabs: List<SavedTabSnapshot>, activeTabId: String) {
        val json = tabListAdapter.toJson(tabs)
        context.browserDataStore.edit { prefs ->
            prefs[Keys.SAVED_TABS_JSON] = json
            prefs[Keys.ACTIVE_TAB_ID] = activeTabId
        }
    }

    suspend fun restoreTabsSnapshot(): Pair<List<SavedTabSnapshot>, String?> {
        val prefs = context.browserDataStore.data.first()
        val json = prefs[Keys.SAVED_TABS_JSON] ?: return emptyList<SavedTabSnapshot>() to null
        val tabs = try {
            tabListAdapter.fromJson(json).orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        return tabs to prefs[Keys.ACTIVE_TAB_ID]
    }
}
