package com.mediax.browser.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mediax.browser.data.BrowserDownloadEntity
import com.mediax.browser.domain.BROWSER_HOME_URL
import com.mediax.browser.domain.BrowserDownloadStatus
import com.mediax.browser.domain.BrowserSettings
import com.mediax.browser.domain.BrowserThemeMode
import com.mediax.browser.domain.ClearDataOptions
import com.mediax.browser.domain.SearchEngine
import java.util.Locale

@Composable
fun BrowserDownloadsSheet(
    downloads: List<BrowserDownloadEntity>,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
    onBuildOpenIntent: (BrowserDownloadEntity) -> Intent?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("browser_downloads_sheet"),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Downloads (${downloads.size})",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 4.dp)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close Downloads")
                }
            }

            if (downloads.isEmpty()) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Rounded.Download,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("No browser downloads", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Files downloaded from websites appear here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(downloads, key = { it.id }) { dl ->
                        val status = runCatching { BrowserDownloadStatus.valueOf(dl.status) }
                            .getOrDefault(BrowserDownloadStatus.FAILED)
                        val progress = if (dl.totalBytes > 0L) {
                            (dl.downloadedBytes.toFloat() / dl.totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else null

                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            dl.fileName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = buildString {
                                                append(status.name)
                                                append(" • ")
                                                append(formatBytes(dl.downloadedBytes))
                                                if (dl.totalBytes > 0L) {
                                                    append(" / ")
                                                    append(formatBytes(dl.totalBytes))
                                                }
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (!dl.errorMessage.isNullOrBlank()) {
                                            Text(
                                                dl.errorMessage,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }

                                    when (status) {
                                        BrowserDownloadStatus.DOWNLOADING, BrowserDownloadStatus.QUEUED -> {
                                            IconButton(onClick = { onPause(dl.id) }) {
                                                Icon(Icons.Rounded.Pause, contentDescription = "Pause download")
                                            }
                                            IconButton(onClick = { onCancel(dl.id) }) {
                                                Icon(Icons.Rounded.Close, contentDescription = "Cancel download")
                                            }
                                        }
                                        BrowserDownloadStatus.PAUSED -> {
                                            IconButton(onClick = { onResume(dl.id) }) {
                                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume download")
                                            }
                                            IconButton(onClick = { onDelete(dl.id) }) {
                                                Icon(Icons.Rounded.Delete, contentDescription = "Delete download")
                                            }
                                        }
                                        BrowserDownloadStatus.COMPLETED -> {
                                            IconButton(
                                                onClick = {
                                                    val intent = onBuildOpenIntent(dl)
                                                    if (intent != null) {
                                                        runCatching { context.startActivity(intent) }
                                                    }
                                                }
                                            ) {
                                                Icon(Icons.Rounded.OpenInNew, contentDescription = "Open file")
                                            }
                                            IconButton(onClick = { onDelete(dl.id) }) {
                                                Icon(Icons.Rounded.Delete, contentDescription = "Delete download")
                                            }
                                        }
                                        BrowserDownloadStatus.FAILED, BrowserDownloadStatus.CANCELLED -> {
                                            IconButton(onClick = { onResume(dl.id) }) {
                                                Icon(Icons.Rounded.Refresh, contentDescription = "Retry download")
                                            }
                                            IconButton(onClick = { onDelete(dl.id) }) {
                                                Icon(Icons.Rounded.Delete, contentDescription = "Delete download")
                                            }
                                        }
                                    }
                                }
                                if (status == BrowserDownloadStatus.DOWNLOADING || status == BrowserDownloadStatus.PAUSED) {
                                    Spacer(Modifier.height(8.dp))
                                    if (progress != null) {
                                        LinearProgressIndicator(
                                            progress = { progress },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    } else {
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BrowserSettingsSheet(
    settings: BrowserSettings,
    onUpdateSettings: ((BrowserSettings) -> BrowserSettings) -> Unit,
    onClearData: (ClearDataOptions) -> Unit,
    onDismiss: () -> Unit
) {
    var homepageDraft by remember(settings.homepageUrl) {
        mutableStateOf(if (settings.homepageUrl == BROWSER_HOME_URL) "" else settings.homepageUrl)
    }
    var showClearDialog by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("browser_settings_sheet"),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Browser Settings",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 4.dp)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close Settings")
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Search Engine
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("Default Search Engine", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(10.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(SearchEngine.entries) { engine ->
                                    FilterChip(
                                        selected = settings.defaultSearchEngine == engine,
                                        onClick = { onUpdateSettings { it.copy(defaultSearchEngine = engine) } },
                                        label = { Text(engine.displayName) },
                                        modifier = Modifier.testTag("settings_engine_${engine.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }

                // Theme & Font Size
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("Appearance", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                BrowserThemeMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = settings.themeMode == mode,
                                        onClick = { onUpdateSettings { it.copy(themeMode = mode) } },
                                        label = { Text(mode.label) },
                                        modifier = Modifier.testTag("settings_theme_${mode.name.lowercase()}")
                                    )
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "Font Size: ${settings.fontSizePercent}%",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Slider(
                                value = settings.fontSizePercent.toFloat(),
                                onValueChange = { v ->
                                    onUpdateSettings { it.copy(fontSizePercent = v.toInt()) }
                                },
                                valueRange = 75f..150f,
                                steps = 14
                            )
                        }
                    }
                }

                // Homepage
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("Custom Homepage", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = homepageDraft,
                                onValueChange = { homepageDraft = it },
                                placeholder = { Text("Leave blank for ShieldX Start Page") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        val clean = homepageDraft.trim()
                                        val target = if (clean.isEmpty()) BROWSER_HOME_URL
                                        else if (clean.startsWith("http://") || clean.startsWith("https://")) clean
                                        else "https://$clean"
                                        onUpdateSettings { it.copy(homepageUrl = target) }
                                    }
                                ) { Text("Save Homepage") }
                                TextButton(
                                    onClick = {
                                        homepageDraft = ""
                                        onUpdateSettings { it.copy(homepageUrl = BROWSER_HOME_URL) }
                                    }
                                ) { Text("Reset") }
                            }
                        }
                    }
                }

                // Privacy & Browsing Controls
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(modifier = Modifier.padding(vertical = 6.dp)) {
                            SettingSwitchRow("Ad Blocking", "Block known ad network hosts", settings.blockAds) { v ->
                                onUpdateSettings { it.copy(blockAds = v) }
                            }
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            SettingSwitchRow("Tracker Blocking", "Block analytics & tracking scripts", settings.blockTrackers) { v ->
                                onUpdateSettings { it.copy(blockTrackers = v) }
                            }
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            SettingSwitchRow("Pop-up Blocking", "Prevent unwanted automatic pop-ups", settings.blockPopups) { v ->
                                onUpdateSettings { it.copy(blockPopups = v) }
                            }
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            SettingSwitchRow("Upgrade HTTP to HTTPS", "Prefer encrypted HTTPS connections", settings.httpsOnlyUpgrade) { v ->
                                onUpdateSettings { it.copy(httpsOnlyUpgrade = v) }
                            }
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            SettingSwitchRow("Safe Browsing", "Warn against known malicious sites", settings.safeBrowsingEnabled) { v ->
                                onUpdateSettings { it.copy(safeBrowsingEnabled = v) }
                            }
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            SettingSwitchRow("Desktop Site Default", "Request desktop layout on new tabs", settings.desktopModeDefault) { v ->
                                onUpdateSettings { it.copy(desktopModeDefault = v) }
                            }
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            SettingSwitchRow("JavaScript", "Required for most modern web apps", settings.javaScriptEnabled) { v ->
                                onUpdateSettings { it.copy(javaScriptEnabled = v) }
                            }
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            SettingSwitchRow("Cookies", "Allow sites to keep you signed in", settings.cookiesEnabled) { v ->
                                onUpdateSettings { it.copy(cookiesEnabled = v) }
                            }
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            SettingSwitchRow("Third-Party Cookies", "Allow cross-site cookies", settings.thirdPartyCookiesEnabled) { v ->
                                onUpdateSettings { it.copy(thirdPartyCookiesEnabled = v) }
                            }
                        }
                    }
                }

                // Clear Data
                item {
                    Button(
                        onClick = { showClearDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("open_clear_data_button")
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Clear Browsing Data")
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        ClearDataDialog(
            onConfirm = { options ->
                onClearData(options)
                showClearDialog = false
            },
            onDismiss = { showClearDialog = false }
        )
    }
}

@Composable
fun ClearDataDialog(
    onConfirm: (ClearDataOptions) -> Unit,
    onDismiss: () -> Unit
) {
    var history by remember { mutableStateOf(true) }
    var searchHistory by remember { mutableStateOf(true) }
    var cookies by remember { mutableStateOf(true) }
    var cache by remember { mutableStateOf(true) }
    var siteData by remember { mutableStateOf(true) }
    var downloads by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clear Browsing Data") },
        text = {
            Column {
                CheckRow("Browsing History", history) { history = it }
                CheckRow("Search History", searchHistory) { searchHistory = it }
                CheckRow("Cookies", cookies) { cookies = it }
                CheckRow("Cache & Temp Files", cache) { cache = it }
                CheckRow("Website Data & Per-Site Rules", siteData) { siteData = it }
                CheckRow("Download History", downloads) { downloads = it }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        ClearDataOptions(
                            history = history,
                            searchHistory = searchHistory,
                            cookies = cookies,
                            cache = cache,
                            siteData = siteData,
                            downloadsHistory = downloads
                        )
                    )
                }
            ) { Text("Clear Data") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}
