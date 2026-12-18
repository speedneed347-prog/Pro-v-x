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
import com.mediax.downloader.data.MediaXDatabase
import com.mediax.downloader.data.PrivateMediaStorage
import com.mediax.downloader.data.ProcessorTaskEntity
import com.mediax.downloader.domain.ProcessorCategory
import com.mediax.downloader.domain.ProcessorStatus
import com.mediax.downloader.termux.TermuxConnectionManager
import com.mediax.downloader.termux.TermuxConstants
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
}
