package com.mediax.downloader.browser

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "web_bookmarks")
data class WebBookmarkEntity(
    @PrimaryKey val id: String,
    val title: String,
    val url: String,
    val createdAtMs: Long
)

@Entity(tableName = "web_history")
data class WebHistoryEntity(
    @PrimaryKey val url: String,
    val title: String,
    val visitCount: Int = 1,
    val lastVisitedAtMs: Long
)

@Dao
interface InAppBrowserDao {
    @Query("SELECT * FROM web_bookmarks ORDER BY createdAtMs DESC")
    fun observeBookmarks(): Flow<List<WebBookmarkEntity>>

    @Query("SELECT * FROM web_bookmarks WHERE url = :url LIMIT 1")
    suspend fun getBookmarkByUrl(url: String): WebBookmarkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBookmark(bookmark: WebBookmarkEntity)

    @Query("DELETE FROM web_bookmarks WHERE id = :id")
    suspend fun deleteBookmark(id: String)

    @Query("SELECT * FROM web_history ORDER BY lastVisitedAtMs DESC LIMIT 200")
    fun observeRecentHistory(): Flow<List<WebHistoryEntity>>

    @Query("SELECT * FROM web_history ORDER BY visitCount DESC, lastVisitedAtMs DESC LIMIT 16")
    fun observeFrequentHistory(): Flow<List<WebHistoryEntity>>

    @Query("SELECT * FROM web_history WHERE url = :url LIMIT 1")
    suspend fun getHistoryByUrl(url: String): WebHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistory(entry: WebHistoryEntity)

    @Query("DELETE FROM web_history WHERE url = :url")
    suspend fun deleteHistory(url: String)

    @Query("DELETE FROM web_history")
    suspend fun clearHistory()
}

@Database(
    entities = [WebBookmarkEntity::class, WebHistoryEntity::class],
    version = 1,
    exportSchema = false
)
abstract class InAppBrowserDb : RoomDatabase() {
    abstract fun browserDao(): InAppBrowserDao
}
