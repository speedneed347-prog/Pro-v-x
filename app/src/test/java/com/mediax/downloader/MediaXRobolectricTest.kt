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
import com.mediax.downloader.data.DownloadTaskEntity
import com.mediax.downloader.data.DownloadTaskStatus
import com.mediax.downloader.data.MediaLibraryEntity
import com.mediax.downloader.data.MediaXDatabase
import com.mediax.downloader.data.PrivateMediaStorage
import com.mediax.downloader.data.ProcessorTaskEntity
import com.mediax.downloader.domain.ProcessorCategory
import com.mediax.downloader.domain.ProcessorStatus
import com.mediax.downloader.browser.BrowserAdFilter
import com.mediax.downloader.browser.BrowserUrlUtils
import com.mediax.downloader.browser.ParsedBrowserInput
import com.mediax.downloader.browser.SearchProvider
import com.mediax.downloader.domain.SecurityHashHelper
import com.mediax.downloader.termux.TermuxConnectionManager
import com.mediax.downloader.termux.TermuxConstants
import com.mediax.downloader.util.BraveBrowserHelper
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
        composeTestRule.onNodeWithTag("quick_download_button").assertIsDisplayed()

        // Switch to Page Explorer mode and confirm Explore Page button appears
        composeTestRule.onNodeWithTag("page_explorer_mode_tab").performClick()
        composeTestRule.waitForIdle()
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
}
