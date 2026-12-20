package com.mediax.browser.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BrowserDao {

    // Bookmark Folders
    @Query("SELECT * FROM browser_bookmark_folders ORDER BY createdAtMs ASC")
    fun observeFolders(): Flow<List<BookmarkFolderEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolder(folder: BookmarkFolderEntity)

    @Query("DELETE FROM browser_bookmark_folders WHERE id = :folderId AND id NOT IN ('folder_general', 'folder_favorites', 'folder_reading')")
    suspend fun deleteCustomFolder(folderId: String)

    @Query("UPDATE browser_bookmarks SET folderId = 'folder_general' WHERE folderId = :deletedFolderId")
    suspend fun moveBookmarksToGeneral(deletedFolderId: String)

    // Bookmarks
    @Query("SELECT * FROM browser_bookmarks ORDER BY createdAtMs DESC")
    fun observeBookmarks(): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM browser_bookmarks WHERE url = :url LIMIT 1")
    suspend fun getBookmarkByUrl(url: String): BookmarkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBookmark(bookmark: BookmarkEntity)

    @Query("DELETE FROM browser_bookmarks WHERE id = :id")
    suspend fun deleteBookmark(id: String)

    // History (Recently & Frequently Visited)
    @Query("SELECT * FROM browser_history ORDER BY lastVisitedAtMs DESC LIMIT 200")
    fun observeRecentHistory(): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM browser_history ORDER BY visitCount DESC, lastVisitedAtMs DESC LIMIT 24")
    fun observeFrequentHistory(): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM browser_history WHERE url = :url LIMIT 1")
    suspend fun getHistoryEntry(url: String): HistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistory(entry: HistoryEntity)

    @Query("DELETE FROM browser_history WHERE url = :url")
    suspend fun deleteHistoryEntry(url: String)

    @Query("DELETE FROM browser_history")
    suspend fun clearHistory()

    // Search History
    @Query("SELECT * FROM browser_search_history ORDER BY searchedAtMs DESC LIMIT 40")
    fun observeSearchHistory(): Flow<List<SearchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSearchQuery(entry: SearchHistoryEntity)

    @Query("DELETE FROM browser_search_history WHERE query = :query")
    suspend fun deleteSearchQuery(query: String)

    @Query("DELETE FROM browser_search_history")
    suspend fun clearSearchHistory()

    // Per-site Privacy Rules
    @Query("SELECT * FROM browser_site_privacy")
    fun observeAllSitePrivacy(): Flow<List<SitePrivacyEntity>>

    @Query("SELECT * FROM browser_site_privacy WHERE host = :host LIMIT 1")
    suspend fun getSitePrivacy(host: String): SitePrivacyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSitePrivacy(rule: SitePrivacyEntity)

    @Query("DELETE FROM browser_site_privacy WHERE host = :host")
    suspend fun deleteSitePrivacy(host: String)

    @Query("DELETE FROM browser_site_privacy")
    suspend fun clearSitePrivacy()

    // Downloads
    @Query("SELECT * FROM browser_downloads ORDER BY createdAtMs DESC")
    fun observeDownloads(): Flow<List<BrowserDownloadEntity>>

    @Query("SELECT * FROM browser_downloads WHERE id = :id LIMIT 1")
    suspend fun getDownload(id: String): BrowserDownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDownload(download: BrowserDownloadEntity)

    @Query("UPDATE browser_downloads SET downloadedBytes = :downloaded, totalBytes = :total, status = :status, supportsResume = :supportsResume, updatedAtMs = :now WHERE id = :id")
    suspend fun updateDownloadProgress(
        id: String,
        downloaded: Long,
        total: Long,
        status: String,
        supportsResume: Boolean,
        now: Long
    )

    @Query("DELETE FROM browser_downloads WHERE id = :id")
    suspend fun deleteDownload(id: String)

    @Query("DELETE FROM browser_downloads")
    suspend fun clearDownloads()
}
