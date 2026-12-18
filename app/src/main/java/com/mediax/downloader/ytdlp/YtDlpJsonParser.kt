package com.mediax.downloader.ytdlp

import com.mediax.downloader.domain.DiscoveredMediaItem
import com.mediax.downloader.domain.ExtractionResult
import com.mediax.downloader.domain.MediaFormatOption
import com.mediax.downloader.domain.MediaXError
import com.mediax.downloader.domain.MediaXErrorType
import com.mediax.downloader.domain.OutputContainer
import com.mediax.downloader.domain.ResolutionOption
import com.mediax.downloader.domain.StreamMode
import com.mediax.downloader.domain.VideoDownloadConfig
import org.json.JSONArray
import org.json.JSONObject

object YtDlpJsonParser {

    fun parseMetadata(
        sourceUrl: String,
        jsonText: String,
        requireIdentifiedMediaUrl: Boolean = false
    ): ExtractionResult {
        if (jsonText.isBlank()) {
            return ExtractionResult.Failure(
                sourceUrl = sourceUrl,
                error = MediaXError(MediaXErrorType.VIDEO_NOT_FOUND)
            )
        }
        return try {
            val root = JSONObject(jsonText.trim())
            val rootType = root.optString("_type", "video")
            val isPlaylist = rootType == "playlist" || rootType == "multi_video" || root.has("entries")

            val items = mutableListOf<DiscoveredMediaItem>()
            val seenIds = mutableSetOf<String>()
            if (isPlaylist && root.has("entries")) {
                val entries = root.optJSONArray("entries") ?: JSONArray()
                for (i in 0 until entries.length()) {
                    val entryObj = entries.optJSONObject(i) ?: continue
                    parseEntry(entryObj, index = i, fallbackUrl = sourceUrl, requireIdentifiedMediaUrl = requireIdentifiedMediaUrl)?.let { parsed ->
                        val uniqueId = if (seenIds.add(parsed.entryId)) parsed.entryId else "${parsed.entryId}_$i"
                        items.add(if (uniqueId == parsed.entryId) parsed else parsed.copy(entryId = uniqueId))
                    }
                }
            } else {
                parseEntry(root, index = 0, fallbackUrl = sourceUrl, requireIdentifiedMediaUrl = requireIdentifiedMediaUrl)?.let { items.add(it) }
            }

            if (items.isEmpty()) {
                ExtractionResult.Failure(
                    sourceUrl = sourceUrl,
                    error = MediaXError(
                        MediaXErrorType.VIDEO_NOT_FOUND,
                        "No downloadable media URL was identified in yt-dlp output."
                    ),
                    rawStdout = jsonText
                )
            } else {
                ExtractionResult.Success(
                    sourceUrl = sourceUrl,
                    collectionTitle = root.optString("title").takeIf { it.isNotBlank() },
                    isPlaylist = isPlaylist && items.size > 1,
                    items = items,
                    rawStdout = jsonText
                )
            }
        } catch (e: Exception) {
            ExtractionResult.Failure(
                sourceUrl = sourceUrl,
                error = MediaXError(
                    MediaXErrorType.YTDLP_EXECUTION_FAILURE,
                    message = "Failed to parse yt-dlp JSON metadata.",
                    technicalDetails = e.message
                ),
                rawStdout = jsonText
            )
        }
    }

