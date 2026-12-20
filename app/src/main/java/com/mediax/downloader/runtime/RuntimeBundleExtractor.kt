package com.mediax.downloader.runtime

import android.content.Context
import android.os.Build
import android.system.Os
import com.example.R
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

data class BundleExtractionResult(
    val pythonExtracted: Boolean,
    val ffmpegExtracted: Boolean,
    val ytDlpSeeded: Boolean,
    val symlinksCreated: Int,
    val filesExtracted: Int,
    val skippedBecauseUpToDate: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Extracts APK-bundled runtime shared-library archives (libpython.zip.so, libffmpeg.zip.so)
 * and res/raw/ytdlp into private internal storage while preserving Unix symlinks stored in
 * ZIP Central Directory external attributes (S_IFLNK = 0xA000).
 *
 * IMPORTANT: No executable ELF binary is ever executed from files/. Only the APK-bundled
 * executables in read-only applicationInfo.nativeLibraryDir (libffmpeg.so, libffprobe.so,
 * libpython3.so, libqjs.so) are invoked via ProcessBuilder; these extracted directories supply
 * their shared libraries, Python 3.12 stdlib, OpenSSL CA bundle, and yt-dlp zipapp.
 */
class RuntimeBundleExtractor(
    private val context: Context,
    private val paths: RuntimePaths
) {

    @Synchronized
    fun ensureExtracted(force: Boolean = false): BundleExtractionResult {
        paths.ensureDirectories()
        val pythonZip = paths.bundledPythonZipFile
        val ffmpegZip = paths.bundledFfmpegZipFile

        if (!pythonZip.exists() && !ffmpegZip.exists()) {
            if (paths.ffmpegRootDir.exists()) {
                runCatching { paths.ffmpegRootDir.deleteRecursively() }
            }
            return BundleExtractionResult(
                pythonExtracted = false,
                ffmpegExtracted = true, // Static FFmpeg/FFprobe do not require extracted archives
                ytDlpSeeded = seedYtDlpIfMissing(),
                symlinksCreated = 0,
                filesExtracted = 0,
                errorMessage = null
            )
        }

        // Clean stale extracted FFmpeg libs when using self-contained static libffmpeg.so/libffprobe.so
        if (!ffmpegZip.exists() && paths.ffmpegRootDir.exists()) {
            runCatching { paths.ffmpegRootDir.deleteRecursively() }
        }

        val currentStamp = buildStamp(pythonZip, ffmpegZip)
        val stampFile = paths.bundleStampFile
        val pythonMarker = File(paths.pythonLibDir, "libpython3.12.so.1.0")
        val androidSupportMarker = File(paths.pythonLibDir, "libandroid-support.so")
        val ffmpegMarker = File(paths.ffmpegLibDir, "libavcodec.so.61")
        val avdeviceMarker = File(paths.ffmpegLibDir, "libavdevice.so.61")
        val certMarker = paths.bundledCertFile

        val pyReady = !pythonZip.exists() || (isReadableNonEmpty(pythonMarker) && isReadableNonEmpty(androidSupportMarker) && isReadableNonEmpty(certMarker))
        val ffReady = !ffmpegZip.exists() || (isReadableNonEmpty(ffmpegMarker) && isReadableNonEmpty(avdeviceMarker))

        if (!force &&
            stampFile.exists() &&
            stampFile.readText().trim() == currentStamp &&
            pyReady &&
            ffReady
        ) {
            val ytSeeded = seedYtDlpIfMissing()
            return BundleExtractionResult(
                pythonExtracted = !pythonZip.exists() || (isReadableNonEmpty(pythonMarker) && isReadableNonEmpty(androidSupportMarker)),
                ffmpegExtracted = ffReady,
                ytDlpSeeded = ytSeeded,
                symlinksCreated = 0,
                filesExtracted = 0,
                skippedBecauseUpToDate = true
            )
        }

        var filesCount = 0
        var linksCount = 0
        var pyOk = !pythonZip.exists()
        var ffOk = !ffmpegZip.exists()
        var error: String? = null

        try {
            if (pythonZip.exists() && pythonZip.isFile) {
                paths.pythonRootDir.deleteRecursively()
                paths.pythonRootDir.mkdirs()
                ensureDirTraversable(paths.pythonRootDir)
                val (f, l) = extractZipWithSymlinks(pythonZip, paths.pythonRootDir)
                filesCount += f
                linksCount += l
                ensureDirTraversable(paths.pythonUsrDir)
                ensureDirTraversable(paths.pythonLibDir)
                pyOk = isReadableNonEmpty(pythonMarker) && isReadableNonEmpty(androidSupportMarker) && isReadableNonEmpty(certMarker)
                paths.appendLog("INFO", "BUNDLE", "Extracted Python 3.12 runtime ($f files, $l symlinks, ok=$pyOk).")
            }

            if (ffmpegZip.exists() && ffmpegZip.isFile) {
                paths.ffmpegRootDir.deleteRecursively()
                paths.ffmpegRootDir.mkdirs()
                ensureDirTraversable(paths.ffmpegRootDir)
                val (f, l) = extractZipWithSymlinks(ffmpegZip, paths.ffmpegRootDir)
                filesCount += f
                linksCount += l
                ensureDirTraversable(paths.ffmpegLibDir)
                ffOk = isReadableNonEmpty(ffmpegMarker) && isReadableNonEmpty(avdeviceMarker)
                paths.appendLog("INFO", "BUNDLE", "Extracted FFmpeg shared libraries ($f files, $l symlinks, ok=$ffOk).")
            }

            val ytSeeded = seedYtDlpIfMissing()

            if (pyOk && ffOk) {
                stampFile.parentFile?.mkdirs()
                stampFile.writeText(currentStamp)
            } else {
                error = buildString {
                    if (pythonZip.exists() && !isReadableNonEmpty(pythonMarker)) append("libpython3.12.so.1.0 missing or unreadable. ")
                    if (pythonZip.exists() && !isReadableNonEmpty(androidSupportMarker)) append("libandroid-support.so missing or unreadable. ")
                    if (pythonZip.exists() && !isReadableNonEmpty(certMarker)) append("usr/etc/tls/cert.pem missing or unreadable. ")
                    if (ffmpegZip.exists() && !isReadableNonEmpty(ffmpegMarker)) append("libavcodec.so.61 missing or unreadable. ")
                    if (ffmpegZip.exists() && !isReadableNonEmpty(avdeviceMarker)) append("libavdevice.so.61 missing or unreadable.")
                }.trim()
                paths.appendLog("ERROR", "BUNDLE", error)
            }

            return BundleExtractionResult(
                pythonExtracted = pyOk,
                ffmpegExtracted = ffOk,
                ytDlpSeeded = ytSeeded,
                symlinksCreated = linksCount,
                filesExtracted = filesCount,
                errorMessage = error
            )
        } catch (e: Exception) {
            val msg = "Runtime bundle extraction failed: ${e.message ?: e::class.java.simpleName}"
            paths.appendLog("ERROR", "BUNDLE", msg)
            return BundleExtractionResult(
                pythonExtracted = isReadableNonEmpty(pythonMarker) && isReadableNonEmpty(androidSupportMarker),
                ffmpegExtracted = !ffmpegZip.exists() || isReadableNonEmpty(ffmpegMarker),
                ytDlpSeeded = paths.packageFile(RuntimePackageId.YTDLP).exists(),
                symlinksCreated = linksCount,
                filesExtracted = filesCount,
                errorMessage = msg
            )
        }
    }

    /**
     * Copies bundled official yt-dlp zipapp from res/raw/ytdlp only when no copy exists yet
     * so newer user-updated copies are preserved.
     */
    fun seedYtDlpIfMissing(): Boolean {
        val target = paths.packageFile(RuntimePackageId.YTDLP)
        if (target.exists() && target.length() > 100_000L) return false
        return try {
            target.parentFile?.mkdirs()
            val tmp = File(paths.tempDir, "ytdlp_seed.tmp")
            context.resources.openRawResource(R.raw.ytdlp).use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output)
                    output.flush()
                }
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            runCatching { target.setReadable(true, true) }
            paths.appendLog("INFO", "BUNDLE", "Seeded official bundled yt-dlp zipapp (${target.length()} bytes).")
            true
        } catch (e: Exception) {
            paths.appendLog("WARN", "BUNDLE", "Could not seed res/raw/ytdlp: ${e.message}")
            false
        }
    }

    private fun buildStamp(pythonZip: File, ffmpegZip: File): String {
        val pyInfo = if (pythonZip.exists()) "${pythonZip.length()}:${pythonZip.lastModified()}" else "none"
        val ffInfo = if (ffmpegZip.exists()) "${ffmpegZip.length()}:${ffmpegZip.lastModified()}" else "static"
        return "v3|py=$pyInfo|ff=$ffInfo"
    }

    private fun isReadableNonEmpty(file: File): Boolean =
        file.exists() && file.length() > 0L && file.canRead()

    private fun ensureDirTraversable(dir: File) {
        if (!dir.exists()) return
        runCatching {
            dir.setReadable(true, false)
            dir.setExecutable(true, false)
        }
    }

    /**
     * Pure-Kotlin ZIP Central Directory extractor preserving POSIX symlinks (S_IFLNK)
     * and guarding against path traversal (Zip Slip).
     */
    internal fun extractZipWithSymlinks(zipFile: File, targetDir: File): Pair<Int, Int> {
        val canonicalRoot = targetDir.canonicalPath
        var extractedFiles = 0
        var createdSymlinks = 0
        val failedSymlinks = mutableListOf<Pair<File, String>>()

        RandomAccessFile(zipFile, "r").use { raf ->
            val fileLen = raf.length()
            val eocdSearchSize = minOf(fileLen, 65_557L).toInt()
            val tail = ByteArray(eocdSearchSize)
            raf.seek(fileLen - eocdSearchSize)
            raf.readFully(tail)

            var eocdPos = -1
            for (i in eocdSearchSize - 22 downTo 0) {
                if (tail[i] == 0x50.toByte() &&
                    tail[i + 1] == 0x4b.toByte() &&
                    tail[i + 2] == 0x05.toByte() &&
                    tail[i + 3] == 0x06.toByte()
                ) {
                    val commentLen = (tail[i + 20].toInt() and 0xFF) or
                        ((tail[i + 21].toInt() and 0xFF) shl 8)
                    if (i + 22 + commentLen == eocdSearchSize) {
                        eocdPos = i
                        break
                    }
                }
            }
            if (eocdPos < 0) {
                throw IllegalStateException("Invalid ZIP archive (EOCD not found): ${zipFile.name}")
            }

            // ByteBuffer.wrap(tail, offset, len) sets position=offset relative to tail[0],
            // so slice() or offset-adjusted indexing is required!
            val eocdBuf = ByteBuffer.wrap(tail, eocdPos, 22).slice().order(ByteOrder.LITTLE_ENDIAN)
            eocdBuf.position(10)
            val totalEntries = eocdBuf.short.toInt() and 0xFFFF
            val cdSize = eocdBuf.int.toLong() and 0xFFFFFFFFL
            val cdOffset = eocdBuf.int.toLong() and 0xFFFFFFFFL

            if (cdOffset < 0L || cdSize < 0L || cdOffset + cdSize > fileLen) {
                throw IllegalStateException("Corrupt ZIP central directory in ${zipFile.name} (offset=$cdOffset, size=$cdSize, fileLen=$fileLen)")
            }

            val cdBytes = ByteArray(cdSize.toInt())
            raf.seek(cdOffset)
            raf.readFully(cdBytes)
            val cdBuf = ByteBuffer.wrap(cdBytes).order(ByteOrder.LITTLE_ENDIAN)

            for (idx in 0 until totalEntries) {
                if (cdBuf.remaining() < 46) break
                val sig = cdBuf.int
                if (sig != CENTRAL_DIR_SIG) break

                cdBuf.position(cdBuf.position() + 6) // version made/needed, flags
                val method = cdBuf.short.toInt() and 0xFFFF
                cdBuf.position(cdBuf.position() + 8) // mod time/date, crc32
                val compSize = cdBuf.int.toLong() and 0xFFFFFFFFL
                val uncompSize = cdBuf.int.toLong() and 0xFFFFFFFFL
                val nameLen = cdBuf.short.toInt() and 0xFFFF
                val extraLen = cdBuf.short.toInt() and 0xFFFF
                val commentLen = cdBuf.short.toInt() and 0xFFFF
                cdBuf.position(cdBuf.position() + 4) // disk start, internal attrs
                val extAttrs = cdBuf.int
                val localHeaderOffset = cdBuf.int.toLong() and 0xFFFFFFFFL

                val nameBytes = ByteArray(nameLen)
                cdBuf.get(nameBytes)
                val entryName = String(nameBytes, Charsets.UTF_8)
                cdBuf.position(cdBuf.position() + extraLen + commentLen)

                // Zip Slip protection
                val outFile = File(targetDir, entryName)
                if (!outFile.canonicalPath.startsWith("$canonicalRoot${File.separator}") &&
                    outFile.canonicalPath != canonicalRoot
                ) {
                    throw SecurityException("Blocked unsafe ZIP entry path: $entryName")
                }

                if (entryName.endsWith("/")) {
                    outFile.mkdirs()
                    continue
                }

                val unixMode = (extAttrs ushr 16) and 0xFFFF
                val isSymlink = (unixMode and 0xF000) == 0xA000

                outFile.parentFile?.mkdirs()

                val dataBytes = readEntryData(raf, localHeaderOffset, method, compSize, uncompSize)
                if (isSymlink) {
                    val linkTarget = String(dataBytes, Charsets.UTF_8)
                    if (outFile.exists() || isSymlinkPath(outFile)) {
                        outFile.delete()
                    }
                    if (createSymlinkSafe(linkTarget, outFile)) {
                        createdSymlinks++
                    } else {
                        failedSymlinks.add(outFile to linkTarget)
                    }
                } else {
                    FileOutputStream(outFile).use { it.write(dataBytes) }
                    runCatching { outFile.setReadable(true, false) }
                    extractedFiles++
                }
            }
        }

        // Fallback if OS/filesystem denied POSIX symlink creation: copy resolved target files.
        for ((linkFile, linkTarget) in failedSymlinks) {
            val resolved = runCatching { File(linkFile.parentFile, linkTarget).canonicalFile }.getOrNull()
            if (resolved != null && resolved.exists() && resolved.isFile &&
                resolved.canonicalPath.startsWith("$canonicalRoot${File.separator}")
            ) {
                runCatching {
                    resolved.copyTo(linkFile, overwrite = true)
                    linkFile.setReadable(true, false)
                    createdSymlinks++
                }.onFailure {
                    paths.appendLog("WARN", "BUNDLE", "Symlink fallback copy failed: ${linkFile.name} -> $linkTarget (${it.message})")
                }
            } else {
                paths.appendLog("WARN", "BUNDLE", "Symlink target missing: ${linkFile.name} -> $linkTarget")
            }
        }
        return extractedFiles to createdSymlinks
    }

    private fun readEntryData(
        raf: RandomAccessFile,
        localOffset: Long,
        method: Int,
        compSize: Long,
        uncompSize: Long
    ): ByteArray {
        val lh = ByteArray(30)
        raf.seek(localOffset)
        raf.readFully(lh)
        val lhBuf = ByteBuffer.wrap(lh).order(ByteOrder.LITTLE_ENDIAN)
        val sig = lhBuf.int
        if (sig != LOCAL_HEADER_SIG) {
            throw IllegalStateException("Bad local ZIP header at $localOffset")
        }
        lhBuf.position(26)
        val localNameLen = lhBuf.short.toInt() and 0xFFFF
        val localExtraLen = lhBuf.short.toInt() and 0xFFFF
        val dataOffset = localOffset + 30L + localNameLen + localExtraLen

        val compressed = ByteArray(compSize.toInt())
        raf.seek(dataOffset)
        raf.readFully(compressed)

        return when (method) {
            0 -> compressed // STORE
            8 -> inflateRaw(compressed, uncompSize.coerceAtLeast(0L).toInt()) // DEFLATE
            else -> throw UnsupportedOperationException("Unsupported ZIP compression method: $method")
        }
    }

    private fun inflateRaw(input: ByteArray, expectedSize: Int): ByteArray {
        val inflater = Inflater(true)
        return try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream(expectedSize.coerceAtLeast(1024))
            val buf = ByteArray(16 * 1024)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count > 0) {
                    out.write(buf, 0, count)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun createSymlinkSafe(linkTarget: String, outFile: File): Boolean {
        val osOk = runCatching {
            Os.symlink(linkTarget, outFile.absolutePath)
            isSymlinkPath(outFile) || outFile.exists()
        }.getOrDefault(false)
        if (osOk) return true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nioOk = runCatching {
                java.nio.file.Files.createSymbolicLink(
                    outFile.toPath(),
                    java.nio.file.Paths.get(linkTarget)
                )
                java.nio.file.Files.isSymbolicLink(outFile.toPath())
            }.getOrDefault(false)
            if (nioOk) return true
        }
        return false
    }

    private fun isSymlinkPath(file: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nio = runCatching { java.nio.file.Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)
            if (nio) return true
        }
        return runCatching {
            val lstat = Os.lstat(file.absolutePath)
            (lstat.st_mode and 0xF000) == 0xA000
        }.getOrDefault(false)
    }

    companion object {
        private const val CENTRAL_DIR_SIG = 0x02014b50
        private const val LOCAL_HEADER_SIG = 0x04034b50
    }
}
