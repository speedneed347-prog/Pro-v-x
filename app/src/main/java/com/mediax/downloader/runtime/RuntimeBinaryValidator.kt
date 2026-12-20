package com.mediax.downloader.runtime

import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

object RuntimeBinaryValidator {

    private const val STREAM_BUFFER_SIZE = 64 * 1024
    private const val PT_LOAD = 1
    private const val PT_DYNAMIC = 2
    private const val PT_INTERP = 3
    private const val DT_NULL = 0L
    private const val DT_NEEDED = 1L
    private const val DT_STRTAB = 5L
    private const val DT_STRSZ = 10L
    private const val DT_SONAME = 14L
    private const val DT_RPATH = 15L
    private const val DT_RUNPATH = 29L
    private const val ET_EXEC = 2
    private const val ET_DYN = 3
    private const val PAGE_SIZE_16KB = 16_384L

    val ANDROID_SYSTEM_LIBS: Set<String> = setOf(
        "libc.so",
        "libm.so",
        "libdl.so",
        "liblog.so",
        "libz.so",
        "libandroid.so",
        "libmediandk.so",
        "libcamera2ndk.so",
        "libOpenSLES.so",
        "libOpenMAXAL.so",
        "libaaudio.so",
        "libGLESv2.so",
        "libGLESv3.so",
        "libEGL.so",
        "libjnigraphics.so",
        "libvulkan.so",
        "libnativewindow.so",
        "libsync.so",
        "libneuralnetworks.so",
        "libicu.so",
        "libstdc++.so"
    )

    fun isSystemLibrary(name: String): Boolean = name in ANDROID_SYSTEM_LIBS