    private fun parseEntry(
        obj: JSONObject,
        index: Int,
        fallbackUrl: String,
        requireIdentifiedMediaUrl: Boolean
    ): DiscoveredMediaItem? {
        val id = obj.optString("id").ifBlank { "entry_$index" }
        val title = obj.optString("title").ifBlank { "Media Item ${index + 1}" }
        val webpageUrl = obj.optString("webpage_url")
            .ifBlank { obj.optString("original_url") }
            .ifBlank { obj.optString("url") }
            .ifBlank { fallbackUrl }
        val extractor = obj.optString("extractor_key")
            .ifBlank { obj.optString("extractor") }
            .ifBlank { "yt-dlp" }
        val duration = if (obj.has("duration") && !obj.isNull("duration")) {
            obj.optDouble("duration").toLong().takeIf { it > 0 }
        } else null
        val thumbnailUrl = obj.optString("thumbnail").takeIf { it.isNotBlank() }
            ?: extractBestThumbnail(obj.optJSONArray("thumbnails"))
        val uploader = obj.optString("uploader").takeIf { it.isNotBlank() }
        val isLive = obj.optBoolean("is_live", false)

        val parsedFormats = parseFormats(obj.optJSONArray("formats"), obj, requireIdentifiedMediaUrl)
        val videoFormats = parsedFormats.filter { it.hasVideo }
        val audioFormats = parsedFormats.filter { it.hasAudio }

        if (videoFormats.isEmpty() && audioFormats.isEmpty()) {
            return null
        }

        val availableResolutions = buildAvailableResolutions(videoFormats)
        val protocols = parsedFormats.mapNotNull { it.protocol?.lowercase() }.distinct()
        val protocolSummary = when {
            protocols.any { it.contains("m3u8") } -> "HLS"
            protocols.any { it.contains("dash") || it.contains("mpd") } -> "DASH"
            else -> "Direct"
        }

        return DiscoveredMediaItem(
            entryId = id,
            indexInPlaylist = index,
            title = title,
            webpageUrl = webpageUrl,
            extractor = extractor,
            durationSeconds = duration,
            thumbnailUrl = thumbnailUrl,
            uploader = uploader,
            isLive = isLive,
            formats = parsedFormats,
            availableResolutions = availableResolutions,
            hasAudioStreams = audioFormats.isNotEmpty(),
            hasVideoStreams = videoFormats.isNotEmpty(),
            streamProtocolSummary = protocolSummary
        )
    }

    private fun isPlayableMediaUrl(candidate: String?): Boolean {
        val u = candidate?.trim() ?: return false
        if (!UrlValidator.isValidHttpUrl(u)) return false
        val pathLower = u.substringBefore('?').substringBefore('#').lowercase()
        val nonMediaExtensions = setOf(
            ".html", ".htm", ".php", ".asp", ".aspx", ".jsp",
            ".jpg", ".jpeg", ".png", ".webp", ".gif", ".svg", ".css", ".js", ".mhtml"
        )
        return nonMediaExtensions.none { pathLower.endsWith(it) }
    }

    private fun formatHasMediaUrl(f: JSONObject, parent: JSONObject): Boolean {
        val direct = f.optString("_mediax_direct_url").takeIf { it.isNotBlank() }
        val fUrl = f.optString("url").takeIf { it.isNotBlank() }
        val manifest = f.optString("manifest_url").takeIf { it.isNotBlank() }
        val fragBase = f.optString("fragment_base_url").takeIf { it.isNotBlank() }
        val frags = f.optJSONArray("fragments")
        val hasValidFrag = frags != null && frags.length() > 0 && (
            UrlValidator.isValidHttpUrl(frags.optJSONObject(0)?.optString("url").orEmpty()) ||
                isPlayableMediaUrl(fragBase)
            )
        return isPlayableMediaUrl(direct) ||
            isPlayableMediaUrl(fUrl) ||
            isPlayableMediaUrl(manifest) ||
            hasValidFrag ||
            isPlayableMediaUrl(parent.optString("url").takeIf { it.isNotBlank() }) ||
            isPlayableMediaUrl(parent.optString("manifest_url").takeIf { it.isNotBlank() })
    }

