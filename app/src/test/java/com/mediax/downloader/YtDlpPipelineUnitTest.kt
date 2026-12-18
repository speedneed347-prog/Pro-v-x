package com.mediax.downloader

import com.mediax.downloader.data.FfprobeParser
import com.mediax.downloader.domain.ExtractionResult
import com.mediax.downloader.domain.MediaXErrorType
import com.mediax.downloader.domain.OutputContainer
import com.mediax.downloader.domain.ResolutionOption
import com.mediax.downloader.domain.StreamMode
import com.mediax.downloader.domain.UrlValidationResult
import com.mediax.downloader.domain.VideoDownloadConfig
import com.mediax.downloader.termux.TermuxConnectionManager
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
}
