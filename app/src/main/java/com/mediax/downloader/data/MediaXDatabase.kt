package com.mediax.downloader.data

import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

enum class DownloadTaskStatus {
    QUEUED,
    DOWNLOADING,
    PROCESSING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

enum class LibraryMediaType {
    VIDEO,
    AUDIO
}

@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey val taskId: String,
    val title: String,
    val webpageUrl: String,
    val thumbnailUrl: String?,
    val resolutionLabel: String,
    val streamMode: String,
    val containerExt: String,
    val formatSelector: String,
    val status: String,
    val progressPercent: Float?,
    val speedText: String?,
    val etaText: String?,
    val outputFilePath: String?,
    val errorType: String?,
    val errorMessage: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(tableName = "media_library")
data class MediaLibraryEntity(
    @PrimaryKey val id: String,
    val title: String,
    val filePath: String,
    val thumbnailUrl: String?,
    val mediaType: String,
    val containerExt: String,
    val resolutionLabel: String,
    val durationSeconds: Long,
    val fileSizeBytes: Long,
    val videoCodec: String?,
    val audioCodec: String?,
    val sourceUrl: String,
    val savedToGallery: Boolean = false,
    val isLocked: Boolean = false,
    val isHidden: Boolean = false,
    val createdAtMs: Long,
    val sourceMediaId: String? = null
)

@Entity(tableName = "processor_tasks")
data class ProcessorTaskEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val categoryName: String,
    val currentOperation: String,
    val status: String,
    val progressPercent: Float?,
    val speedText: String?,
    val startedAtMs: Long,
    val updatedAtMs: Long,
    val errorMessage: String? = null
)

@Database(
    entities = [
        DownloadTaskEntity::class,
        MediaLibraryEntity::class,
        ProcessorTaskEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class MediaXDatabase : RoomDatabase() {
    abstract fun mediaXDao(): MediaXDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_library ADD COLUMN isLocked INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE media_library ADD COLUMN isHidden INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_library ADD COLUMN sourceMediaId TEXT DEFAULT NULL")
            }
        }
    }
}