    private fun parseFormats(
        arr: JSONArray?,
        parent: JSONObject,
        requireIdentifiedMediaUrl: Boolean
    ): List<MediaFormatOption> {
        val list = mutableListOf<MediaFormatOption>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                val ext = f.optString("ext", "").lowercase()
                val vcodec = f.optString("vcodec").takeIf { it.isNotBlank() }
                val acodec = f.optString("acodec").takeIf { it.isNotBlank() }
                // Reject storyboards / mhtml / image-only pseudo-formats
                if (ext == "mhtml" || ext == "jpg" || ext == "jpeg" || ext == "png" || ext == "webp") {
                    continue
                }
                if (vcodec == "none" && acodec == "none") {
                    continue
                }
                if (requireIdentifiedMediaUrl && !formatHasMediaUrl(f, parent)) {
                    continue
                }
                val height = if (f.has("height") && !f.isNull("height")) f.optInt("height").takeIf { it > 0 } else null
                val width = if (f.has("width") && !f.isNull("width")) f.optInt("width").takeIf { it > 0 } else null
                val fps = if (f.has("fps") && !f.isNull("fps")) f.optDouble("fps").takeIf { !it.isNaN() && it > 0 } else null
                val tbr = if (f.has("tbr") && !f.isNull("tbr")) f.optDouble("tbr").takeIf { !it.isNaN() && it > 0 } else null
                val abr = if (f.has("abr") && !f.isNull("abr")) f.optDouble("abr").takeIf { !it.isNaN() && it > 0 } else null
                val size = when {
                    f.has("filesize") && !f.isNull("filesize") -> f.optLong("filesize").takeIf { it > 0 }
                    f.has("filesize_approx") && !f.isNull("filesize_approx") -> f.optLong("filesize_approx").takeIf { it > 0 }
                    else -> null
                }
                val directUrl = f.optString("_mediax_direct_url").takeIf { it.isNotBlank() }
                val formatId = f.optString("format_id").ifBlank { continue }
                list.add(
                    MediaFormatOption(
                        formatId = formatId,
                        ext = ext.ifBlank { "mp4" },
                        width = width,
                        height = height,
                        fps = fps,
                        vcodec = vcodec,
                        acodec = acodec,
                        tbrKbps = tbr,
                        abrKbps = abr,
                        fileSizeBytes = size,
                        formatNote = f.optString("format_note").takeIf { it.isNotBlank() },
                        protocol = f.optString("protocol").takeIf { it.isNotBlank() },
                        directStreamUrl = directUrl
                    )
                )
            }
        }
        // Fallback when single direct media URL metadata has top-level format fields without formats array
        val parentMediaUrl = parent.optString("url").takeIf { it.isNotBlank() }
            ?: parent.optString("manifest_url").takeIf { it.isNotBlank() }
        if (list.isEmpty() && isPlayableMediaUrl(parentMediaUrl)) {
            val ext = parent.optString("ext", "").lowercase()
            if (ext !in setOf("html", "htm", "jpg", "jpeg", "png", "webp", "gif")) {
                val height = if (parent.has("height") && !parent.isNull("height")) parent.optInt("height").takeIf { it > 0 } else null
                val width = if (parent.has("width") && !parent.isNull("width")) parent.optInt("width").takeIf { it > 0 } else null
                val vcodec = parent.optString("vcodec").takeIf { it.isNotBlank() } ?: if (height != null || ext in setOf("mp4", "mkv", "webm", "m3u8")) "unknown" else null
                val acodec = parent.optString("acodec").takeIf { it.isNotBlank() } ?: if (ext in setOf("mp3", "m4a", "opus", "ogg", "mp4", "mkv", "webm")) "unknown" else null
                if (vcodec != null || acodec != null) {
                    list.add(
                        MediaFormatOption(
                            formatId = parent.optString("format_id").ifBlank { "best" },
                            ext = ext.ifBlank { "mp4" },
                            width = width,
                            height = height,
                            vcodec = vcodec,
                            acodec = acodec,
                            protocol = parent.optString("protocol").takeIf { it.isNotBlank() },
                            directStreamUrl = parentMediaUrl
                        )
                    )
                }
            }
        }
        return list.sortedWith(
            compareByDescending<MediaFormatOption> { it.height ?: 0 }
                .thenByDescending { it.tbrKbps ?: it.abrKbps ?: 0.0 }
        )
    }

    private fun buildAvailableResolutions(videoFormats: List<MediaFormatOption>): List<ResolutionOption> {
        if (videoFormats.isEmpty()) return emptyList()
        val matched = videoFormats
            .mapNotNull { ResolutionOption.fromHeight(it.height) }
            .distinct()
            .sortedBy { it.targetHeight ?: Int.MAX_VALUE }
        return matched + ResolutionOption.BEST_AVAILABLE
    }

    private fun extractBestThumbnail(arr: JSONArray?): String? {
        if (arr == null || arr.length() == 0) return null
        return (0 until arr.length())
            .mapNotNull { arr.optJSONObject(it) }
            .maxByOrNull { it.optInt("width", 0) * it.optInt("height", 0) }
            ?.optString("url")
            ?.takeIf { it.isNotBlank() }
    }

    /**
     * Resolves (targetDownloadUrl, ytDlpFormatSelector, outputContainerExt).
     * For multi-<source> HTML <video> entries where each resolution points to a distinct stream URL,
     * targets the exact chosen directStreamUrl with yt-dlp's best selector for that stream.
     */
    fun resolveDownloadSpec(
        item: DiscoveredMediaItem,
        config: VideoDownloadConfig
    ): Result<Triple<String, String, String>> {
        if (!config.customFormatId.isNullOrBlank()) {
            val chosen = item.formats.firstOrNull { it.formatId == config.customFormatId }
                ?: return Result.failure(IllegalArgumentException("Selected custom format '${config.customFormatId}' was not found."))
            if (!chosen.directStreamUrl.isNullOrBlank()) {
                val sel = if (config.streamMode == StreamMode.AUDIO_ONLY) "bestaudio/best" else "bestvideo+bestaudio/best"
                return Result.success(Triple(chosen.directStreamUrl, sel, config.container.extension))
            }
            val selector = if (config.streamMode == StreamMode.VIDEO_AUDIO && chosen.hasVideo && !chosen.hasAudio) {
                "${chosen.formatId}+bestaudio/best[format_id=${chosen.formatId}]"
            } else {
                chosen.formatId
            }
            return Result.success(Triple(item.webpageUrl, selector, config.container.extension))
        }

        if (config.streamMode == StreamMode.AUDIO_ONLY) {
            if (!item.hasAudioStreams) {
                return Result.failure(IllegalStateException("No audio streams are available for this media item."))
            }
            val audioExt = if (config.container.isAudioOnly) config.container.extension else OutputContainer.M4A.extension
            val directAudioSource = item.formats.firstOrNull { !it.directStreamUrl.isNullOrBlank() && it.hasAudio }?.directStreamUrl
            return Result.success(Triple(directAudioSource ?: item.webpageUrl, "bestaudio/best", audioExt))
        }

        val targetRes = config.selectedResolution
        if (targetRes != ResolutionOption.BEST_AVAILABLE) {
            if (targetRes !in item.availableResolutions) {
                val availableText = item.availableResolutions.joinToString(", ") { it.label }
                return Result.failure(
                    IllegalArgumentException(
                        "Resolution ${targetRes.label} is unavailable for this video. Available: $availableText"
                    )
                )
            }
            val targetH = targetRes.targetHeight!!
            val matchingFormat = item.formats
                .filter { it.hasVideo && ResolutionOption.fromHeight(it.height) == targetRes }
                .sortedWith(
                    compareByDescending<MediaFormatOption> { it.ext == config.container.extension }
                        .thenByDescending { it.fps ?: 0.0 }
                        .thenByDescending { it.tbrKbps ?: 0.0 }
                )
                .firstOrNull()
                ?: return Result.failure(
                    IllegalArgumentException("Exact ${targetRes.label} format not found (height=$targetH).")
                )

            if (!matchingFormat.directStreamUrl.isNullOrBlank()) {
                val directSel = when (config.streamMode) {
                    StreamMode.VIDEO_ONLY -> "bestvideo/best"
                    StreamMode.VIDEO_AUDIO -> "bestvideo+bestaudio/best"
                    StreamMode.AUDIO_ONLY -> "bestaudio/best"
                }
                return Result.success(Triple(matchingFormat.directStreamUrl, directSel, config.container.extension))
            }

            val selector = when (config.streamMode) {
                StreamMode.VIDEO_ONLY -> matchingFormat.formatId
                StreamMode.VIDEO_AUDIO -> {
                    if (matchingFormat.hasAudio) {
                        matchingFormat.formatId
                    } else if (item.hasAudioStreams) {
                        "${matchingFormat.formatId}+bestaudio"
                    } else {
                        matchingFormat.formatId
                    }
                }
                StreamMode.AUDIO_ONLY -> "bestaudio"
            }
            return Result.success(Triple(item.webpageUrl, selector, config.container.extension))
        }

        // Best Available
        val bestDirect = item.formats
            .filter { it.hasVideo && !it.directStreamUrl.isNullOrBlank() }
            .maxByOrNull { it.height ?: 0 }
            ?.directStreamUrl
        val bestSelector = when (config.streamMode) {
            StreamMode.VIDEO_AUDIO -> "bestvideo+bestaudio/best"
            StreamMode.VIDEO_ONLY -> "bestvideo/best"
            StreamMode.AUDIO_ONLY -> "bestaudio/best"
        }
        return Result.success(Triple(bestDirect ?: item.webpageUrl, bestSelector, config.container.extension))
    }

    /**
     * Builds an exact yt-dlp -f format selector without silently downgrading requested resolutions.
     * Returns failure if the requested resolution does not exist in available formats.
     */
    fun buildFormatSelector(
        item: DiscoveredMediaItem,
        config: VideoDownloadConfig
    ): Result<Pair<String, String>> {
        return resolveDownloadSpec(item, config).map { (_, selector, ext) -> selector to ext }
    }

    fun classifyYtDlpFailure(
        stderr: String,
        probeCategory: WebpageProbeCategory? = null
    ): MediaXError {
        val lower = stderr.lowercase()
        val firstErrorLine = stderr.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.startsWith("ERROR:", ignoreCase = true) }
            ?: stderr.lineSequence()
                .map { it.trim() }
                .lastOrNull { it.isNotBlank() && !it.startsWith("[debug]") && !it.startsWith("MEDIAX_ERROR_CODE=") }

        return when {
            lower.contains("mediax_error_code=invalid_url") ->
                MediaXError(MediaXErrorType.INVALID_URL, technicalDetails = stderr)

            lower.contains("drm") || lower.contains("widevine") || lower.contains("playready") ||
                lower.contains("fairplay") || lower.contains("mediax_error_code=drm_protected") ->
                MediaXError(MediaXErrorType.DRM_PROTECTED_MEDIA, technicalDetails = stderr)

            lower.contains("sign in") || lower.contains("login") || lower.contains("cookies") ||
                lower.contains("http error 401") || lower.contains("http error 403") || lower.contains("private video") ||
                lower.contains("mediax_error_code=auth_required") || probeCategory == WebpageProbeCategory.AUTH_OR_FORBIDDEN ->
                MediaXError(MediaXErrorType.AUTHENTICATION_REQUIRED, technicalDetails = stderr)

            lower.contains("http error 404") || lower.contains("video unavailable") || lower.contains("not available") ||
                probeCategory == WebpageProbeCategory.NOT_FOUND ->
                MediaXError(MediaXErrorType.VIDEO_NOT_FOUND, technicalDetails = stderr)

            probeCategory == WebpageProbeCategory.DIRECT_IMAGE_URL || probeCategory == WebpageProbeCategory.IMAGE_ONLY ->
                MediaXError(MediaXErrorType.IMAGE_ONLY_WEBPAGE, technicalDetails = stderr)

            lower.contains("mediax_error_code=unsupported_website") ||
                lower.contains("unsupported url") ||
                lower.contains("no video formats found") ||
                lower.contains("no video could be found") ||
                lower.contains("unable to extract") ||
                lower.contains("no extractor") ||
                lower.contains("site is not supported") ||
                probeCategory == WebpageProbeCategory.HTML_NO_VIDEO ->
                MediaXError(
                    MediaXErrorType.UNSUPPORTED_WEBSITE,
                    message = "This website is not supported by yt-dlp or contains no extractable video/embed streams.",
                    technicalDetails = stderr
                )

            lower.contains("unable to resolve") || lower.contains("timed out") || lower.contains("network") ||
                lower.contains("connection") || lower.contains("name or service not known") ||
                probeCategory == WebpageProbeCategory.NETWORK_ERROR ->
                MediaXError(MediaXErrorType.NETWORK_FAILURE, technicalDetails = stderr)

            else ->
                MediaXError(
                    MediaXErrorType.YTDLP_EXECUTION_FAILURE,
                    message = firstErrorLine ?: MediaXErrorType.YTDLP_EXECUTION_FAILURE.defaultMessage,
                    technicalDetails = stderr
                )
        }
    }
}
