package com.mediax.downloader.runtime

import android.content.Context
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RuntimePaths(private val context: Context) {

    val rootDir: File get() = File(context.filesDir, "runtime")
    val binDir: File get() = File(rootDir, "bin")
    val libDir: File get() = File(rootDir, "lib")
    val packagesDir: File get() = File(rootDir, "packages")
    val configDir: File get() = File(rootDir, "config")
    val logsDir: File get() = File(rootDir, "logs")
    val tempDir: File get() = File(rootDir, "temp")
    val downloadsDir: File get() = File(rootDir, "downloads")
    val manifestsDir: File get() = File(rootDir, "manifests")

    val manifestFile: File get() = File(manifestsDir, "runtime_manifest.json")
    val logFile: File get() = File(logsDir, "runtime.log")
    val bundleStampFile: File get() = File(manifestsDir, "bundle_stamp.txt")
    val pythonRootDir: File get() = File(packagesDir, "python")
    val pythonUsrDir: File get() = File(pythonRootDir, "usr")
    val pythonLibDir: File get() = File(pythonUsrDir, "lib")
    val pythonStdlibDir: File get() = File(pythonLibDir, "python3.12")
    val bundledCertFile: File get() = File(pythonUsrDir, "etc/tls/cert.pem")
    val ffmpegRootDir: File get() = File(libDir, "ffmpeg")
    val ffmpegLibDir: File get() = File(ffmpegRootDir, "usr/lib")
    val caCertFile: File get() = File(configDir, "cacert.pem")
    val bundledPythonZipFile: File get() = File(nativeLibraryDir, "libpython.zip.so")
    val bundledFfmpegZipFile: File get() = File(nativeLibraryDir, "libffmpeg.zip.so")
    val bundledQjsFile: File get() = File(nativeLibraryDir, "libqjs.so")
    val nativeLibraryDirPath: String
        get() = context.applicationInfo?.nativeLibraryDir.orEmpty()

    val nativeLibraryDir: File
        get() {
            val path = nativeLibraryDirPath
            return if (path.isNotBlank()) File(path) else File(rootDir, "lib_unavailable")
        }

    val allSubdirs: List<File>
        get() = listOf(binDir, libDir, packagesDir, configDir, logsDir, tempDir, downloadsDir, manifestsDir)

    fun ensureDirectories(): Boolean {
        return try {
            rootDir.mkdirs()
            allSubdirs.all { dir -> dir.exists() || dir.mkdirs() }
        } catch (_: Exception) {
            false
        }
    }

    fun packageFile(packageId: RuntimePackageId): File {
        return File(rootDir, packageId.localRelativePath)
    }

    fun bundledLibraryFile(packageId: RuntimePackageId): File {
        return File(nativeLibraryDir, packageId.bundledLibName)
    }

    fun computeStorageStats(): RuntimeStorageStats {
        ensureDirectories()
        return RuntimeStorageStats(
            binBytes = dirSizeBytes(binDir),
            libBytes = dirSizeBytes(libDir),
            packagesBytes = dirSizeBytes(packagesDir),
            configBytes = dirSizeBytes(configDir),
            logsBytes = dirSizeBytes(logsDir),
            tempBytes = dirSizeBytes(tempDir),
            downloadsBytes = dirSizeBytes(downloadsDir),
            manifestsBytes = dirSizeBytes(manifestsDir)
        )
    }

    fun availableInternalStorageBytes(): Long {
        return try {
            StatFs(context.filesDir.absolutePath).availableBytes
        } catch (_: Exception) {
            0L
        }
    }

    fun clearTempFiles(): Int {
        ensureDirectories()
        var deleted = 0
        tempDir.listFiles()?.forEach { f ->
            if (f.deleteRecursively()) deleted++
        }
        return deleted
    }

    fun saveManifest(records: List<RuntimePackageRecord>) {
        ensureDirectories()
        val arr = JSONArray()
        records.forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("id", rec.packageId.id)
                    put("status", rec.status.name)
                    put("installedVersion", rec.installedVersion ?: JSONObject.NULL)
                    put("latestKnownVersion", rec.latestKnownVersion ?: JSONObject.NULL)
                    put("sha256", rec.sha256 ?: JSONObject.NULL)
                    put("sha256Verified", rec.sha256Verified)
                    put("architecture", rec.architecture ?: JSONObject.NULL)
                    put("elfInterpreter", rec.elfInterpreter ?: JSONObject.NULL)
                    put("isAndroidBionicCompatible", rec.isAndroidBionicCompatible ?: JSONObject.NULL)
                    put("is16KbPageAligned", rec.is16KbPageAligned ?: JSONObject.NULL)
                    put("sizeBytes", rec.sizeBytes)
                    put("resolvedPath", rec.resolvedPath ?: JSONObject.NULL)
                    put("sourceUrl", rec.sourceUrl ?: JSONObject.NULL)
                    put("isBundledInApk", rec.isBundledInApk)
                    put("isExecutable", rec.isExecutable)
                    put("lastUpdatedMs", rec.lastUpdatedMs)
                    put("diagnosticMessage", rec.diagnosticMessage ?: JSONObject.NULL)
                }
            )
        }
        val root = JSONObject().apply {
            put("schemaVersion", 1)
            put("updatedAtMs", System.currentTimeMillis())
            put("packages", arr)
        }
        val tmp = File(tempDir, "runtime_manifest.json.tmp")
        tmp.writeText(root.toString(2))
        if (!tmp.renameTo(manifestFile)) {
            manifestFile.writeText(root.toString(2))
            tmp.delete()
        }
    }

    fun loadManifest(): Map<RuntimePackageId, RuntimePackageRecord> {
        if (!manifestFile.exists() || manifestFile.length() == 0L) return emptyMap()
        return try {
            val root = JSONObject(manifestFile.readText())
            val arr = root.optJSONArray("packages") ?: return emptyMap()
            buildMap {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = RuntimePackageId.fromId(obj.optString("id")) ?: continue
                    val status = runCatching {
                        RuntimePackageStatus.valueOf(obj.optString("status"))
                    }.getOrDefault(RuntimePackageStatus.MISSING)
                    put(
                        id,
                        RuntimePackageRecord(
                            packageId = id,
                            status = status,
                            installedVersion = obj.optNullableString("installedVersion"),
                            latestKnownVersion = obj.optNullableString("latestKnownVersion"),
                            sha256 = obj.optNullableString("sha256"),
                            sha256Verified = obj.optBoolean("sha256Verified", false),
                            architecture = obj.optNullableString("architecture"),
                            elfInterpreter = obj.optNullableString("elfInterpreter"),
                            isAndroidBionicCompatible = if (obj.has("isAndroidBionicCompatible") && !obj.isNull("isAndroidBionicCompatible")) obj.optBoolean("isAndroidBionicCompatible") else null,
                            is16KbPageAligned = if (obj.has("is16KbPageAligned") && !obj.isNull("is16KbPageAligned")) obj.optBoolean("is16KbPageAligned") else null,
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            resolvedPath = obj.optNullableString("resolvedPath"),
                            sourceUrl = obj.optNullableString("sourceUrl"),
                            isBundledInApk = obj.optBoolean("isBundledInApk", false),
                            isExecutable = obj.optBoolean("isExecutable", false),
                            lastUpdatedMs = obj.optLong("lastUpdatedMs", 0L),
                            diagnosticMessage = obj.optNullableString("diagnosticMessage")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    @Synchronized
    fun appendLog(level: String, tag: String, message: String) {
        ensureDirectories()
        val line = "${formatTimestamp(System.currentTimeMillis())}|$level|$tag|${message.replace('\n', ' ').take(800)}\n"
        runCatching {
            if (logFile.exists() && logFile.length() > MAX_LOG_BYTES) {
                val tail = logFile.readLines().takeLast(250).joinToString("\n", postfix = "\n")
                logFile.writeText(tail)
            }
            logFile.appendText(line)
        }
    }

    fun readRecentLogs(limit: Int = 80): List<RuntimeLogEntry> {
        if (!logFile.exists()) return emptyList()
        return runCatching {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            logFile.readLines()
                .filter { it.isNotBlank() }
                .takeLast(limit)
                .reversed()
                .mapNotNull { raw ->
                    val parts = raw.split("|", limit = 4)
                    if (parts.size < 4) return@mapNotNull null
                    val ts = runCatching { fmt.parse(parts[0])?.time }.getOrNull() ?: 0L
                    RuntimeLogEntry(
                        timestampMs = ts,
                        level = parts[1],
                        tag = parts[2],
                        message = parts[3]
                    )
                }
        }.getOrDefault(emptyList())
    }

    private fun dirSizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).takeIf { it.isNotBlank() }
    }

    companion object {
        private const val MAX_LOG_BYTES = 512L * 1024L

        private fun formatTimestamp(ms: Long): String {
            return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
        }
    }
}
