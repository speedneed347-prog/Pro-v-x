package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.example.ui.theme.MediaXTheme
import com.mediax.downloader.player.PlaybackService
import com.mediax.downloader.termux.TermuxConstants
import com.mediax.downloader.ui.MediaXAppShell
import com.mediax.downloader.ui.MediaXViewModel
import com.mediax.downloader.ytdlp.UrlValidator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class MainActivity : ComponentActivity() {

    private val viewModel: MediaXViewModel by viewModels()
    private val _openPlayerTrigger = MutableStateFlow(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions()
            ) {
                viewModel.refreshEngineHealth()
            }

            LaunchedEffect(Unit) {
                val toRequest = mutableListOf<String>()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    toRequest.add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (ContextCompat.checkSelfPermission(this@MainActivity, TermuxConstants.PERMISSION_RUN_COMMAND) != PackageManager.PERMISSION_GRANTED) {
                    toRequest.add(TermuxConstants.PERMISSION_RUN_COMMAND)
                }
                if (toRequest.isNotEmpty()) {
                    permissionLauncher.launch(toRequest.toTypedArray())
                } else {
                    viewModel.refreshEngineHealth()
                }
            }

            MediaXTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MediaXAppShell(
                        viewModel = viewModel,
                        openPlayerTrigger = _openPlayerTrigger.asStateFlow(),
                        onRequestRunCommandPermission = {
                            permissionLauncher.launch(arrayOf(TermuxConstants.PERMISSION_RUN_COMMAND))
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(PlaybackService.EXTRA_OPEN_PLAYER, false) == true) {
            intent.removeExtra(PlaybackService.EXTRA_OPEN_PLAYER)
            _openPlayerTrigger.value += 1
        }
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                val extractedUrl = UrlValidator.extractFirstUrl(sharedText)
                viewModel.onUrlInputChanged(extractedUrl)
            }
        }
    }
}
