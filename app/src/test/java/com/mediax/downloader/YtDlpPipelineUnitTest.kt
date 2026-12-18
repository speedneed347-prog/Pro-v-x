package com.mediax.downloader

import android.content.Intent
import android.os.Bundle
import com.mediax.downloader.data.FfprobeParser
import com.mediax.downloader.domain.EngineProbeTarget
import com.mediax.downloader.domain.ExtractionResult
import com.mediax.downloader.domain.InstallState
import com.mediax.downloader.domain.MediaXErrorType
import com.mediax.downloader.domain.OutputContainer
import com.mediax.downloader.domain.ResolutionOption
import com.mediax.downloader.domain.StreamMode
import com.mediax.downloader.domain.TermuxExecutionResult
import com.mediax.downloader.domain.UrlValidationResult
import com.mediax.downloader.domain.VideoDownloadConfig
import com.mediax.downloader.termux.TermuxCommandResultReceiver
import com.mediax.downloader.termux.TermuxConnectionManager
import com.mediax.downloader.termux.TermuxConstants
import com.mediax.downloader.ytdlp.UrlValidator
import com.mediax.downloader.ytdlp.WebpageProbeCategory
import com.mediax.downloader.ytdlp.YtDlpJsonParser
import com.mediax.downloader.ytdlp.YtDlpProgressParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class YtDlpPipelineUnitTest {

    @Test
    fun urlValidator_extractsAndValidatesUrls() {
        val valid = UrlValidator.validate("Check this video https://example.com/watch?v=123.")
        assertTrue(valid is UrlValidationResult.Valid)
        assertEquals("https://example.com/watch?v=123", (valid as UrlValidationResult.Valid).normalizedUrl)

        val invalid = UrlValidator.validate("not a url")
        assertTrue(invalid is UrlValidationResult.Invalid)
    }

    @Test
    fun jsonParser_extractsSingleVideoFormatsAndFiltersThumbnails() {
        val json = """
            {
              "id": "vid101",
              "title": "Sample 1080p Video",
              "webpage_url": "https://example.com/video/101",
              "extractor_key": "Generic",
              "duration": 125,
              "thumbnail": "https://example.com/thumb.jpg",
              "formats": [
                {"format_id": "sb0", "ext": "mhtml", "vcodec": "none", "acodec": "none"},
                {"format_id": "thumb1", "ext": "jpg", "vcodec": "none", "acodec": "none"},
                {"format_id": "136", "ext": "mp4", "width": 1280, "height": 720, "fps": 30, "vcodec": "avc1", "acodec": "none", "tbr": 1800},
                {"format_id": "137", "ext": "mp4", "width": 1920, "height": 1080, "fps": 60, "vcodec": "avc1", "acodec": "none", "tbr": 4200},
                {"format_id": "140", "ext": "m4a", "vcodec": "none", "acodec": "mp4a.40.2", "abr": 128}
              ]
            }
        """.trimIndent()

        val result = YtDlpJsonParser.parseMetadata("https://example.com/video/101", json)
        assertTrue(result is ExtractionResult.Success)
        val success = result as ExtractionResult.Success
        assertEquals(1, success.items.size)
        val item = success.items.first()
        assertEquals("Sample 1080p Video", item.title)
        assertEquals(3, item.formats.size) // mhtml and jpg filtered out
        assertTrue(item.availableResolutions.contains(ResolutionOption.P720))
        assertTrue(item.availableResolutions.contains(ResolutionOption.P1080))
        assertFalse(item.availableResolutions.contains(ResolutionOption.P2160))

        // Exact resolution selection merges with bestaudio
        val sel1080 = YtDlpJsonParser.buildFormatSelector(
            item,
            VideoDownloadConfig(item.entryId, ResolutionOption.P1080, StreamMode.VIDEO_AUDIO, OutputContainer.MP4)
        )
        assertTrue(sel1080.isSuccess)
        assertEquals("137+bestaudio" to "mp4", sel1080.getOrThrow())

        // Unavailable resolution is rejected instead of silently downgraded
        val sel4k = YtDlpJsonParser.buildFormatSelector(
            item,
            VideoDownloadConfig(item.entryId, ResolutionOption.P2160, StreamMode.VIDEO_AUDIO, OutputContainer.MP4)
        )
        assertTrue(sel4k.isFailure)

        // Audio-only mode
        val selAudio = YtDlpJsonParser.buildFormatSelector(
            item,
            VideoDownloadConfig(item.entryId, ResolutionOption.P1080, StreamMode.AUDIO_ONLY, OutputContainer.MP3)
        )
        assertTrue(selAudio.isSuccess)
        assertEquals("bestaudio/best" to "mp3", selAudio.getOrThrow())
    }

    @Test
    fun jsonParser_discoversMultipleVideosInPlaylistOrPage() {
        val json = """
            {
              "_type": "playlist",
              "title": "Demo Collection",
              "entries": [
                {
                  "id": "v1",
                  "title": "First Clip",
                  "webpage_url": "https://example.com/v1",
                  "formats": [{"format_id": "hls-720", "ext": "mp4", "height": 720, "vcodec": "h264", "acodec": "aac", "protocol": "m3u8_native"}]
                },
                {
                  "id": "v2",
                  "title": "Second Clip",
                  "webpage_url": "https://example.com/v2",
                  "formats": [{"format_id": "dash-480", "ext": "mp4", "height": 480, "vcodec": "h264", "acodec": "none", "protocol": "http_dash_segments"},
                              {"format_id": "aud", "ext": "m4a", "vcodec": "none", "acodec": "aac"}]
                }
              ]
            }
        """.trimIndent()

        val result = YtDlpJsonParser.parseMetadata("https://example.com/page", json) as ExtractionResult.Success
        assertTrue(result.isPlaylist)
        assertEquals(2, result.items.size)
        assertEquals("HLS", result.items[0].streamProtocolSummary)
        assertEquals("DASH", result.items[1].streamProtocolSummary)
    }

    @Test
    fun errorClassifier_identifiesImageOnlyDrmAuthAndUnsupportedPages() {
        val imageErr = YtDlpJsonParser.classifyYtDlpFailure(
            stderr = "ERROR: Unsupported URL: https://example.com/gallery",
            probeCategory = WebpageProbeCategory.IMAGE_ONLY
        )
        assertEquals(MediaXErrorType.IMAGE_ONLY_WEBPAGE, imageErr.type)

        val drmErr = YtDlpJsonParser.classifyYtDlpFailure("ERROR: This video is DRM protected (Widevine)")
        assertEquals(MediaXErrorType.DRM_PROTECTED_MEDIA, drmErr.type)

        val authErr = YtDlpJsonParser.classifyYtDlpFailure("ERROR: Sign in to confirm you're not a bot / cookies required")
        assertEquals(MediaXErrorType.AUTHENTICATION_REQUIRED, authErr.type)
    }

    @Test
    fun progressAndFfprobeParsers_extractRealMetrics() {
        val parsed = YtDlpProgressParser.parseLine("[download]  47.8% of ~128.40MiB at  4.12MiB/s ETA 00:16")
        assertNotNull(parsed)
        assertEquals(47.8f, parsed!!.percent, 0.01f)
        assertEquals("4.12MiB/s", parsed.speedText)
        assertEquals("00:16", parsed.etaText)
        assertTrue(YtDlpProgressParser.isFfmpegMergeLine("[Merger] Merging formats into \"media.mp4\""))

        val probeJson = """
            {
              "format": {"duration": "95.42", "format_name": "mov,mp4,m4a,3gp,3g2,mj2"},
              "streams": [
                {"codec_type": "video", "codec_name": "h264", "width": 1920, "height": 1080},
                {"codec_type": "audio", "codec_name": "aac"}
              ]
            }
        """.trimIndent()
        val probe = FfprobeParser.parse(probeJson)
        assertNotNull(probe)
        assertTrue(probe!!.isValid)
        assertEquals(95L, probe.durationSeconds)
        assertEquals(1080, probe.height)
        assertEquals("h264", probe.videoCodec)
        assertEquals("aac", probe.audioCodec)

        assertNull(FfprobeParser.parse("invalid json"))
    }

    @Test
    fun termuxProbeKeyValueParser_extractsBinariesAndArch() {
        val output = """
            ARCH=aarch64
            PYTHON_PATH=/data/data/com.termux/files/usr/bin/python3
            YTDLP_PATH=/data/data/com.termux/files/usr/bin/yt-dlp
            YTDLP_VER=2025.03.31
            FFMPEG_PATH=/data/data/com.termux/files/usr/bin/ffmpeg
            FFMPEG_VER=ffmpeg version 7.1
            FFPROBE_PATH=/data/data/com.termux/files/usr/bin/ffprobe
            FFPROBE_VER=ffprobe version 7.1
        """.trimIndent()
        val map = TermuxConnectionManager.parseKeyValues(output)
        assertEquals("aarch64", map["ARCH"])
        assertEquals("2025.03.31", map["YTDLP_VER"])
        assertEquals("/data/data/com.termux/files/usr/bin/ffmpeg", map["FFMPEG_PATH"])
        assertEquals("/data/data/com.termux/files/usr/bin/ffprobe", map["FFPROBE_PATH"])
    }

    @Test
    fun termuxResultReceiver_treatsActivityResultOkErrMinusOneAsSuccess() {
        val probeStdout = """
            ARCH=aarch64
            PYTHON_PATH=/data/data/com.termux/files/usr/bin/python3
            PYTHON_RC=0
            PYTHON_VER=Python 3.12.8
            YTDLP_PATH=/data/data/com.termux/files/usr/bin/yt-dlp
            YTDLP_RC=0
            YTDLP_VER=2026.12.12
            FFMPEG_PATH=/data/data/com.termux/files/usr/bin/ffmpeg
            FFMPEG_RC=0
            FFMPEG_VER=ffmpeg version 9.1 Copyright (c) 2000-2026
            FFPROBE_PATH=/data/data/com.termux/files/usr/bin/ffprobe
            FFPROBE_RC=0
            FFPROBE_VER=ffprobe version 9.1 Copyright (c) 2007-2026
            PROBE_COMPLETE=1
        """.trimIndent()

        val bundle = Bundle().apply {
            putInt(TermuxConstants.RESULT_EXIT_CODE, 0)
            putInt(TermuxConstants.RESULT_ERR, -1) // Termux Activity.RESULT_OK when no internal error occurred
            putString(TermuxConstants.RESULT_STDOUT, probeStdout)
            putInt(TermuxConstants.RESULT_STDOUT_ORIGINAL_LENGTH, probeStdout.length)
            putString(TermuxConstants.RESULT_STDERR, "")
        }
        val intent = Intent().apply {
            putExtra(TermuxConstants.RESULT_BUNDLE, bundle)
        }

        val result = TermuxCommandResultReceiver.extractResult(intent)
        assertTrue(result.isSuccess)
        assertFalse(result.hasInternalError)
        assertFalse(result.isStdoutTruncated)

        val eval = TermuxConnectionManager.evaluateFullProbeResult(result, "0.118.1", 1000L)
        assertTrue(eval.environment.isConnected)
        assertEquals("aarch64", eval.environment.architecture)
        assertEquals("/data/data/com.termux/files/usr/bin/python3", eval.environment.pythonPath)

        assertEquals(InstallState.INSTALLED, eval.ytDlp.state)
        assertEquals("2026.12.12", eval.ytDlp.version)
        assertEquals("/data/data/com.termux/files/usr/bin/yt-dlp", eval.ytDlp.executablePath)

        assertEquals(InstallState.INSTALLED, eval.ffmpeg.state)
        assertEquals("9.1", eval.ffmpeg.version)
        assertEquals("/data/data/com.termux/files/usr/bin/ffmpeg", eval.ffmpeg.executablePath)

        assertEquals(InstallState.INSTALLED, eval.ffprobe.state)
        assertEquals("9.1", eval.ffprobe.version)
        assertEquals("/data/data/com.termux/files/usr/bin/ffprobe", eval.ffprobe.executablePath)
    }

    @Test
    fun termuxProbeEvaluator_rejectsEmptyTruncatedAndErrorOutputsSeparately() {
        val emptyResult = TermuxExecutionResult(exitCode = 0, stdout = "   ", stderr = "")
        val emptyEval = TermuxConnectionManager.evaluateFullProbeResult(emptyResult, "0.118.1", 1000L)
        assertFalse(emptyEval.environment.isConnected)
        assertEquals(InstallState.ERROR, emptyEval.ytDlp.state)

        val truncatedResult = TermuxExecutionResult(
            exitCode = 0,
            stdout = "ARCH=aarch64\nYTDLP_PATH=/data/data/com.termux/files/usr/bin/yt-dlp",
            stderr = "",
            stdoutOriginalLength = 500
        )
        val truncatedEval = TermuxConnectionManager.evaluateFullProbeResult(truncatedResult, "0.118.1", 1000L)
        assertFalse(truncatedEval.environment.isConnected)
        assertTrue(truncatedEval.environment.lastProbeError!!.message.contains("truncated", ignoreCase = true))

        val externalAppsDenied = TermuxExecutionResult(
            exitCode = -1,
            stdout = "",
            stderr = "",
            internalErrorCode = 1,
            internalErrorMessage = "RunCommandService requires allow-external-apps=true"
        )
        val deniedEval = TermuxConnectionManager.evaluateFullProbeResult(externalAppsDenied, "0.118.1", 1000L)
        assertFalse(deniedEval.environment.isConnected)
        assertEquals(false, deniedEval.environment.allowExternalAppsConfigured)

        val partialMissingStdout = """
            ARCH=aarch64
            PYTHON_PATH=/data/data/com.termux/files/usr/bin/python3
            YTDLP_PATH=/data/data/com.termux/files/usr/bin/yt-dlp
            YTDLP_RC=0
            YTDLP_VER=2026.12.12
            FFMPEG_PATH=
            FFPROBE_PATH=/data/data/com.termux/files/usr/bin/ffprobe
            FFPROBE_RC=127
            FFPROBE_VER=error while loading shared libraries
            PROBE_COMPLETE=1
        """.trimIndent()
        val partialEval = TermuxConnectionManager.evaluateFullProbeResult(
            TermuxExecutionResult(exitCode = 0, stdout = partialMissingStdout, stderr = ""),
            "0.118.1",
            1000L
        )
        assertTrue(partialEval.environment.isConnected)
        assertEquals(InstallState.INSTALLED, partialEval.ytDlp.state)
        assertEquals(InstallState.MISSING, partialEval.ffmpeg.state)
        assertEquals(InstallState.ERROR, partialEval.ffprobe.state)
        assertEquals("9.1", TermuxConnectionManager.extractCleanVersion(EngineProbeTarget.FFMPEG, "ffmpeg version 9.1"))
    }

    @Test
    fun htmlPageMultiVideoAndDirectStreams_preserveAllVideosAndExactResolutionUrls() {
        val htmlPlaylistJson = """
            {
              "_type": "playlist",
              "title": "Sample HTML Page",
              "entries": [
                {
                  "id": "same_id",
                  "title": "Direct HTML5 Video Without Dimensions",
                  "webpage_url": "https://example.com/videos/intro.mp4",
                  "ext": "mp4",
                  "url": "https://example.com/videos/intro.mp4"
                },
                {
                  "id": "same_id",
                  "title": "Multi-Source HTML5 Video",
                  "webpage_url": "https://example.com/page.html",
                  "extractor_key": "HTML5",
                  "formats": [
                    {
                      "format_id": "html_1_0_720",
                      "ext": "mp4",
                      "height": 720,
                      "vcodec": "h264",
                      "acodec": "aac",
                      "_mediax_direct_url": "https://cdn.example.com/video2-720p.mp4"
                    },
                    {
                      "format_id": "html_1_1_1080",
                      "ext": "mp4",
                      "height": 1080,
                      "vcodec": "h264",
                      "acodec": "aac",
                      "_mediax_direct_url": "https://cdn.example.com/video2-1080p.mp4"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val result = YtDlpJsonParser.parseMetadata("https://example.com/page.html", htmlPlaylistJson)
        assertTrue(result is ExtractionResult.Success)
        val success = result as ExtractionResult.Success
        assertEquals(2, success.items.size)
        assertEquals("same_id", success.items[0].entryId)
        assertEquals("same_id_1", success.items[1].entryId)
        assertTrue(success.items[0].hasVideoStreams)
        assertFalse(success.items[0].isAudioOnlySource)

        val second = success.items[1]
        assertTrue(second.availableResolutions.contains(ResolutionOption.P720))
        assertTrue(second.availableResolutions.contains(ResolutionOption.P1080))

        val spec720 = YtDlpJsonParser.resolveDownloadSpec(
            second,
            VideoDownloadConfig(second.entryId, ResolutionOption.P720, StreamMode.VIDEO_AUDIO, OutputContainer.MP4)
        ).getOrThrow()
        assertEquals("https://cdn.example.com/video2-720p.mp4", spec720.first)

        val spec1080 = YtDlpJsonParser.resolveDownloadSpec(
            second,
            VideoDownloadConfig(second.entryId, ResolutionOption.P1080, StreamMode.VIDEO_AUDIO, OutputContainer.MP4)
        ).getOrThrow()
        assertEquals("https://cdn.example.com/video2-1080p.mp4", spec1080.first)
    }

    @Test
    fun termuxProbeEvaluator_tracksHtmlExtractorDependencies() {
        val stdout = """
            ARCH=aarch64
            PYTHON_PATH=/data/data/com.termux/files/usr/bin/python3
            BS4_OK=1
            REQUESTS_OK=1
            YTDLP_PATH=/data/data/com.termux/files/usr/bin/yt-dlp
            YTDLP_RC=0
            YTDLP_VER=2026.12.12
            FFMPEG_PATH=/data/data/com.termux/files/usr/bin/ffmpeg
            FFMPEG_RC=0
            FFMPEG_VER=ffmpeg version 9.1
            FFPROBE_PATH=/data/data/com.termux/files/usr/bin/ffprobe
            FFPROBE_RC=0
            FFPROBE_VER=ffprobe version 9.1
            PROBE_COMPLETE=1
        """.trimIndent()
        val eval = TermuxConnectionManager.evaluateFullProbeResult(
            TermuxExecutionResult(exitCode = 0, stdout = stdout, stderr = ""),
            "0.118.1",
            1000L
        )
        assertTrue(eval.environment.hasBeautifulSoup)
        assertTrue(eval.environment.hasRequests)
        assertTrue(eval.environment.hasHtmlExtractorPackages)
    }

    @Test
    fun termuxConstantsAndVersionParser_enforceExactYtDlpAndCleanWarnings() {
        assertEquals("/data/data/com.termux/files/usr/bin/yt-dlp", TermuxConstants.TERMUX_YTDLP_PATH)
        assertEquals("/data/data/com.termux/files/usr/bin/python3", TermuxConstants.TERMUX_PYTHON_PATH)

        val noisyOutput = "WARNING: Python 3.11 deprecation notice\n2026.12.12"
        assertEquals(
            "2026.12.12",
            TermuxConnectionManager.extractCleanVersion(EngineProbeTarget.YTDLP, noisyOutput)
        )
    }

    @Test
    fun strictUrlValidationAndMediaUrlGuard_blockInvalidUrlsAndEmptyMediaEntries() {
        assertTrue(UrlValidator.validate("ftp://example.com/video.mp4") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validate("javascript:alert(1)") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validate("https://bad host.com/video.mp4") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validate("https://example..com/v") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validate("https://cdn.example.com/get_file/1/vid.mp4?rnd=1") is UrlValidationResult.Valid)

        // Entry with formats that have NO media URLs must NEVER return ExtractionResult.Success when strict check is active
        val missingMediaUrlJson = """
            {
              "id": "empty1",
              "title": "Fake Entry Without Media URL",
              "webpage_url": "https://example.com/page.html",
              "formats": [
                {"format_id": "0", "ext": "mp4", "height": 720, "vcodec": "h264", "acodec": "aac"}
              ]
            }
        """.trimIndent()
        val rejected = YtDlpJsonParser.parseMetadata(
            sourceUrl = "https://example.com/page.html",
            jsonText = missingMediaUrlJson,
            requireIdentifiedMediaUrl = true
        )
        assertTrue(rejected is ExtractionResult.Failure)

        // Entry with real identified media URL passes strict check
        val validMediaUrlJson = """
            {
              "id": "ok1",
              "title": "KVS Direct Stream",
              "webpage_url": "https://example.com/videos/123/",
              "formats": [
                {
                  "format_id": "html_0_0_720",
                  "ext": "mp4",
                  "height": 720,
                  "vcodec": "h264",
                  "acodec": "aac",
                  "_mediax_direct_url": "https://cdn.example.com/get_file/1/abc/720p.mp4"
                }
              ]
            }
        """.trimIndent()
        val accepted = YtDlpJsonParser.parseMetadata(
            sourceUrl = "https://example.com/videos/123/",
            jsonText = validMediaUrlJson,
            requireIdentifiedMediaUrl = true
        )
        assertTrue(accepted is ExtractionResult.Success)
    }

    @Test
    fun errorClassifier_detectsUnsupportedWebsitesAndPreservesVerboseLogs() {
        val verboseStderr = """
            [debug] Command-line config: ['-v', '--dump-single-json']
            [debug] Encodings: locale UTF-8, fs utf-8
            ERROR: [generic] Unable to extract HTML5 video; please report this issue
            MEDIAX_ERROR_CODE=UNSUPPORTED_WEBSITE
        """.trimIndent()

        val err = YtDlpJsonParser.classifyYtDlpFailure(
            stderr = verboseStderr,
            probeCategory = WebpageProbeCategory.HTML_NO_VIDEO
        )
        assertEquals(MediaXErrorType.UNSUPPORTED_WEBSITE, err.type)
        assertTrue(err.technicalDetails!!.contains("[debug] Command-line config"))
        assertTrue(err.message.contains("not supported", ignoreCase = true))
    }
}
