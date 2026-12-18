package com.mediax.downloader.ytdlp

data class ParsedDownloadProgress(
    val percent: Float,
    val totalSizeText: String?,
    val speedText: String?,
    val etaText: String?
)

object YtDlpProgressParser {

    private val downloadRegex = Regex(
        """\[download]\s+(\d+(?:\.\d+)?)%\s+of\s+~?\s*([^\s]+)(?:\s+at\s+([^\s]+))?(?:\s+ETA\s+([^\s]+))?"""
    )

    fun parseLine(line: String): ParsedDownloadProgress? {
        val match = downloadRegex.find(line) ?: return null
        val pct = match.groupValues[1].toFloatOrNull()?.coerceIn(0f, 100f) ?: return null
        val size = match.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() && it != "Unknown" }
        val speed = match.groupValues.getOrNull(3)?.takeIf { it.isNotBlank() && it != "Unknown" }
        val eta = match.groupValues.getOrNull(4)?.takeIf { it.isNotBlank() && it != "Unknown" }
        return ParsedDownloadProgress(
            percent = pct,
            totalSizeText = size,
            speedText = speed,
            etaText = eta
        )
    }

    fun isFfmpegMergeLine(line: String): Boolean {
        return line.contains("[Merger]", ignoreCase = true) ||
            line.contains("[ExtractAudio]", ignoreCase = true) ||
            line.contains("[VideoRemuxer]", ignoreCase = true) ||
            line.contains("Merging formats", ignoreCase = true)
    }
}