    fun findMissingDependencies(neededLibraries: List<String>, searchDirs: List<File>): List<String> {
        if (neededLibraries.isEmpty()) return emptyList()
        return neededLibraries.filter { libName ->
            if (isSystemLibrary(libName)) {
                false
            } else {
                searchDirs.none { dir ->
                    if (!dir.exists() || !dir.isDirectory) false
                    else {
                        val candidate = File(dir, libName)
                        candidate.exists() && candidate.length() > 0L && candidate.canRead()
                    }
                }
            }
        }
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(STREAM_BUFFER_SIZE)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifySha256(file: File, expectedHex: String): Boolean {
        val cleanExpected = expectedHex.trim().lowercase()
        if (cleanExpected.length != 64 || !cleanExpected.all { it in '0'..'9' || it in 'a'..'f' }) {
            return false
        }
        val actual = computeSha256(file).lowercase()
        return MessageDigest.isEqual(actual.toByteArray(), cleanExpected.toByteArray())
    }

    /**
     * Parses upstream SHA2-256SUMS (format: `<64-hex>  <filename>` or `<64-hex> *<filename>`).
     */
    fun parseOfficialSha256Sums(sumsText: String, targetFileName: String): String? {
        val regex = Regex("""^([0-9a-fA-F]{64})\s+\*?(\S+)\s*$""")
        for (line in sumsText.lineSequence()) {
            val match = regex.matchEntire(line.trim()) ?: continue
            val hash = match.groupValues[1].lowercase()
            val name = match.groupValues[2].substringAfterLast('/')
            if (name == targetFileName) {
                return hash
            }
        }
        return null
    }

    /**
     * Inspects a file's actual header bytes and ELF program headers (PT_INTERP, PT_LOAD,
     * PT_DYNAMIC) to determine binary format, ABI, PIE status, Android Bionic vs Linux glibc
     * compatibility, DT_NEEDED/DT_SONAME/DT_RUNPATH, and Android 15 16KB page-alignment
     * without executing the file or calling System.loadLibrary().
     */
    fun inspectBinary(file: File, computeHash: Boolean = true): BinaryInspectionResult {
        if (!file.exists() || !file.isFile) {
            return BinaryInspectionResult(
                format = BinaryFormat.UNKNOWN,
                architecture = null,
                detail = "File does not exist"
            )
        }
        val size = file.length()
        val header = ByteArray(64)
        val readCount = runCatching {
            FileInputStream(file).use { it.read(header) }
        }.getOrDefault(0)

        val sha = if (computeHash && size > 0L) runCatching { computeSha256(file) }.getOrNull() else null

        if (readCount >= 20 &&
            header[0] == 0x7F.toByte() &&
            header[1] == 'E'.code.toByte() &&
            header[2] == 'L'.code.toByte() &&
            header[3] == 'F'.code.toByte()
        ) {
            val elfClass = header[4].toInt() and 0xFF
            val is64Bit = elfClass == 2
            val isLittleEndian = (header[5].toInt() and 0xFF) == 1
            val eType = readU16(header, 16, isLittleEndian)
            val machine = readU16(header, 18, isLittleEndian)
            val arch = when (machine) {
                183 -> "arm64-v8a"
                40 -> "armeabi-v7a"
                62 -> "x86_64"
                3 -> "x86"
                else -> "elf-machine-$machine"
            }
            val elfTypeLabel = when (eType) {
                ET_DYN -> "ET_DYN (PIE/Shared)"
                ET_EXEC -> "ET_EXEC (Non-PIE)"
                else -> "ELF type $eType"
            }
            val isPieOrShared = eType == ET_DYN

            var interp: String? = null
            var minLoadAlign: Long? = null
            val neededLibs = mutableListOf<String>()
            var soname: String? = null
            var runpath: String? = null

            if ((is64Bit && readCount >= 56) || (!is64Bit && readCount >= 44)) {
                runCatching {
                    RandomAccessFile(file, "r").use { raf ->
                        val phOff = if (is64Bit) readU64(header, 32, isLittleEndian) else readU32(header, 28, isLittleEndian)
                        val phEntSize = if (is64Bit) readU16(header, 54, isLittleEndian) else readU16(header, 42, isLittleEndian)
                        val phNum = if (is64Bit) readU16(header, 56, isLittleEndian) else readU16(header, 44, isLittleEndian)

                        data class LoadSegment(val offset: Long, val vaddr: Long, val fileSize: Long)
                        val loadSegments = mutableListOf<LoadSegment>()
                        var dynOff = 0L
                        var dynSize = 0L

                        if (phOff > 0L && phEntSize >= 32 && phNum in 1..64 && phOff + phEntSize.toLong() * phNum <= size) {
                            val phBuf = ByteArray(phEntSize)
                            for (i in 0 until phNum) {
                                raf.seek(phOff + i.toLong() * phEntSize)
                                val got = raf.read(phBuf)
                                if (got < 32) break
                                val pType = readU32(phBuf, 0, isLittleEndian).toInt()
                                val pOffset = if (is64Bit) readU64(phBuf, 8, isLittleEndian) else readU32(phBuf, 4, isLittleEndian)
                                val pVaddr = if (is64Bit) readU64(phBuf, 16, isLittleEndian) else readU32(phBuf, 8, isLittleEndian)
                                val pFileSz = if (is64Bit) readU64(phBuf, 32, isLittleEndian) else readU32(phBuf, 16, isLittleEndian)

                                when (pType) {
                                    PT_INTERP -> {
                                        if (pOffset >= 0 && pFileSz in 1..256 && pOffset + pFileSz <= size) {
                                            val iBuf = ByteArray(pFileSz.toInt())
                                            raf.seek(pOffset)
                                            val iRead = raf.read(iBuf)
                                            if (iRead > 0) {
                                                interp = String(iBuf, 0, iRead, Charsets.US_ASCII)
                                                    .substringBefore('\u0000')
                                                    .trim()
                                            }
                                        }
                                    }
                                    PT_LOAD -> {
                                        if (pFileSz > 0L) {
                                            loadSegments.add(LoadSegment(pOffset, pVaddr, pFileSz))
                                        }
                                        if ((is64Bit && got >= 56) || (!is64Bit && got >= 32)) {
                                            val pAlign = if (is64Bit) readU64(phBuf, 48, isLittleEndian) else readU32(phBuf, 28, isLittleEndian)
                                            if (pAlign > 0L) {
                                                minLoadAlign = if (minLoadAlign == null) pAlign else minOf(minLoadAlign!!, pAlign)
                                            }
                                        }
                                    }
                                    PT_DYNAMIC -> {
                                        if (pOffset >= 0L && pFileSz > 0L && pOffset + pFileSz <= size) {
                                            dynOff = pOffset
                                            dynSize = pFileSz
                                        }
                                    }
                                }
                            }
                        }

                        if (dynOff > 0L && dynSize in 8..1_048_576 && loadSegments.isNotEmpty()) {
                            val dynBuf = ByteArray(dynSize.toInt())
                            raf.seek(dynOff)
                            raf.readFully(dynBuf)
                            val entSize = if (is64Bit) 16 else 8
                            val entries = mutableListOf<Pair<Long, Long>>()
                            var strTabVa = 0L
                            var strTabSz = 0L
                            var pos = 0
                            while (pos + entSize <= dynBuf.size) {
                                val tag = if (is64Bit) readU64(dynBuf, pos, isLittleEndian) else readU32(dynBuf, pos, isLittleEndian)
                                val value = if (is64Bit) readU64(dynBuf, pos + 8, isLittleEndian) else readU32(dynBuf, pos + 4, isLittleEndian)
                                if (tag == DT_NULL) break
                                entries.add(tag to value)
                                if (tag == DT_STRTAB) strTabVa = value
                                else if (tag == DT_STRSZ) strTabSz = value
                                pos += entSize
                            }
                            val strSeg = loadSegments.firstOrNull { strTabVa >= it.vaddr && strTabVa < it.vaddr + it.fileSize }
                            if (strTabVa > 0L && strSeg != null) {
                                val strOff = strSeg.offset + (strTabVa - strSeg.vaddr)
                                val maxAvail = (strSeg.fileSize - (strTabVa - strSeg.vaddr)).coerceAtLeast(0L)
                                val readLen = (if (strTabSz in 1..maxAvail) strTabSz else maxAvail).coerceAtMost(262_144L).toInt()
                                if (readLen > 0 && strOff + readLen <= size) {
                                    val strBytes = ByteArray(readLen)
                                    raf.seek(strOff)
                                    raf.readFully(strBytes)
                                    fun dynStr(offset: Long): String? {
                                        if (offset < 0L || offset >= strBytes.size) return null
                                        val start = offset.toInt()
                                        var end = start
                                        while (end < strBytes.size && strBytes[end] != 0.toByte()) end++
                                        return String(strBytes, start, end - start, Charsets.UTF_8)
                                    }
                                    var rpathVal: String? = null
                                    for ((tag, value) in entries) {
                                        when (tag) {
                                            DT_NEEDED -> dynStr(value)?.takeIf { it.isNotBlank() }?.let { neededLibs.add(it) }
                                            DT_SONAME -> soname = dynStr(value)?.takeIf { it.isNotBlank() }
                                            DT_RUNPATH -> runpath = dynStr(value)?.takeIf { it.isNotBlank() }
                                            DT_RPATH -> rpathVal = dynStr(value)?.takeIf { it.isNotBlank() }
                                        }
                                    }
                                    if (runpath == null && rpathVal != null) runpath = rpathVal
                                }
                            }
                        }
                    }
                }
            }

            val isAndroidBionic = when {
                interp == null && (isPieOrShared || eType == ET_EXEC) && ((is64Bit && readCount >= 56) || (!is64Bit && readCount >= 44)) ->
                    true // Static ELF without glibc interpreter
                interp?.startsWith("/system/bin/linker") == true -> true
                interp?.contains("ld-linux", ignoreCase = true) == true -> false
                interp?.contains("ld-musl", ignoreCase = true) == true -> false
                interp != null -> false
                else -> null
            }

            val is16KbAligned = minLoadAlign?.let { it >= PAGE_SIZE_16KB }
            val nonSystemDeps = neededLibs.filterNot(::isSystemLibrary)
            val isSelfContained = nonSystemDeps.isEmpty()

            val detail = buildString {
                append("ELF ${if (is64Bit) "64-bit" else "32-bit"} ($arch, $elfTypeLabel)")
                if (interp != null) {
                    append(", interp=$interp")
                } else if (isAndroidBionic == true) {
                    append(", static ELF")
                }
                when (isAndroidBionic) {
                    true -> append(" [Android compatible]")
                    false -> append(" [INCOMPATIBLE: non-Bionic libc]")
                    null -> Unit
                }
                if (is16KbAligned == false) {
                    append(" [4KB align]")
                } else if (is16KbAligned == true) {
                    append(" [16KB aligned]")
                }
                if (neededLibs.isNotEmpty()) {
                    if (isSelfContained) {
                        append(" [system libs only]")
                    } else {
                        append(" [needs: ${nonSystemDeps.joinToString(", ")}]")
                    }
                }
            }

            return BinaryInspectionResult(
                format = BinaryFormat.ELF,
                architecture = arch,
                is64Bit = is64Bit,
                elfType = elfTypeLabel,
                elfInterpreter = interp,
                isPieOrShared = isPieOrShared,
                isAndroidBionicCompatible = isAndroidBionic,
                is16KbPageAligned = is16KbAligned,
                isReadable = file.canRead(),
                isExecutableFlagSet = file.canExecute(),
                sizeBytes = size,
                sha256 = sha,
                neededLibraries = neededLibs,
                soname = soname,
                runpath = runpath,
                isSelfContainedSystemOnly = isSelfContained,
                detail = detail
            )
        }

        // Official yt-dlp zipapp starts with a python shebang followed by a PK zip header.
        val headerText = String(header, 0, readCount.coerceAtLeast(0), Charsets.ISO_8859_1)
        val hasPkHeader = (readCount >= 4 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()) ||
            containsZipMagic(file)
        if (headerText.startsWith("#!") && hasPkHeader) {
            return BinaryInspectionResult(
                format = BinaryFormat.ZIPAPP,
                architecture = "noarch (python)",
                is64Bit = true,
                isReadable = file.canRead(),
                isExecutableFlagSet = file.canExecute(),
                sizeBytes = size,
                sha256 = sha,
                detail = "Python zipapp archive (executed via bundled Python 3 interpreter)"
            )
        }
        if (hasPkHeader && readCount >= 2 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()) {
            return BinaryInspectionResult(
                format = BinaryFormat.ZIPAPP,
                architecture = "noarch (zip)",
                is64Bit = true,
                isReadable = file.canRead(),
                isExecutableFlagSet = file.canExecute(),
                sizeBytes = size,
                sha256 = sha,
                detail = "ZIP/Python archive"
            )
        }
        if (headerText.startsWith("#!")) {
            return BinaryInspectionResult(
                format = BinaryFormat.SCRIPT,
                architecture = "noarch (script)",
                is64Bit = true,
                isReadable = file.canRead(),
                isExecutableFlagSet = file.canExecute(),
                sizeBytes = size,
                sha256 = sha,
                detail = "Executable script"
            )
        }

        return BinaryInspectionResult(
            format = BinaryFormat.UNKNOWN,
            architecture = null,
            isReadable = file.canRead(),
            isExecutableFlagSet = file.canExecute(),
            sizeBytes = size,
            sha256 = sha,
            detail = "Unknown binary format"
        )
    }

    fun isAbiCompatible(binaryArch: String?, deviceAbis: List<String>): Boolean {
        if (binaryArch.isNullOrBlank()) return false
        if (binaryArch.startsWith("noarch")) return true
        return deviceAbis.any { it.equals(binaryArch, ignoreCase = true) }
    }

    private fun readU16(buf: ByteArray, offset: Int, littleEndian: Boolean): Int {
        if (offset + 1 >= buf.size) return 0
        val b0 = buf[offset].toInt() and 0xFF
        val b1 = buf[offset + 1].toInt() and 0xFF
        return if (littleEndian) b0 or (b1 shl 8) else (b0 shl 8) or b1
    }

    private fun readU32(buf: ByteArray, offset: Int, littleEndian: Boolean): Long {
        if (offset + 3 >= buf.size) return 0L
        val b0 = buf[offset].toLong() and 0xFF
        val b1 = buf[offset + 1].toLong() and 0xFF
        val b2 = buf[offset + 2].toLong() and 0xFF
        val b3 = buf[offset + 3].toLong() and 0xFF
        return if (littleEndian) {
            b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        } else {
            (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }
    }

    private fun readU64(buf: ByteArray, offset: Int, littleEndian: Boolean): Long {
        if (offset + 7 >= buf.size) return 0L
        val lo = readU32(buf, offset, littleEndian)
        val hi = readU32(buf, offset + 4, littleEndian)
        return if (littleEndian) lo or (hi shl 32) else (lo shl 32) or hi
    }

    private fun containsZipMagic(file: File): Boolean {
        return runCatching {
            val probe = ByteArray(256)
            val count = FileInputStream(file).use { it.read(probe) }
            for (i in 0 until (count - 3)) {
                if (probe[i] == 'P'.code.toByte() &&
                    probe[i + 1] == 'K'.code.toByte() &&
                    probe[i + 2] == 3.toByte() &&
                    probe[i + 3] == 4.toByte()
                ) {
                    return@runCatching true
                }
            }
            false
        }.getOrDefault(false)
    }
}
