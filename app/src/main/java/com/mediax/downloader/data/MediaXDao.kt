package com.mediax.downloader.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaXDao {

    @Query("SELECT * FROM download_tasks WHERE status IN ('QUEUED', 'DOWNLOADING', 'PROCESSING', 'PAUSED') ORDER BY createdAtMs DESC")
    fun observeActiveDownloads(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks ORDER BY updatedAtMs DESC")
    fun observeDownloadHistory(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE taskId = :taskId LIMIT 1")
    suspend fun getDownloadTask(taskId: String): DownloadTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDownloadTask(task: DownloadTaskEntity)

    @Query("DELETE FROM download_tasks WHERE taskId = :taskId")
    suspend fun deleteDownloadTask(taskId: String)

    @Query("UPDATE download_tasks SET status = 'PAUSED', errorMessage = 'Interrupted by application restart. Tap Resume to retry.', updatedAtMs = :now WHERE status IN ('DOWNLOADING', 'PROCESSING')")
    suspend fun recoverInterruptedDownloads(now: Long)

    @Query("SELECT * FROM media_library ORDER BY createdAtMs DESC")
    fun observeMediaLibrary(): Flow<List<MediaLibraryEntity>>

    @Query("SELECT * FROM media_library WHERE id = :id LIMIT 1")
    suspend fun getLibraryItem(id: String): MediaLibraryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLibraryItem(item: MediaLibraryEntity)

    @Query("UPDATE media_library SET savedToGallery = 1 WHERE id = :id")
    suspend fun markSavedToGallery(id: String)

    @Query("DELETE FROM media_library WHERE id = :id")
    suspend fun deleteLibraryItem(id: String)

    @Query("SELECT * FROM processor_tasks WHERE status = 'RUNNING' ORDER BY startedAtMs ASC")
    fun observeRunningProcessors(): Flow<List<ProcessorTaskEntity>>

    @Query("SELECT * FROM processor_tasks ORDER BY updatedAtMs DESC")
    fun observeAllProcessorTasks(): Flow<List<ProcessorTaskEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProcessorTask(task: ProcessorTaskEntity)

    @Query("DELETE FROM processor_tasks WHERE taskId = :taskId")
    suspend fun clearProcessorsForTask(taskId: String)

    @Query("DELETE FROM processor_tasks WHERE status != 'RUNNING'")
    suspend fun clearInactiveProcessors()

    @Query("UPDATE processor_tasks SET status = 'FAILED', errorMessage = 'Interrupted by application restart', updatedAtMs = :now WHERE status = 'RUNNING'")
    suspend fun markInterruptedProcessorsFailed(now: Long)
}
