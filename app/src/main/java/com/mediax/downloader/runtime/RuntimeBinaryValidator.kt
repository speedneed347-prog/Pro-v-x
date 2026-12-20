package com.mediax.downloader.runtime

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

object RuntimeBinaryValidator {

    private const val STREAM_BUFFER_SIZE = 64 * 1024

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
     * Inspects a file's actual header bytes to determine format (ELF, Python zipapp, script)
     * and ELF machine architecture without executing the file.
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
        val header = ByteArray(24)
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
            val isLittleEndian = (header[5].toInt() and 0xFF) == 1
            val machine = if (isLittleEndian) {
                (header[18].toInt() and 0xFF) or ((header[19].toInt() and 0xFF) shl 8)
            } else {
                ((header[18].toInt() and 0xFF) shl 8) or (header[19].toInt() and 0xFF)
            }
            val arch = when (machine) {
                183 -> "arm64-v8a"
                40 -> "armeabi-v7a"
                62 -> "x86_64"
                3 -> "x86"
                else -> "elf-machine-$machine"
            }
            return BinaryInspectionResult(
                format = BinaryFormat.ELF,
                architecture = arch,
                is64Bit = elfClass == 2,
                isReadable = file.canRead(),
                isExecutableFlagSet = file.canExecute(),
                sizeBytes = size,
                sha256 = sha,
                detail = "ELF ${if (elfClass == 2) "64-bit" else "32-bit"} ($arch)"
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
                detail = "Python zipapp archive (requires Python 3 interpreter)"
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
