package com.mediax.browser.download

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.URLUtil
import androidx.core.content.FileProvider
import com.mediax.browser.data.BrowserDownloadEntity
import com.mediax.browser.data.BrowserRepository
import com.mediax.browser.domain.BrowserDownloadStatus
import com.mediax.browser.domain.UrlResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Standalone Scoped-Storage-compliant download manager using OkHttp + HTTP Range requests.
 * Provides real progress tracking, Pause, Resume (when server supports Accept-Ranges: bytes),
 * Cancel, Delete, and Intent.ACTION_VIEW opening via MediaStore content URIs (API 29+).
 */
class BrowserDownloadManager(
    private val context: Context,
    private val repository: BrowserRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    fun enqueueDownload(
        url: String,
        userAgent: String? = null,
        contentDisposition: String? = null,
        mimeType: String? = null
    ): Boolean {
        if (!UrlResolver.isSafeWebScheme(url)) return false

        val cleanMime = mimeType?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        val guessedName = sanitizeFileName(URLUtil.guessFileName(url, contentDisposition, cleanMime))
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val tempFile = File(downloadsStagingDir(), "$id.part")

        val entity = BrowserDownloadEntity(
            id = id,
            url = url,
            fileName = guessedName,
            mimeType = cleanMime,
            totalBytes = -1L,
            downloadedBytes = 0L,
            status = BrowserDownloadStatus.QUEUED.name,
            localUri = null,
            filePath = tempFile.absolutePath,
            supportsResume = false,
            errorMessage = null,
            createdAtMs = now,
            updatedAtMs = now
        )

        scope.launch {
            repository.upsertDownload(entity)
            startOrResumeInternal(entity, userAgent, isResume = false)
        }
        return true
    }

    fun pauseDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        scope.launch {
            val current = repository.getDownload(id) ?: return@launch
            if (current.status == BrowserDownloadStatus.DOWNLOADING.name || current.status == BrowserDownloadStatus.QUEUED.name) {
                repository.upsertDownload(
                    current.copy(
                        status = BrowserDownloadStatus.PAUSED.name,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    fun resumeDownload(id: String, userAgent: String? = null) {
        if (activeJobs.containsKey(id)) return
        scope.launch {
            val current = repository.getDownload(id) ?: return@launch
            if (!UrlResolver.isSafeWebScheme(current.url)) return@launch
            startOrResumeInternal(current, userAgent, isResume = current.supportsResume)
        }
    }

    fun cancelDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        scope.launch {
            val current = repository.getDownload(id) ?: return@launch
            current.filePath?.let { path ->
                runCatching { File(path).delete() }
            }
            repository.upsertDownload(
                current.copy(
                    status = BrowserDownloadStatus.CANCELLED.name,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    fun deleteDownload(id: String) {
        activeJobs.remove(id)?.cancel()
        scope.launch {
            val current = repository.getDownload(id)
            if (current != null) {
                current.filePath?.let { path ->
                    runCatching { File(path).delete() }
                }
                current.localUri?.let { uriStr ->
                    runCatching {
                        val uri = Uri.parse(uriStr)
                        if (uri.scheme == "content") {
                            context.contentResolver.delete(uri, null, null)
                        }
                    }
                }
            }
            repository.deleteDownload(id)
        }
    }

    fun buildOpenIntent(entity: BrowserDownloadEntity): Intent? {
        val uriStr = entity.localUri
        val uri = when {
            !uriStr.isNullOrBlank() -> Uri.parse(uriStr)
            !entity.filePath.isNullOrBlank() && File(entity.filePath).exists() -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    runCatching {
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.browser.fileprovider",
                            File(entity.filePath)
                        )
                    }.getOrNull()
                } else {
                    Uri.fromFile(File(entity.filePath))
                }
            }
            else -> return null
        }
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, entity.mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun startOrResumeInternal(
        entity: BrowserDownloadEntity,
        userAgent: String?,
        isResume: Boolean
    ) {
        val job = scope.launch {
            val stagingFile = entity.filePath?.let { File(it) } ?: File(downloadsStagingDir(), "${entity.id}.part")
            stagingFile.parentFile?.mkdirs()

            var existingBytes = if (isResume && stagingFile.exists()) stagingFile.length() else 0L
            if (!isResume && stagingFile.exists()) {
                stagingFile.delete()
                existingBytes = 0L
            }

            repository.upsertDownload(
                entity.copy(
                    status = BrowserDownloadStatus.DOWNLOADING.name,
                    downloadedBytes = existingBytes,
                    errorMessage = null,
                    updatedAtMs = System.currentTimeMillis()
                )
            )

            try {
                val reqBuilder = Request.Builder().url(entity.url)
                if (!userAgent.isNullOrBlank()) {
                    reqBuilder.header("User-Agent", userAgent)
                }
                val cookies = runCatching { CookieManager.getInstance().getCookie(entity.url) }.getOrNull()
                if (!cookies.isNullOrBlank()) {
                    reqBuilder.header("Cookie", cookies)
                }
                if (existingBytes > 0L) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }

                client.newCall(reqBuilder.build()).execute().use { response ->
                    if (!response.isSuccessful && response.code != 206) {
                        throw IllegalStateException("Server returned HTTP ${response.code}")
                    }

                    val body = response.body ?: throw IllegalStateException("Empty response body")
                    val appendMode = response.code == 206 && existingBytes > 0L
                    if (!appendMode && existingBytes > 0L) {
                        existingBytes = 0L
                    }

                    val acceptRanges = response.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true ||
                        response.code == 206
                    val contentLength = body.contentLength()
                    val totalBytes = when {
                        appendMode && contentLength > 0L -> existingBytes + contentLength
                        contentLength > 0L -> contentLength
                        else -> entity.totalBytes
                    }

                    val mime = response.header("Content-Type")?.substringBefore(';')?.trim()
                        ?.takeIf { it.isNotBlank() } ?: entity.mimeType
                    val disposition = response.header("Content-Disposition")
                    val finalName = if (!disposition.isNullOrBlank()) {
                        sanitizeFileName(URLUtil.guessFileName(entity.url, disposition, mime))
                    } else {
                        entity.fileName
                    }

                    var downloaded = existingBytes
                    var lastReportMs = 0L
                    val buffer = ByteArray(16 * 1024)

                    if (appendMode) {
                        RandomAccessFile(stagingFile, "rw").use { raf ->
                            raf.seek(existingBytes)
                            body.byteStream().use { input ->
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    raf.write(buffer, 0, read)
                                    downloaded += read
                                    val now = System.currentTimeMillis()
                                    if (now - lastReportMs >= 250L) {
                                        lastReportMs = now
                                        repository.updateDownloadProgress(
                                            id = entity.id,
                                            downloaded = downloaded,
                                            total = totalBytes,
                                            status = BrowserDownloadStatus.DOWNLOADING.name,
                                            supportsResume = acceptRanges
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        FileOutputStream(stagingFile, false).use { output ->
                            body.byteStream().use { input ->
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    output.write(buffer, 0, read)
                                    downloaded += read
                                    val now = System.currentTimeMillis()
                                    if (now - lastReportMs >= 250L) {
                                        lastReportMs = now
                                        repository.updateDownloadProgress(
                                            id = entity.id,
                                            downloaded = downloaded,
                                            total = totalBytes,
                                            status = BrowserDownloadStatus.DOWNLOADING.name,
                                            supportsResume = acceptRanges
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val published = publishToDownloads(stagingFile, finalName, mime)
                    repository.upsertDownload(
                        entity.copy(
                            fileName = finalName,
                            mimeType = mime,
                            downloadedBytes = downloaded,
                            totalBytes = if (totalBytes > 0L) totalBytes else downloaded,
                            status = BrowserDownloadStatus.COMPLETED.name,
                            localUri = published.first,
                            filePath = published.second,
                            supportsResume = false,
                            errorMessage = null,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                repository.upsertDownload(
                    entity.copy(
                        downloadedBytes = stagingFile.takeIf { it.exists() }?.length() ?: entity.downloadedBytes,
                        status = BrowserDownloadStatus.FAILED.name,
                        errorMessage = e.message?.take(140) ?: "Download failed",
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
            } finally {
                activeJobs.remove(entity.id)
            }
        }
        activeJobs[entity.id] = job
    }

    private fun publishToDownloads(stagingFile: File, fileName: String, mimeType: String): Pair<String?, String?> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ShieldX")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                return try {
                    resolver.openOutputStream(uri)?.use { out ->
                        stagingFile.inputStream().use { input -> input.copyTo(out) }
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    stagingFile.delete()
                    uri.toString() to null
                } catch (_: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                    val fallback = moveToPrivateDownloads(stagingFile, fileName)
                    null to fallback.absolutePath
                }
            }
        }
        val target = moveToPrivateDownloads(stagingFile, fileName)
        return null to target.absolutePath
    }

    private fun moveToPrivateDownloads(stagingFile: File, fileName: String): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(context.filesDir, "browser_downloads")
        dir.mkdirs()
        var target = File(dir, fileName)
        if (target.exists()) {
            val base = fileName.substringBeforeLast('.')
            val ext = fileName.substringAfterLast('.', missingDelimiterValue = "")
            val suffix = System.currentTimeMillis().toString().takeLast(5)
            target = if (ext.isNotEmpty()) File(dir, "${base}_$suffix.$ext") else File(dir, "${base}_$suffix")
        }
        stagingFile.copyTo(target, overwrite = true)
        stagingFile.delete()
        return target
    }

    private fun downloadsStagingDir(): File = File(context.cacheDir, "browser_dl_staging").apply { mkdirs() }

    private fun sanitizeFileName(raw: String): String {
        val base = raw.trim().ifEmpty { "download_${System.currentTimeMillis()}" }
            .replace(Regex("""[\\/:*?"<>|]+"""), "_")
            .replace("..", "_")
            .take(120)
        return base.ifBlank { "download.bin" }
    }
}
