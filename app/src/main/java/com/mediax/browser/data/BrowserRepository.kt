package com.mediax.browser.data

import com.mediax.browser.domain.BROWSER_HOME_URL
import com.mediax.browser.domain.BrowserSettings
import com.mediax.browser.domain.PrivacyStats
import com.mediax.browser.domain.SavedTabSnapshot
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class BrowserRepository(
    private val dao: BrowserDao,
    private val preferences: BrowserPreferences
) {
    val settings: Flow<BrowserSettings> = preferences.settings
    val privacyStats: Flow<PrivacyStats> = preferences.privacyStats
    val folders: Flow<List<BookmarkFolderEntity>> = dao.observeFolders()
    val bookmarks: Flow<List<BookmarkEntity>> = dao.observeBookmarks()
    val recentHistory: Flow<List<HistoryEntity>> = dao.observeRecentHistory()
    val frequentHistory: Flow<List<HistoryEntity>> = dao.observeFrequentHistory()
    val searchHistory: Flow<List<SearchHistoryEntity>> = dao.observeSearchHistory()
    val allSitePrivacy: Flow<List<SitePrivacyEntity>> = dao.observeAllSitePrivacy()
    val downloads: Flow<List<BrowserDownloadEntity>> = dao.observeDownloads()

    suspend fun updateSettings(transform: (BrowserSettings) -> BrowserSettings) =
        preferences.updateSettings(transform)

    suspend fun incrementAdsBlocked() = preferences.incrementAdsBlocked(1L)
    suspend fun incrementTrackersBlocked() = preferences.incrementTrackersBlocked(1L)
    suspend fun incrementHttpsUpgrades() = preferences.incrementHttpsUpgrades()
    suspend fun incrementPopupsBlocked() = preferences.incrementPopupsBlocked()
    suspend fun resetPrivacyStats() = preferences.resetPrivacyStats()

    suspend fun saveTabsSnapshot(tabs: List<SavedTabSnapshot>, activeTabId: String) =
        preferences.saveTabsSnapshot(tabs, activeTabId)

    suspend fun restoreTabsSnapshot(): Pair<List<SavedTabSnapshot>, String?> =
        preferences.restoreTabsSnapshot()

    // Bookmark Folders
    suspend fun addFolder(name: String): BookmarkFolderEntity {
        val clean = name.trim().ifEmpty { "Folder" }
        val entity = BookmarkFolderEntity(
            id = "folder_${UUID.randomUUID()}",
            name = clean,
            createdAtMs = System.currentTimeMillis()
        )
        dao.upsertFolder(entity)
        return entity
    }

    suspend fun deleteCustomFolder(folderId: String) {
        dao.moveBookmarksToGeneral(folderId)
        dao.deleteCustomFolder(folderId)
    }

    // Bookmarks
    suspend fun saveBookmark(
        title: String,
        url: String,
        folderId: String = BrowserDatabase.FOLDER_GENERAL,
        existingId: String? = null
    ) {
        if (url.isBlank() || url == BROWSER_HOME_URL) return
        val existing = existingId?.let { null } ?: dao.getBookmarkByUrl(url)
        dao.upsertBookmark(
            BookmarkEntity(
                id = existingId ?: existing?.id ?: UUID.randomUUID().toString(),
                title = title.trim().ifEmpty { url },
                url = url.trim(),
                folderId = folderId.ifBlank { BrowserDatabase.FOLDER_GENERAL },
                createdAtMs = existing?.createdAtMs ?: System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteBookmark(id: String) = dao.deleteBookmark(id)

    suspend fun findBookmarkByUrl(url: String): BookmarkEntity? = dao.getBookmarkByUrl(url)

    // History
    suspend fun recordVisit(url: String, title: String) {
        if (url.isBlank() || url == BROWSER_HOME_URL || url == "about:blank") return
        val existing = dao.getHistoryEntry(url)
        val now = System.currentTimeMillis()
        dao.upsertHistory(
            HistoryEntity(
                url = url,
                title = title.trim().ifEmpty { existing?.title ?: url },
                visitCount = (existing?.visitCount ?: 0) + 1,
                lastVisitedAtMs = now
            )
        )
    }

    suspend fun deleteHistoryEntry(url: String) = dao.deleteHistoryEntry(url)
    suspend fun clearHistory() = dao.clearHistory()

    // Search History
    suspend fun recordSearch(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        dao.upsertSearchQuery(SearchHistoryEntity(query = clean, searchedAtMs = System.currentTimeMillis()))
    }

    suspend fun deleteSearchQuery(query: String) = dao.deleteSearchQuery(query)
    suspend fun clearSearchHistory() = dao.clearSearchHistory()

    // Per-site Privacy Rules
    suspend fun saveSitePrivacy(rule: SitePrivacyEntity) =
        dao.upsertSitePrivacy(rule.copy(host = rule.host.lowercase().removePrefix("www."), updatedAtMs = System.currentTimeMillis()))

    suspend fun getSitePrivacy(host: String): SitePrivacyEntity? =
        dao.getSitePrivacy(host.lowercase().removePrefix("www."))

    suspend fun deleteSitePrivacy(host: String) = dao.deleteSitePrivacy(host.lowercase().removePrefix("www."))
    suspend fun clearSitePrivacy() = dao.clearSitePrivacy()

    // Downloads
    suspend fun upsertDownload(entity: BrowserDownloadEntity) = dao.upsertDownload(entity)
    suspend fun getDownload(id: String): BrowserDownloadEntity? = dao.getDownload(id)
    suspend fun updateDownloadProgress(
        id: String,
        downloaded: Long,
        total: Long,
        status: String,
        supportsResume: Boolean
    ) = dao.updateDownloadProgress(id, downloaded, total, status, supportsResume, System.currentTimeMillis())

    suspend fun deleteDownload(id: String) = dao.deleteDownload(id)
    suspend fun clearDownloads() = dao.clearDownloads()
}
