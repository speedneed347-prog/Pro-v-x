package com.mediax.downloader.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class PrivateMediaStorage(private val context: Context) {

    val libraryDir: File
        get() = File(context.filesDir, "mediax_library").apply { mkdirs() }

    val stagingDir: File
        get() = File(context.filesDir, "mediax_staging").apply { mkdirs() }

    fun createDestinationFile(taskId: String, title: String, extension: String): File {
        val safeTitle = title.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .take(48)
            .ifBlank { "mediax_file" }
        val safeExt = extension.lowercase().ifBlank { "mp4" }
        return File(libraryDir, "${safeTitle}_${taskId.take(8)}.$safeExt")
    }

    fun availableInternalStorageBytes(): Long {
        return try {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes
        } catch (_: Exception) {
            Long.MAX_VALUE
        }
    }

    fun hasMinimumStorage(minBytes: Long = 25L * 1024L * 1024L): Boolean {
        return availableInternalStorageBytes() >= minBytes
    }

    fun verifyFileReady(file: File?): Boolean {
        return file != null && file.exists() && file.isFile && file.length() > 0L
    }

    fun deletePrivateFile(filePath: String?): Boolean {
        if (filePath.isNullOrBlank()) return true
        val file = File(filePath)
        return if (file.exists()) file.delete() else true
    }

    suspend fun exportToGallery(item: MediaLibraryEntity): Result<String> = withContext(Dispatchers.IO) {
        val sourceFile = File(item.filePath)
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            return@withContext Result.failure(IllegalStateException("Private media file is missing on disk."))
        }

        val isAudio = item.mediaType == LibraryMediaType.AUDIO.name
        val mimeType = when (item.containerExt.lowercase()) {
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> if (isAudio) "audio/webm" else "video/webm"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            else -> if (isAudio) "audio/*" else "video/*"
        }

        val displayName = "${item.title.replace(Regex("[^A-Za-z0-9 ._-]"), "_").take(60)}.${item.containerExt}"
        val resolver = context.contentResolver

        return@withContext try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val collection = if (isAudio) {
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                }
                val relativePath = if (isAudio) {
                    "${Environment.DIRECTORY_MUSIC}/MediaX"
                } else {
                    "${Environment.DIRECTORY_MOVIES}/MediaX"
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(collection, values)
                    ?: return@withContext Result.failure(IllegalStateException("Failed to create MediaStore gallery entry."))
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out)
                    }
                } ?: return@withContext Result.failure(IllegalStateException("Failed to open gallery output stream."))

                val publishValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, publishValues, null, null)
                Result.success(uri.toString())
            } else {
                @Suppress("DEPRECATION")
                val targetDir = File(
                    Environment.getExternalStoragePublicDirectory(
                        if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
                    ),
                    "MediaX"
                ).apply { mkdirs() }
                val dest = File(targetDir, displayName)
                sourceFile.copyTo(dest, overwrite = true)
                Result.success(dest.absolutePath)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
