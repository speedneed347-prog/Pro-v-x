package com.mediax.downloader.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.mediax.downloader.data.LibraryMediaType
import com.mediax.downloader.ui.components.MiniAudioPlayerBar
import com.mediax.downloader.browser.InAppBrowserScreen
import com.mediax.downloader.ui.screens.AudioPlayerScreen
import com.mediax.downloader.ui.screens.EngineManagerScreen
import com.mediax.downloader.ui.screens.HomeScreen
import com.mediax.downloader.ui.screens.MediaLibraryScreen
import com.mediax.downloader.ui.screens.VideoPlayerScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest

object MediaXRoutes {
    const val HOME = "home"
    const val BROWSER = "browser"
    const val LIBRARY = "library"
    const val ENGINES = "engines"
    const val VIDEO_PLAYER = "video_player"
    const val AUDIO_PLAYER = "audio_player"
    const val RUNTIME_MANAGER = "runtime_manager"
}

private data class NavTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val topTabs = listOf(
    NavTab(MediaXRoutes.HOME, R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home, "nav_tab_home"),
    NavTab(MediaXRoutes.BROWSER, R.string.nav_browser, Icons.Filled.Public, Icons.Outlined.Public, "nav_tab_browser"),
    NavTab(MediaXRoutes.LIBRARY, R.string.nav_library, Icons.Filled.VideoLibrary, Icons.Outlined.VideoLibrary, "nav_tab_library"),
    NavTab(MediaXRoutes.ENGINES, R.string.nav_engines, Icons.Filled.Build, Icons.Outlined.Build, "nav_tab_engines")
)

@Composable
fun MediaXAppShell(
    viewModel: MediaXViewModel,
    openPlayerTrigger: StateFlow<Int> = remember { MutableStateFlow(0) },
    onRequestRunCommandPermission: () -> Unit
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: MediaXRoutes.HOME
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collectLatest { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val currentPlayingItem by viewModel.playbackController.currentItem.collectAsStateWithLifecycle()
    val isAudioOnlySession by viewModel.playbackController.isAudioOnlySession.collectAsStateWithLifecycle()
    val openPlayerCount by openPlayerTrigger.collectAsStateWithLifecycle()
    val isFullScreenPlayer = currentRoute == MediaXRoutes.VIDEO_PLAYER ||
        currentRoute == MediaXRoutes.AUDIO_PLAYER ||
        currentRoute == MediaXRoutes.RUNTIME_MANAGER

    LaunchedEffect(openPlayerCount) {
        if (openPlayerCount > 0 && currentPlayingItem != null && !isFullScreenPlayer) {
            val targetRoute = if (isAudioOnlySession || currentPlayingItem?.mediaType == LibraryMediaType.AUDIO.name) {
                MediaXRoutes.AUDIO_PLAYER
            } else {
                MediaXRoutes.VIDEO_PLAYER
            }
            navController.navigate(targetRoute) {
                launchSingleTop = true
            }
        }
    }

    fun navigateTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 700.dp && !isFullScreenPlayer

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = if (isFullScreenPlayer) WindowInsets(0, 0, 0, 0) else WindowInsets.statusBars,
            bottomBar = {
                if (!isFullScreenPlayer) {
                    Column {
                        if (currentPlayingItem != null &&
                            (isAudioOnlySession || currentPlayingItem?.mediaType == LibraryMediaType.AUDIO.name)
                        ) {
                            MiniAudioPlayerBar(
                                controller = viewModel.playbackController,
                                onOpenFullPlayer = { navController.navigate(MediaXRoutes.AUDIO_PLAYER) }
                            )
                        }
                        if (!useNavRail) {
                            NavigationBar {
                                topTabs.forEach { tab ->
                                    val selected = currentRoute == tab.route
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { navigateTab(tab.route) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = stringResource(tab.labelRes)
                                            )
                                        },
                                        label = { Text(stringResource(tab.labelRes)) },
                                        modifier = Modifier.testTag(tab.testTag)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail {
                        topTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = MediaXRoutes.HOME,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(MediaXRoutes.HOME) {
                        HomeScreen(
                            viewModel = viewModel,
                            onOpenEngineManager = { navigateTab(MediaXRoutes.ENGINES) }
                        )
                    }
                    composable(MediaXRoutes.BROWSER) {
                        InAppBrowserScreen(
                            onSendUrlToDownloader = { url ->
                                navigateTab(MediaXRoutes.HOME)
                                viewModel.scanSpecificUrl(url)
                            }
                        )
                    }
                    composable(MediaXRoutes.LIBRARY) {
                        MediaLibraryScreen(
                            viewModel = viewModel,
                            onOpenVideoPlayer = { navController.navigate(MediaXRoutes.VIDEO_PLAYER) },
                            onOpenAudioPlayer = { navController.navigate(MediaXRoutes.AUDIO_PLAYER) }
                        )
                    }
                    composable(MediaXRoutes.ENGINES) {
                        EngineManagerScreen(
                            viewModel = viewModel,
                            onRequestRunCommandPermission = onRequestRunCommandPermission,
                            onOpenRuntimeManager = { navController.navigate(MediaXRoutes.RUNTIME_MANAGER) }
                        )
                    }
                    composable(MediaXRoutes.RUNTIME_MANAGER) {
                        com.mediax.downloader.runtime.RuntimeManagerScreen(
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable(MediaXRoutes.VIDEO_PLAYER) {
                        VideoPlayerScreen(
                            controller = viewModel.playbackController,
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable(MediaXRoutes.AUDIO_PLAYER) {
                        AudioPlayerScreen(
                            controller = viewModel.playbackController,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}
