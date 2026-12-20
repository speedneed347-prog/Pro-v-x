package com.mediax.browser.data

import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "browser_bookmark_folders")
data class BookmarkFolderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAtMs: Long
)

@Entity(tableName = "browser_bookmarks")
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val title: String,
    val url: String,
    val folderId: String,
    val createdAtMs: Long
)

@Entity(tableName = "browser_history")
data class HistoryEntity(
    @PrimaryKey val url: String,
    val title: String,
    val visitCount: Int = 1,
    val lastVisitedAtMs: Long
)

@Entity(tableName = "browser_search_history")
data class SearchHistoryEntity(
    @PrimaryKey val query: String,
    val searchedAtMs: Long
)

@Entity(tableName = "browser_site_privacy")
data class SitePrivacyEntity(
    @PrimaryKey val host: String,
    val shieldsEnabled: Boolean = true,
    val blockAds: Boolean = true,
    val blockTrackers: Boolean = true,
    val javaScriptEnabled: Boolean = true,
    val cookiesEnabled: Boolean = true,
    val desktopMode: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "browser_downloads")
data class BrowserDownloadEntity(
    @PrimaryKey val id: String,
    val url: String,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val status: String,
    val localUri: String? = null,
    val filePath: String? = null,
    val supportsResume: Boolean = false,
    val errorMessage: String? = null,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Database(
    entities = [
        BookmarkFolderEntity::class,
        BookmarkEntity::class,
        HistoryEntity::class,
        SearchHistoryEntity::class,
        SitePrivacyEntity::class,
        BrowserDownloadEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class BrowserDatabase : RoomDatabase() {
    abstract fun browserDao(): BrowserDao

    companion object {
        const val FOLDER_GENERAL = "folder_general"
        const val FOLDER_FAVORITES = "folder_favorites"
        const val FOLDER_READING = "folder_reading"

        val SEED_CALLBACK = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                val now = System.currentTimeMillis()
                db.execSQL(
                    "INSERT OR IGNORE INTO browser_bookmark_folders (id, name, createdAtMs) VALUES (?, ?, ?)",
                    arrayOf<Any>(FOLDER_GENERAL, "General", now)
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO browser_bookmark_folders (id, name, createdAtMs) VALUES (?, ?, ?)",
                    arrayOf<Any>(FOLDER_FAVORITES, "Favorites", now + 1)
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO browser_bookmark_folders (id, name, createdAtMs) VALUES (?, ?, ?)",
                    arrayOf<Any>(FOLDER_READING, "Reading List", now + 2)
                )
            }
        }
    }
}
