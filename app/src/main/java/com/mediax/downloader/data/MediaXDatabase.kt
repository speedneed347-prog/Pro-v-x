package com.mediax.downloader.data

import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.RoomDatabase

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
    val createdAtMs: Long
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
    version = 1,
    exportSchema = false
)
abstract class MediaXDatabase : RoomDatabase() {
    abstract fun mediaXDao(): MediaXDao
}
