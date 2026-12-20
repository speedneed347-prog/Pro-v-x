package com.mediax.downloader

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.MainActivity
import com.mediax.downloader.data.AudioLibraryExtractor
import com.mediax.downloader.data.DownloadTaskEntity
import com.mediax.downloader.data.DownloadTaskStatus
import com.mediax.downloader.data.MediaLibraryEntity
import com.mediax.downloader.data.MediaXDatabase
import com.mediax.downloader.data.MediaXPreferences
import com.mediax.downloader.data.PrivateMediaStorage
import com.mediax.downloader.data.ProcessorTaskEntity
import com.mediax.downloader.domain.ExecutionRuntimeMode
import com.mediax.downloader.domain.ProcessorCategory
import com.mediax.downloader.domain.ProcessorStatus
import com.mediax.downloader.browser.BrowserAdFilter
import com.mediax.downloader.browser.BrowserUrlUtils
import com.mediax.downloader.browser.ParsedBrowserInput
import com.mediax.downloader.browser.SearchProvider
import com.mediax.downloader.domain.ResolutionOption
import com.mediax.downloader.domain.SecurityHashHelper
import com.mediax.downloader.player.MediaPlaybackController
import com.mediax.downloader.runtime.BinaryFormat
import com.mediax.downloader.runtime.HttpStatusException
import com.mediax.downloader.runtime.NativeRuntimeMediaEngine
import com.mediax.downloader.runtime.RuntimeBinaryValidator
import com.mediax.downloader.runtime.RuntimeNetworkDiagnostics
import com.mediax.downloader.runtime.RuntimePackageId
import com.mediax.downloader.runtime.RuntimePackageRecord
import com.mediax.downloader.runtime.RuntimePackageStatus
import com.mediax.downloader.runtime.RuntimePaths
import com.mediax.downloader.runtime.RuntimeProcessEngine
import com.mediax.downloader.termux.TermuxConnectionManager
import com.mediax.downloader.termux.TermuxConstants
import com.mediax.downloader.util.BraveBrowserHelper
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaXRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun termuxRunCommandIntent_containsOfficialExtrasAndSafeArgs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = TermuxConnectionManager(context)
        val intent = manager.buildRunCommandIntent(
            executionId = "exec-1",
            executablePath = "/data/data/com.termux/files/usr/bin/yt-dlp",
            arguments = arrayOf("--dump-single-json", "--", "https://example.com/v")
        )
        assertEquals(TermuxConstants.ACTION_RUN_COMMAND, intent.action)
        assertEquals(TermuxConstants.TERMUX_PACKAGE, intent.component?.packageName)
        assertEquals(TermuxConstants.TERMUX_RUN_COMMAND_SERVICE, intent.component?.className)
        assertEquals("/data/data/com.termux/files/usr/bin/yt-dlp", intent.getStringExtra(TermuxConstants.EXTRA_COMMAND_PATH))
        assertTrue(intent.getBooleanExtra(TermuxConstants.EXTRA_BACKGROUND, false))
        assertEquals("https://example.com/v", intent.getStringArrayExtra(TermuxConstants.EXTRA_ARGUMENTS)?.last())
    }

    @Test
    fun roomDatabase_persistsTasksAndRecoversInterruptedState() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MediaXDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.mediaXDao()

        val now = System.currentTimeMillis()
        dao.upsertDownloadTask(
            DownloadTaskEntity(
                taskId = "t1",
                title = "Interrupted Video",
                webpageUrl = "https://example.com/v",
                thumbnailUrl = null,
                resolutionLabel = "720p",
                streamMode = "VIDEO_AUDIO",
                containerExt = "mp4",
                formatSelector = "best",
                status = DownloadTaskStatus.DOWNLOADING.name,
                progressPercent = 42f,
                speedText = "2.1MiB/s",
                etaText = "00:20",
                outputFilePath = null,
                errorType = null,
                errorMessage = null,
                createdAtMs = now,
                updatedAtMs = now
            )
        )
        dao.upsertProcessorTask(
            ProcessorTaskEntity(
                id = "t1:VIDEO_DOWNLOAD",
                taskId = "t1",
                categoryName = ProcessorCategory.VIDEO_DOWNLOAD.name,
                currentOperation = "Downloading video",
                status = ProcessorStatus.RUNNING.name,
                progressPercent = 42f,
                speedText = "2.1MiB/s",
                startedAtMs = now,
                updatedAtMs = now
            )
        )

        assertEquals(1, dao.observeRunningProcessors().first().size)

        dao.recoverInterruptedDownloads(now + 1000)
        dao.markInterruptedProcessorsFailed(now + 1000)
        dao.clearInactiveProcessors()

        val recovered = dao.getDownloadTask("t1")!!
        assertEquals(DownloadTaskStatus.PAUSED.name, recovered.status)
        assertEquals(0, dao.observeRunningProcessors().first().size)
        db.close()
    }

    @Test
    fun privateStorage_createsAndDeletesMediaFiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = PrivateMediaStorage(context)
        val file = storage.createDestinationFile("task123456", "Sample Video", "mp4")
        file.writeText("mp4data")
        assertTrue(storage.verifyFileReady(file))
        assertTrue(storage.deletePrivateFile(file.absolutePath))
        assertFalse(file.exists())
    }

    @Test
    fun homeAndEngineManager_displayRunningProcessorsAndOnlyYtDlpFfmpegFfprobe() {
        composeTestRule.waitForIdle()
        // Home shows RUNNING PROCESSORS with empty state, and NO Recent Discover Media
        composeTestRule.onNodeWithTag("home_screen_list").performScrollToNode(hasTestTag("running_processors_section"))
        composeTestRule.onNodeWithTag("running_processors_section").assertIsDisplayed()
        composeTestRule.onNodeWithText("No active processing tasks").assertIsDisplayed()
        assertEquals(0, composeTestRule.onAllNodesWithText("Recent Discover Media", substring = true).fetchSemanticsNodes().size)

        // Navigate to Engine Manager and verify only yt-dlp, FFmpeg, FFprobe exist
        composeTestRule.onNodeWithTag("nav_tab_engines").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("engine_manager_list").performScrollToNode(hasTestTag("engine_card_ytdlp"))
        composeTestRule.onNodeWithTag("engine_card_ytdlp").assertIsDisplayed()
        composeTestRule.onNodeWithTag("engine_manager_list").performScrollToNode(hasTestTag("engine_card_ffmpeg"))
        composeTestRule.onNodeWithTag("engine_card_ffmpeg").assertIsDisplayed()
        composeTestRule.onNodeWithTag("engine_manager_list").performScrollToNode(hasTestTag("engine_card_ffprobe"))
        composeTestRule.onNodeWithTag("engine_card_ffprobe").assertIsDisplayed()

        listOf("gallery-dl", "Streamlink", "Lux", "you-get", "aria2", "wget").forEach { removed ->
            assertEquals(0, composeTestRule.onAllNodesWithText(removed, ignoreCase = true).fetchSemanticsNodes().size)
        }

        // Navigate to Media Library and verify private vault empty state
        composeTestRule.onNodeWithTag("nav_tab_library").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("media_library_list").performScrollToNode(hasTestTag("empty_library_card"))
        composeTestRule.onNodeWithTag("empty_library_card").assertIsDisplayed()
    }

    @Test
    fun securityHashHelper_validatesAndVerifiesPinAndPattern() {
        assertTrue(SecurityHashHelper.isValidPin("1234"))
        assertTrue(SecurityHashHelper.isValidPin("987654"))
        assertFalse(SecurityHashHelper.isValidPin("123"))
        assertFalse(SecurityHashHelper.isValidPin("1234567"))
        assertFalse(SecurityHashHelper.isValidPin("12a4"))

        assertTrue(SecurityHashHelper.isValidPattern(listOf(0, 1, 2, 5)))
        assertFalse(SecurityHashHelper.isValidPattern(listOf(0, 1, 2)))
        assertFalse(SecurityHashHelper.isValidPattern(listOf(0, 1, 1, 2)))
        assertFalse(SecurityHashHelper.isValidPattern(listOf(0, 1, 2, 9)))

        val salt = SecurityHashHelper.generateSaltBase64()
        val pinHash = SecurityHashHelper.hashSecret("4826", salt)
        assertTrue(SecurityHashHelper.verifySecret("4826", salt, pinHash))
        assertFalse(SecurityHashHelper.verifySecret("4827", salt, pinHash))

        val patternEncoded = SecurityHashHelper.encodePattern(listOf(0, 3, 6, 7, 8))
        val patternSalt = SecurityHashHelper.generateSaltBase64()
        val patternHash = SecurityHashHelper.hashSecret(patternEncoded, patternSalt)
        assertTrue(SecurityHashHelper.verifySecret(patternEncoded, patternSalt, patternHash))
        assertFalse(SecurityHashHelper.verifySecret(SecurityHashHelper.encodePattern(listOf(0, 3, 6, 7)), patternSalt, patternHash))
    }

    @Test
    fun roomDao_lockHideAndUnlockAllUpdateMediaFlagsSafely() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MediaXDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.mediaXDao()

        val now = System.currentTimeMillis()
        dao.upsertLibraryItem(
            MediaLibraryEntity(
                id = "m1",
                title = "Secret Clip",
                filePath = "/tmp/m1.mp4",
                thumbnailUrl = null,
                mediaType = "VIDEO",
                containerExt = "mp4",
                resolutionLabel = "1080p",
                durationSeconds = 90L,
                fileSizeBytes = 1024L,
                videoCodec = "h264",
                audioCodec = "aac",
                sourceUrl = "https://example.com/v1",
                createdAtMs = now
            )
        )

        dao.updateMediaLockState("m1", true)
        var item = dao.getLibraryItem("m1")!!
        assertTrue(item.isLocked)
        assertFalse(item.isHidden)

        // Reset lock then hide; hiding must force isLocked = true for double-layer security
        dao.updateMediaLockState("m1", false)
        dao.updateMediaHiddenState("m1", true)
        item = dao.getLibraryItem("m1")!!
        assertTrue(item.isLocked)
        assertTrue(item.isHidden)

        dao.unlockAndUnhideAllMedia()
        item = dao.getLibraryItem("m1")!!
        assertFalse(item.isLocked)
        assertFalse(item.isHidden)
        db.close()
    }

    @Test
    fun mediaLibrary_showsLockSettingsAndDoubleLayerSetupButtons() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_tab_library").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("library_lock_settings_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tab_locked_media").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tab_locked_media").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("setup_primary_pin_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("setup_primary_pattern_button").assertIsDisplayed()
    }

    @Test
    fun braveBrowserHelper_resolvesSafeUrlsAndBlocksDangerousSchemes() {
        assertEquals("https://search.brave.com", BraveBrowserHelper.resolveSafeUrlOrSearch(""))
        assertEquals("https://example.com", BraveBrowserHelper.resolveSafeUrlOrSearch("example.com"))
        assertEquals("http://example.com/video", BraveBrowserHelper.resolveSafeUrlOrSearch("http://example.com/video"))
        assertTrue(
            BraveBrowserHelper.resolveSafeUrlOrSearch("best tutorials")!!
                .startsWith("https://search.brave.com/search?q=")
        )
        assertEquals(null, BraveBrowserHelper.resolveSafeUrlOrSearch("javascript:alert(1)"))
        assertEquals(null, BraveBrowserHelper.resolveSafeUrlOrSearch("file:///etc/passwd"))
        assertEquals(null, BraveBrowserHelper.resolveSafeUrlOrSearch("data:text/html,hi"))
    }

    @Test
    fun homeDownloaderModes_andIntegratedBrowserWorkCleanly() {
        composeTestRule.waitForIdle()
        // Home keeps both Downloader modes intact
        composeTestRule.onNodeWithTag("home_screen_list").performScrollToNode(hasTestTag("single_video_mode_tab"))
        composeTestRule.onNodeWithTag("single_video_mode_tab").assertIsDisplayed()
        composeTestRule.onNodeWithTag("page_explorer_mode_tab").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_screen_list").performScrollToNode(hasTestTag("quick_download_button"))
        composeTestRule.onNodeWithTag("quick_download_button").assertIsDisplayed()

        // Switch to Page Explorer mode and confirm Explore Page button appears
        composeTestRule.onNodeWithTag("page_explorer_mode_tab").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_screen_list").performScrollToNode(hasTestTag("open_page_explorer_button"))
        composeTestRule.onNodeWithTag("open_page_explorer_button").assertIsDisplayed()

        // Open integrated in-app Browser tab
        composeTestRule.onNodeWithTag("nav_tab_browser").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("inapp_browser_root").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inapp_browser_start_page").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inapp_browser_address_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inapp_browser_grab_video_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inapp_browser_tabs_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("inapp_browser_tabs_overlay").assertIsDisplayed()
        composeTestRule.onNodeWithTag("browser_new_private_tab").assertIsDisplayed()
    }

    @Test
    fun inAppBrowser_urlParserAndAdFilterAreSafe() {
        assertEquals(
            ParsedBrowserInput.OpenUrl("https://wikipedia.org"),
            BrowserUrlUtils.parseInput("wikipedia.org", SearchProvider.GOOGLE)
        )
        assertTrue(BrowserUrlUtils.parseInput("android compose", SearchProvider.GOOGLE) is ParsedBrowserInput.RunSearch)
        assertTrue(BrowserUrlUtils.parseInput("javascript:alert(1)", SearchProvider.GOOGLE) is ParsedBrowserInput.Blocked)
        assertTrue(BrowserUrlUtils.parseInput("file:///etc/passwd", SearchProvider.GOOGLE) is ParsedBrowserInput.Blocked)

        assertTrue(BrowserAdFilter.shouldBlock("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "example.com", false))
        assertTrue(BrowserAdFilter.shouldBlock("https://www.google-analytics.com/analytics.js", "example.com", false))
        assertFalse(BrowserAdFilter.shouldBlock("https://doubleclick.net/", "doubleclick.net", true))
        assertFalse(BrowserAdFilter.shouldBlock("https://cdn.example.com/main.js", "example.com", false))
    }

    @Test
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun videoPlayer4k_trackSelectorAndResolutionBadgesWorkAccurately() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val selector = MediaPlaybackController.build4kTrackSelector(context)
        val params = selector.parameters
        assertEquals(MediaPlaybackController.MAX_4K_WIDTH, params.maxVideoWidth)
        assertEquals(MediaPlaybackController.MAX_4K_HEIGHT, params.maxVideoHeight)
        assertEquals(MediaPlaybackController.MAX_4K_FPS, params.maxVideoFrameRate)
        assertEquals(Int.MAX_VALUE, params.viewportWidth)
        assertEquals(Int.MAX_VALUE, params.viewportHeight)
        assertTrue(params.exceedVideoConstraintsIfNecessary)

        assertTrue(MediaPlaybackController.is4kDimensions(3840, 2160))
        assertTrue(MediaPlaybackController.is4kDimensions(4096, 2160))
        assertTrue(MediaPlaybackController.is4kDimensions(2160, 3840))
        assertFalse(MediaPlaybackController.is4kDimensions(1920, 1080))
        assertFalse(MediaPlaybackController.is4kDimensions(0, 0))

        assertEquals("4K • 2160p", MediaPlaybackController.formatResolutionBadge(3840, 2160, 30f))
        assertEquals("4K • 2160p 60fps", MediaPlaybackController.formatResolutionBadge(4096, 2160, 59.94f))
        assertEquals("4K • 2160p", MediaPlaybackController.formatResolutionBadge(2160, 3840, 24f))
        assertEquals("2K • 1440p", MediaPlaybackController.formatResolutionBadge(2560, 1440, 30f))
        assertEquals("FHD • 1080p", MediaPlaybackController.formatResolutionBadge(1920, 1080, 30f))
        assertEquals("HD • 720p", MediaPlaybackController.formatResolutionBadge(1280, 720, 29.97f))
        assertEquals("480p", MediaPlaybackController.formatResolutionBadge(854, 480, 24f))
        assertEquals(null, MediaPlaybackController.formatResolutionBadge(0, 0, 0f))

        assertEquals("HEVC", MediaPlaybackController.shortCodecLabel("video/hevc", "hvc1.1.6.L150"))
        assertEquals("AV1", MediaPlaybackController.shortCodecLabel("video/av01", "av01.0.12M.08"))
        assertEquals("VP9", MediaPlaybackController.shortCodecLabel("video/x-vnd.on2.vp9", null))
        assertEquals("H.264", MediaPlaybackController.shortCodecLabel("video/avc", "avc1.640033"))

        val res4k = ResolutionOption.fromHeight(2160)
        assertEquals(ResolutionOption.P2160, res4k)
        assertTrue(res4k!!.label.contains("4K"))
    }

    @Test
    fun audioLibraryExtractor_excludesLockedAndHiddenItemsAndParents() {
        val now = System.currentTimeMillis()
        val unlockedVideo1 = MediaLibraryEntity(
            id = "v1", title = "Song 1", filePath = "/tmp/v1.mp4", thumbnailUrl = null,
            mediaType = "VIDEO", containerExt = "mp4", resolutionLabel = "1080p",
            durationSeconds = 180L, fileSizeBytes = 10_000L, videoCodec = "h264", audioCodec = "aac",
            sourceUrl = "https://example.com/1", isLocked = false, isHidden = false, createdAtMs = now
        )
        val unlockedVideo2 = unlockedVideo1.copy(id = "v2", title = "Song 2", filePath = "/tmp/v2.mp4")
        val lockedVideo = unlockedVideo1.copy(id = "v3", title = "Locked Song", filePath = "/tmp/v3.mp4", isLocked = true)
        val hiddenVideo = unlockedVideo1.copy(id = "v4", title = "Hidden Song", filePath = "/tmp/v4.mp4", isLocked = true, isHidden = true)

        val audioFromUnlocked1 = MediaLibraryEntity(
            id = "aud_v1", title = "Song 1", filePath = "/tmp/aud_v1.m4a", thumbnailUrl = null,
            mediaType = "AUDIO", containerExt = "m4a", resolutionLabel = "Extracted Audio",
            durationSeconds = 180L, fileSizeBytes = 2_000L, videoCodec = null, audioCodec = "aac",
            sourceUrl = "https://example.com/1", createdAtMs = now, sourceMediaId = "v1"
        )
        val audioFromLockedParent = audioFromUnlocked1.copy(
            id = "aud_v3", title = "Locked Song", filePath = "/tmp/v3.mp4",
            resolutionLabel = "Audio Only", sourceMediaId = "v3"
        )
        val standaloneLockedAudio = audioFromUnlocked1.copy(
            id = "a_locked", title = "Locked MP3", filePath = "/tmp/a.mp3",
            isLocked = true, sourceMediaId = null
        )
        val standaloneUnlockedAudio = audioFromUnlocked1.copy(
            id = "a_free", title = "Free MP3", filePath = "/tmp/free.mp3",
            containerExt = "mp3", sourceMediaId = null
        )

        val all = listOf(
            unlockedVideo1, unlockedVideo2, lockedVideo, hiddenVideo,
            audioFromUnlocked1, audioFromLockedParent, standaloneLockedAudio, standaloneUnlockedAudio
        )

        val audioLibrary = AudioLibraryExtractor.filterUnlockedAudioLibrary(all)
        assertEquals(listOf("aud_v1", "a_free"), audioLibrary.map { it.id })

        val extractable = AudioLibraryExtractor.filterExtractableUnlockedVideos(all)
        assertEquals(listOf("v2"), extractable.map { it.id })

        assertTrue(AudioLibraryExtractor.isLinkedAudioCopy(audioFromLockedParent, all))
        assertFalse(AudioLibraryExtractor.isLinkedAudioCopy(audioFromUnlocked1, all))
    }

    @Test
    fun roomDao_countsSharedPathsAndFindsExtractedAudioBySourceId() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MediaXDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = db.mediaXDao()
        val now = System.currentTimeMillis()

        val video = MediaLibraryEntity(
            id = "vid1", title = "Track A", filePath = "/tmp/trackA.mkv", thumbnailUrl = null,
            mediaType = "VIDEO", containerExt = "mkv", resolutionLabel = "4K (2160p)",
            durationSeconds = 200L, fileSizeBytes = 50_000L, videoCodec = "vp9", audioCodec = "opus",
            sourceUrl = "https://example.com/a", createdAtMs = now
        )
        val linkedAudio = MediaLibraryEntity(
            id = "aud_vid1", title = "Track A", filePath = "/tmp/trackA.mkv", thumbnailUrl = null,
            mediaType = "AUDIO", containerExt = "mkv", resolutionLabel = "Audio Only",
            durationSeconds = 200L, fileSizeBytes = 50_000L, videoCodec = null, audioCodec = "opus",
            sourceUrl = "https://example.com/a", createdAtMs = now, sourceMediaId = "vid1"
        )
        dao.upsertLibraryItem(video)
        dao.upsertLibraryItem(linkedAudio)

        assertEquals(2, dao.countItemsByFilePath("/tmp/trackA.mkv"))
        assertEquals("aud_vid1", dao.findExtractedAudioBySourceId("vid1")?.id)

        dao.deleteLibraryItem("aud_vid1")
        assertEquals(1, dao.countItemsByFilePath("/tmp/trackA.mkv"))
        assertEquals(null, dao.findExtractedAudioBySourceId("vid1"))
        db.close()
    }

    @Test
    fun mediaLibrary_audioLibraryTabDisplaysHeaderAndEmptyState() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_tab_library").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("tab_audio_library").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tab_audio_library").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("audio_library_header_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("add_unlocked_videos_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("audio_library_list").performScrollToNode(hasTestTag("empty_audio_library_card"))
        composeTestRule.onNodeWithTag("empty_audio_library_card").assertIsDisplayed()
    }

    @Test
    fun mainLibrary_excludesExtractedAudioCopies_andMediaItemPopulatesLockScreenMetadata() {
        val now = System.currentTimeMillis()
        val video = MediaLibraryEntity(
            id = "v1", title = "Tumko Intezar", filePath = "/tmp/song.mp4",
            thumbnailUrl = "https://example.com/thumb.jpg", mediaType = "VIDEO",
            containerExt = "mp4", resolutionLabel = "4K (2160p)", durationSeconds = 240L,
            fileSizeBytes = 20_000L, videoCodec = "hevc", audioCodec = "aac",
            sourceUrl = "https://example.com/song", createdAtMs = now
        )
        val extractedAudio = video.copy(
            id = "aud_v1", filePath = "/tmp/aud_v1.m4a", mediaType = "AUDIO",
            containerExt = "m4a", resolutionLabel = "Extracted Audio",
            videoCodec = null, sourceMediaId = "v1"
        )
        val hiddenVideo = video.copy(id = "v_hidden", isLocked = true, isHidden = true)
        val standaloneAudio = video.copy(
            id = "a_solo", filePath = "/tmp/solo.mp3", mediaType = "AUDIO",
            containerExt = "mp3", resolutionLabel = "Audio", videoCodec = null, sourceMediaId = null
        )

        val mainLibrary = AudioLibraryExtractor.filterMainLibraryItems(
            listOf(video, extractedAudio, hiddenVideo, standaloneAudio)
        )
        assertEquals(listOf("v1", "a_solo"), mainLibrary.map { it.id })

        val mediaItem = MediaPlaybackController.buildMediaItem(extractedAudio)
        assertEquals("Tumko Intezar", mediaItem.mediaMetadata.title.toString())
        assertEquals("Tumko Intezar", mediaItem.mediaMetadata.displayTitle.toString())
        assertEquals("Extracted Audio • M4A", mediaItem.mediaMetadata.artist.toString())
        assertEquals("Extracted Audio • M4A", mediaItem.mediaMetadata.subtitle.toString())
        assertEquals("https://example.com/thumb.jpg", mediaItem.mediaMetadata.artworkUri.toString())
        assertEquals(true, mediaItem.mediaMetadata.isPlayable)
    }

    @Test
    fun nativeRuntime_pathsManifestStorageAndValidatorWorkAccurately() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = RuntimePaths(context)
        assertTrue(paths.ensureDirectories())
        paths.allSubdirs.forEach { assertTrue("Expected dir: ${it.name}", it.exists() && it.isDirectory) }

        val fakeTemp = File(paths.tempDir, "stale.tmp").apply { writeText("tempdata") }
        assertTrue(paths.computeStorageStats().tempBytes >= 8L)
        assertTrue(paths.clearTempFiles() >= 1)
        assertFalse(fakeTemp.exists())

        val sha = RuntimeBinaryValidator.computeSha256(
            File(paths.packagesDir, "test_sample.bin").apply { writeText("mediax-runtime") }
        )
        assertTrue(RuntimeBinaryValidator.verifySha256(File(paths.packagesDir, "test_sample.bin"), sha))
        assertFalse(RuntimeBinaryValidator.verifySha256(File(paths.packagesDir, "test_sample.bin"), "0".repeat(64)))

        val sums = """
            $sha  yt-dlp
            ${"a".repeat(64)}  yt-dlp_linux
        """.trimIndent()
        assertEquals(sha, RuntimeBinaryValidator.parseOfficialSha256Sums(sums, "yt-dlp"))
        assertEquals(null, RuntimeBinaryValidator.parseOfficialSha256Sums(sums, "missing"))

        // Synthetic 64-bit little-endian ELF ARM64 with PT_INTERP = /system/bin/linker64 and 16KB PT_LOAD align
        val bionicElf = buildSyntheticElf64Arm64(
            interp = "/system/bin/linker64",
            loadAlign = 16_384L
        )
        val elfFile = File(paths.packagesDir, "test_arm64_bionic.elf").apply { writeBytes(bionicElf) }
        val elfInfo = RuntimeBinaryValidator.inspectBinary(elfFile, computeHash = false)
        assertEquals(BinaryFormat.ELF, elfInfo.format)
        assertEquals("arm64-v8a", elfInfo.architecture)
        assertTrue(elfInfo.is64Bit)
        assertTrue(elfInfo.isPieOrShared)
        assertEquals("/system/bin/linker64", elfInfo.elfInterpreter)
        assertEquals(true, elfInfo.isAndroidBionicCompatible)
        assertEquals(true, elfInfo.is16KbPageAligned)
        assertTrue(RuntimeBinaryValidator.isAbiCompatible("arm64-v8a", listOf("arm64-v8a", "armeabi-v7a")))
        assertFalse(RuntimeBinaryValidator.isAbiCompatible("x86_64", listOf("arm64-v8a")))

        // Synthetic 64-bit ARM64 ELF with Linux glibc interpreter and 4KB align must be rejected as incompatible
        val glibcElf = buildSyntheticElf64Arm64(
            interp = "/lib/ld-linux-aarch64.so.1",
            loadAlign = 4_096L
        )
        val glibcFile = File(paths.packagesDir, "test_arm64_glibc.elf").apply { writeBytes(glibcElf) }
        val glibcInfo = RuntimeBinaryValidator.inspectBinary(glibcFile, computeHash = false)
        assertEquals("/lib/ld-linux-aarch64.so.1", glibcInfo.elfInterpreter)
        assertEquals(false, glibcInfo.isAndroidBionicCompatible)
        assertEquals(false, glibcInfo.is16KbPageAligned)

        // Network diagnostic helpers
        assertEquals(1024L, RuntimeNetworkDiagnostics.parseContentRangeTotal("bytes 100-500/1024"))
        assertEquals(null, RuntimeNetworkDiagnostics.parseContentRangeTotal("bytes */*"))
        assertTrue(
            RuntimeNetworkDiagnostics.formatNetworkError(
                java.net.UnknownHostException("api.github.com")
            ).contains("DNS resolution failed")
        )
        assertTrue(
            RuntimeNetworkDiagnostics.formatNetworkError(
                HttpStatusException(403, "Rate limit")
            ).contains("HTTP 403")
        )

        // Manifest round-trip
        val record = RuntimePackageRecord(
            packageId = RuntimePackageId.YTDLP,
            status = RuntimePackageStatus.STAGED_NEEDS_PYTHON,
            installedVersion = "2026.12.12",
            sha256 = sha,
            sha256Verified = true,
            architecture = "noarch (python)",
            isAndroidBionicCompatible = true,
            is16KbPageAligned = true,
            sizeBytes = 14L,
            resolvedPath = File(paths.packagesDir, "test_sample.bin").absolutePath
        )
        paths.saveManifest(listOf(record))
        val loaded = paths.loadManifest()[RuntimePackageId.YTDLP]
        assertEquals("2026.12.12", loaded?.installedVersion)
        assertEquals(sha, loaded?.sha256)
        assertTrue(loaded?.sha256Verified == true)
        assertEquals(true, loaded?.isAndroidBionicCompatible)
        assertEquals(true, loaded?.is16KbPageAligned)

        paths.appendLog("INFO", "TEST", "Runtime verified cleanly")
        assertTrue(paths.readRecentLogs().any { it.tag == "TEST" && it.message.contains("verified") })

        // Clean up temp test files
        File(paths.packagesDir, "test_sample.bin").delete()
        elfFile.delete()
        glibcFile.delete()
    }

    private fun buildSyntheticElf64Arm64(interp: String, loadAlign: Long): ByteArray {
        val interpBytes = interp.toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
        val phOff = 64
        val phEntSize = 56
        val phNum = 2
        val interpOff = phOff + phEntSize * phNum
        val buf = ByteArray(interpOff + interpBytes.size)
        // ELF header
        buf[0] = 0x7F; buf[1] = 'E'.code.toByte(); buf[2] = 'L'.code.toByte(); buf[3] = 'F'.code.toByte()
        buf[4] = 2 // ELFCLASS64
        buf[5] = 1 // Little-endian
        writeU16LE(buf, 16, 3) // ET_DYN (PIE)
        writeU16LE(buf, 18, 183) // EM_AARCH64
        writeU64LE(buf, 32, phOff.toLong()) // e_phoff
        writeU16LE(buf, 54, phEntSize) // e_phentsize
        writeU16LE(buf, 56, phNum) // e_phnum
        // Program header 0: PT_INTERP (type=3)
        writeU32LE(buf, phOff, 3L)
        writeU64LE(buf, phOff + 8, interpOff.toLong()) // p_offset
        writeU64LE(buf, phOff + 32, interpBytes.size.toLong()) // p_filesz
        // Program header 1: PT_LOAD (type=1)
        val ph1 = phOff + phEntSize
        writeU32LE(buf, ph1, 1L)
        writeU64LE(buf, ph1 + 48, loadAlign) // p_align
        System.arraycopy(interpBytes, 0, buf, interpOff, interpBytes.size)
        return buf
    }

    private fun writeU16LE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }

    private fun writeU32LE(buf: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 4) {
            buf[offset + i] = ((value shr (i * 8)) and 0xFFL).toByte()
        }
    }

    private fun writeU64LE(buf: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) {
            buf[offset + i] = ((value shr (i * 8)) and 0xFFL).toByte()
        }
    }

    @Test
    fun runtimeProcessEngine_executesArgsSafelyAndParsesFfmpegProgress() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = RuntimePaths(context)
        val engine = RuntimeProcessEngine(paths)

        val echoBin = listOf("/bin/echo", "/usr/bin/echo").firstOrNull { File(it).exists() }
        if (echoBin != null) {
            val res = engine.execute(
                jobId = "echo_test",
                label = "Echo Test",
                executablePath = echoBin,
                args = listOf("safe;arg"),
                timeoutMs = 5_000L
            )
            assertTrue(res.isSuccess)
            assertEquals("safe;arg", res.stdout.trim())
        }

        assertEquals(
            listOf("-y", "-i", "in.mp4", "-vn", "-c:a", "aac", "out.m4a"),
            RuntimeProcessEngine.buildAudioExtractArgs("in.mp4", "out.m4a", "aac")
        )
        assertEquals(
            listOf("-v", "error", "-print_format", "json", "-show_format", "-show_streams", "in.mp4"),
            RuntimeProcessEngine.buildFfprobeInspectArgs("in.mp4")
        )
        assertEquals(
            listOf("/data/yt-dlp", "--version"),
            RuntimeProcessEngine.buildYtDlpVersionArgs("/data/yt-dlp")
        )
        assertEquals(
            92_450L,
            RuntimeProcessEngine.parseFfmpegProgressTimeMs("frame=120 fps=30 size=1024kB time=00:01:32.45 bitrate=500kbits/s")
        )
    }

    @Test
    fun runtimeManagerScreen_opensFromEnginesAndDisplaysCoreControls() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_tab_engines").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("engine_manager_list").performScrollToNode(hasTestTag("open_runtime_manager_button"))
        composeTestRule.onNodeWithTag("open_runtime_manager_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("runtime_manager_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("runtime_overview_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("runtime_verify_all_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("runtime_repair_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("runtime_check_github_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("runtime_check_compat_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("runtime_manager_list").performScrollToNode(hasTestTag("runtime_compatibility_card"))
        composeTestRule.onNodeWithTag("runtime_compatibility_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("runtime_manager_list").performScrollToNode(hasTestTag("runtime_pkg_card_ffmpeg"))
        composeTestRule.onNodeWithTag("runtime_pkg_card_ffmpeg").assertIsDisplayed()
        composeTestRule.onNodeWithTag("runtime_manager_list").performScrollToNode(hasTestTag("runtime_pkg_card_yt-dlp"))
        composeTestRule.onNodeWithTag("runtime_pkg_card_yt-dlp").assertIsDisplayed()
    }

    @Test
    fun runtimeBinaries_ffmpegAndFfprobeAreStatic16KbAligned_andPythonDepsExtractCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = RuntimePaths(context)
        val extractor = com.mediax.downloader.runtime.RuntimeBundleExtractor(context, paths)

        val ffmpegFile = File("src/main/jniLibs/arm64-v8a/libffmpeg.so")
        val ffprobeFile = File("src/main/jniLibs/arm64-v8a/libffprobe.so")
        val qjsFile = File("src/main/jniLibs/arm64-v8a/libqjs.so")
        val pythonExeFile = File("src/main/jniLibs/arm64-v8a/libpython3.so")
        val pythonZip = File("src/main/jniLibs/arm64-v8a/libpython.zip.so")
        val legacyFfmpegZip = File("src/main/jniLibs/arm64-v8a/libffmpeg.zip.so")

        assertFalse("Legacy libffmpeg.zip.so must be removed", legacyFfmpegZip.exists())
        assertTrue("Expected static libffmpeg.so", ffmpegFile.exists())
        assertTrue("Expected static libffprobe.so", ffprobeFile.exists())
        assertTrue("Expected libqjs.so", qjsFile.exists())
        assertTrue("Expected libpython3.so", pythonExeFile.exists())
        assertTrue("Expected real libpython.zip.so", pythonZip.exists())

        listOf(ffmpegFile, ffprobeFile, qjsFile).forEach { bin ->
            val insp = RuntimeBinaryValidator.inspectBinary(bin, computeHash = false)
            assertEquals("ELF format for ${bin.name}", com.mediax.downloader.runtime.BinaryFormat.ELF, insp.format)
            assertEquals("arm64-v8a ABI for ${bin.name}", "arm64-v8a", insp.architecture)
            assertTrue("PIE ET_DYN for ${bin.name}", insp.isPieOrShared)
            assertEquals("/system/bin/linker64", insp.elfInterpreter)
            assertEquals("Android Bionic compatible for ${bin.name}", true, insp.isAndroidBionicCompatible)
            assertEquals("16KB page aligned for ${bin.name}", true, insp.is16KbPageAligned)
            assertEquals("Self-contained system libs only for ${bin.name}: ${insp.neededLibraries}", true, insp.isSelfContainedSystemOnly)
            assertFalse("${bin.name} must not depend on libavdevice.so.61", insp.neededLibraries.contains("libavdevice.so.61"))
            if (bin.name != "libqjs.so") {
                assertTrue("${bin.name} must not have Termux RUNPATH: ${insp.runpath}", insp.runpath?.contains("com.termux") != true)
            }
            assertTrue("Missing deps for ${bin.name}", RuntimeBinaryValidator.findMissingDependencies(insp.neededLibraries, emptyList()).isEmpty())
        }

        val pyInsp = RuntimeBinaryValidator.inspectBinary(pythonExeFile, computeHash = false)
        assertEquals("/system/bin/linker64", pyInsp.elfInterpreter)
        assertEquals(true, pyInsp.is16KbPageAligned)
        assertTrue("libpython3.so must report missing deps without extracted dir",
            RuntimeBinaryValidator.findMissingDependencies(pyInsp.neededLibraries, emptyList()).contains("libandroid-support.so"))

        val pyOut = File(paths.tempDir, "test_extract_py").apply { deleteRecursively(); mkdirs() }
        try {
            val (pyFiles, pyLinks) = extractor.extractZipWithSymlinks(pythonZip, pyOut)
            assertTrue("Expected Python files > 800, got $pyFiles", pyFiles > 800)
            assertTrue("Expected Python symlinks > 30, got $pyLinks", pyLinks > 30)
            val pyLibDir = File(pyOut, "usr/lib")
            assertTrue("libandroid-support.so must exist", File(pyLibDir, "libandroid-support.so").exists())
            assertTrue("libpython3.12.so.1.0 must exist", File(pyLibDir, "libpython3.12.so.1.0").exists())
            assertTrue("usr/etc/tls/cert.pem must exist", File(pyOut, "usr/etc/tls/cert.pem").exists())
            val unresolvedPy = RuntimeBinaryValidator.findMissingDependencies(pyInsp.neededLibraries, listOf(pyLibDir))
            assertTrue("All libpython3.so deps must resolve in usr/lib, unresolved=$unresolvedPy", unresolvedPy.isEmpty())
        } finally {
            pyOut.deleteRecursively()
        }

        assertEquals(listOf("-hide_banner", "-encoders"), com.mediax.downloader.runtime.RuntimeProcessEngine.buildEncodersArgs())
        assertEquals(listOf("-hide_banner", "-decoders"), com.mediax.downloader.runtime.RuntimeProcessEngine.buildDecodersArgs())
        assertEquals(listOf("-hide_banner", "-formats"), com.mediax.downloader.runtime.RuntimeProcessEngine.buildFormatsArgs())
        val compressArgs = com.mediax.downloader.runtime.RuntimeProcessEngine.buildCompressArgs("/in.mp4", "/out.mp4")
        assertTrue("Default LGPL compress codec should be mpeg4", compressArgs.contains("mpeg4"))
        assertFalse("Default compress args must not require GPL libx264", compressArgs.contains("libx264"))
    }

    @Test
    fun executionRuntimePreference_persistsSwitchBetweenTermuxAndNative() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = MediaXPreferences(context)
        prefs.setExecutionRuntimeMode(ExecutionRuntimeMode.TERMUX)
        assertEquals(ExecutionRuntimeMode.TERMUX, prefs.executionRuntimeMode.first())

        prefs.setExecutionRuntimeMode(ExecutionRuntimeMode.NATIVE)
        assertEquals(ExecutionRuntimeMode.NATIVE, prefs.executionRuntimeMode.first())

        prefs.setExecutionRuntimeMode(ExecutionRuntimeMode.TERMUX)
        assertEquals(ExecutionRuntimeMode.TERMUX, prefs.executionRuntimeMode.first())
    }

    @Test
    fun nativeRuntimeMediaEngine_buildsSafeArgsForMetadataVideoAndAudio() {
        val metaArgs = NativeRuntimeMediaEngine.buildMetadataArgs(
            ytDlpPath = "/files/runtime/packages/yt-dlp",
            targetUrl = "https://example.com/watch?v=1",
            ffmpegPath = "/native/libffmpeg.so",
            qjsPath = "/native/libqjs.so",
            refererUrl = "https://example.com/"
        )
        assertTrue(metaArgs.contains("--dump-single-json"))
        assertTrue(metaArgs.contains("--ffmpeg-location"))
        assertTrue(metaArgs.contains("/native/libffmpeg.so"))
        assertTrue(metaArgs.contains("--js-runtimes"))
        assertTrue(metaArgs.contains("quickjs:/native/libqjs.so"))
        assertTrue(metaArgs.contains("--referer"))
        assertEquals("--", metaArgs[metaArgs.size - 2])
        assertEquals("https://example.com/watch?v=1", metaArgs.last())

        val videoArgs = NativeRuntimeMediaEngine.buildDownloadArgs(
            ytDlpPath = "/files/runtime/packages/yt-dlp",
            targetUrl = "https://example.com/v",
            formatSelector = "bv[height<=2160]+ba/best",
            targetExtension = "mp4",
            streamMode = "VIDEO_AUDIO",
            outputTemplate = "/tmp/media.%(ext)s",
            ffmpegPath = "/native/libffmpeg.so",
            qjsPath = "/native/libqjs.so"
        )
        assertTrue(videoArgs.contains("--newline"))
        assertTrue(videoArgs.contains("--progress"))
        assertTrue(videoArgs.contains("-f"))
        assertTrue(videoArgs.contains("bv[height<=2160]+ba/best"))
        assertTrue(videoArgs.contains("--merge-output-format"))
        assertTrue(videoArgs.contains("mp4"))

        val audioArgs = NativeRuntimeMediaEngine.buildDownloadArgs(
            ytDlpPath = "/files/runtime/packages/yt-dlp",
            targetUrl = "https://example.com/a",
            formatSelector = "ba/best",
            targetExtension = "m4a",
            streamMode = "AUDIO_ONLY",
            outputTemplate = "/tmp/media.%(ext)s"
        )
        assertTrue(audioArgs.contains("-x"))
        assertTrue(audioArgs.contains("--audio-format"))
        assertTrue(audioArgs.contains("m4a"))
    }

    @Test
    fun runtimeModeSwitcher_displaysAndSwitchesOnHomeAndEngines() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_screen_list").performScrollToNode(hasTestTag("home_runtime_switch_native"))
        composeTestRule.onNodeWithTag("home_runtime_switch_native").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_runtime_switch_native").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("nav_tab_engines").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("engine_runtime_switcher_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("engine_runtime_switch_termux").assertIsDisplayed()
        composeTestRule.onNodeWithTag("engine_runtime_switch_native").assertIsDisplayed()
        composeTestRule.onNodeWithTag("engine_runtime_switch_termux").performClick()
        composeTestRule.waitForIdle()
    }
}

