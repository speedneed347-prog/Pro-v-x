package com.mediax.downloader.ytdlp

import com.mediax.downloader.domain.MediaXError
import com.mediax.downloader.domain.MediaXErrorType
import com.mediax.downloader.domain.UrlValidationResult
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

object UrlValidator {

    private val urlRegex = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val controlCharRegex = Regex("""[\u0000-\u001F\u007F]""")

    fun extractFirstUrl(rawText: String): String {
        val trimmed = rawText.trim()
        val match = urlRegex.find(trimmed)
        return (match?.value ?: trimmed).trimEnd('.', ',', ';', ')')
    }

    fun isValidHttpUrl(rawUrl: String): Boolean {
        return validate(rawUrl) is UrlValidationResult.Valid
    }

    fun validate(rawInput: String): UrlValidationResult {
        val candidate = extractFirstUrl(rawInput)
        if (candidate.isBlank()) {
            return UrlValidationResult.Invalid(
                MediaXError(MediaXErrorType.INVALID_URL, "Please enter or paste a webpage or media URL.")
            )
        }
        if (controlCharRegex.containsMatchIn(candidate) || candidate.any { it.isWhitespace() }) {
            return UrlValidationResult.Invalid(
                MediaXError(MediaXErrorType.INVALID_URL, "URL contains invalid whitespace or control characters.")
            )
        }

        val lower = candidate.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return UrlValidationResult.Invalid(
                MediaXError(
                    MediaXErrorType.INVALID_URL,
                    "Only valid http:// or https:// URLs are supported before passing to yt-dlp."
                )
            )
        }

        val parsed = candidate.toHttpUrlOrNull()
            ?: return UrlValidationResult.Invalid(
                MediaXError(
                    MediaXErrorType.INVALID_URL,
                    "Malformed URL: unable to parse scheme, host, or path."
                )
            )

        val host = parsed.host
        val isValidHost = host.isNotBlank() &&
            !host.startsWith(".") &&
            !host.endsWith(".") &&
            !host.contains("..") &&
            host.contains(".")
        if (!isValidHost) {
            return UrlValidationResult.Invalid(
                MediaXError(
                    MediaXErrorType.INVALID_URL,
                    "URL must include a valid public domain name (e.g. https://example.com)."
                )
            )
        }

        return UrlValidationResult.Valid(candidate)
    }
}

enum class WebpageProbeCategory {
    IMAGE_ONLY,
    DIRECT_IMAGE_URL,
    HTML_WITH_VIDEO_TAG,
    HTML_NO_VIDEO,
    AUTH_OR_FORBIDDEN,
    NOT_FOUND,
    NETWORK_ERROR
}

class WebpageDiagnosticProbe(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    fun inspectUrl(url: String): WebpageProbeCategory {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Android 14; Mobile) MediaX/1.0")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                when (resp.code) {
                    401, 403 -> return WebpageProbeCategory.AUTH_OR_FORBIDDEN
                    404, 410 -> return WebpageProbeCategory.NOT_FOUND
                }
                val contentType = resp.header("Content-Type")?.lowercase().orEmpty()
                if (contentType.startsWith("image/")) {
                    return WebpageProbeCategory.DIRECT_IMAGE_URL
                }
                if (contentType.contains("text/html") || contentType.contains("application/xhtml")) {
                    val body = resp.body?.string()?.take(256 * 1024).orEmpty().lowercase()
                    val hasVideoHint = body.contains("<video") ||
                        body.contains("<source") ||
                        body.contains("<iframe") ||
                        body.contains(".m3u8") ||
                        body.contains(".mpd") ||
                        body.contains(".mp4") ||
                        body.contains(".webm") ||
                        body.contains("og:video")
                    val hasImg = body.contains("<img") || body.contains("og:image")
                    return when {
                        hasVideoHint -> WebpageProbeCategory.HTML_WITH_VIDEO_TAG
                        hasImg -> WebpageProbeCategory.IMAGE_ONLY
                        else -> WebpageProbeCategory.HTML_NO_VIDEO
                    }
                }
                WebpageProbeCategory.HTML_NO_VIDEO
            }
        } catch (_: Exception) {
            WebpageProbeCategory.NETWORK_ERROR
        }
    }
}
