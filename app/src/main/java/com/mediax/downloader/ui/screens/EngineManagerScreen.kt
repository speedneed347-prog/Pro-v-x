package com.mediax.downloader.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.mediax.downloader.domain.CommandLogEntry
import com.mediax.downloader.domain.EngineProbeTarget
import com.mediax.downloader.domain.EngineToolStatus
import com.mediax.downloader.domain.ExecutionRuntimeMode
import com.mediax.downloader.domain.InstallState
import com.mediax.downloader.domain.TermuxEnvironmentStatus
import com.mediax.downloader.ui.MaintenanceType
import com.mediax.downloader.ui.MediaXViewModel
import com.mediax.downloader.ui.components.RuntimeModeSwitcher

@Composable
fun EngineManagerScreen(
    viewModel: MediaXViewModel,
    onRequestRunCommandPermission: () -> Unit,
    onOpenRuntimeManager: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val termuxStatus by viewModel.termuxStatus.collectAsStateWithLifecycle()
    val ytDlpStatus by viewModel.ytDlpStatus.collectAsStateWithLifecycle()
    val ffmpegStatus by viewModel.ffmpegStatus.collectAsStateWithLifecycle()
    val ffprobeStatus by viewModel.ffprobeStatus.collectAsStateWithLifecycle()
    val logs by viewModel.commandLogs.collectAsStateWithLifecycle()
    val pendingMaintenance by viewModel.pendingMaintenance.collectAsStateWithLifecycle()
    val isMaintenanceRunning by viewModel.isMaintenanceRunning.collectAsStateWithLifecycle()
    val executionRuntimeMode by viewModel.executionRuntimeMode.collectAsStateWithLifecycle()
    val runtimeUiState by viewModel.runtimeUiState.collectAsStateWithLifecycle()

    pendingMaintenance?.let { action ->
        AlertDialog(
            onDismissRequest = viewModel::dismissMaintenanceDialog,
            title = { Text(action.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(action.description)
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.background
                    ) {
                        Text(
                            text = action.shellCommand,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = viewModel::confirmMaintenance,
                    modifier = Modifier.testTag("confirm_maintenance_button")
                ) {
                    Text("Authorize & Run")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissMaintenanceDialog) {
                    Text("Cancel")
                }
            }
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .testTag("engine_manager_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.engine_manager_title),
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = if (executionRuntimeMode == ExecutionRuntimeMode.NATIVE) {
                                "Native Runtime • yt-dlp + FFmpeg/FFprobe"
                            } else {
                                "Termux RUN_COMMAND • yt-dlp + FFmpeg/FFprobe"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val isCheckingAny = isMaintenanceRunning ||
                        termuxStatus.isChecking ||
                        ytDlpStatus.state == InstallState.CHECKING ||
                        ffmpegStatus.state == InstallState.CHECKING ||
                        ffprobeStatus.state == InstallState.CHECKING
                    FilledTonalButton(
                        onClick = viewModel::refreshEngineHealth,
                        enabled = !isCheckingAny,
                        modifier = Modifier.testTag("engine_health_check_button")
                    ) {
                        if (isCheckingAny) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Health Check")
                    }
                }
            }

            // Active Execution Runtime Switcher (Termux vs Bundled Native Runtime)
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("engine_runtime_switcher_card")
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.runtime_mode_label),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = executionRuntimeMode.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        RuntimeModeSwitcher(
                            selectedMode = executionRuntimeMode,
                            onModeSelected = viewModel::setExecutionRuntimeMode,
                            testTagPrefix = "engine_runtime_switch"
                        )
                        Text(
                            text = if (executionRuntimeMode == ExecutionRuntimeMode.NATIVE) {
                                stringResource(R.string.runtime_mode_native_desc) + " • Status: ${runtimeUiState.overallStatus.label}"
                            } else {
                                stringResource(R.string.runtime_mode_termux_desc)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Additive Native Runtime Manager Entry Card
            item {
                Card(
                    onClick = onOpenRuntimeManager,
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f)
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("open_runtime_manager_button")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Build,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Native Runtime Manager",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Self-contained private storage runtime, SHA-256 verification & ProcessBuilder engine",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.OpenInNew,
                            contentDescription = "Open Native Runtime Manager",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Termux Backend Status
            item {
                val missingRequiredPackages = !ytDlpStatus.isReady ||
                    !ffmpegStatus.isReady ||
                    !ffprobeStatus.isReady ||
                    !termuxStatus.hasHtmlExtractorPackages
                TermuxBackendCard(
                    status = termuxStatus,
                    missingRequiredPackages = missingRequiredPackages,
                    isMaintenanceRunning = isMaintenanceRunning,
                    onRequestPermission = onRequestRunCommandPermission,
                    onInstallRequiredPackages = {
                        viewModel.requestMaintenance(MaintenanceType.INSTALL_REQUIRED_PACKAGES)
                    },
                    onOpenAppSettings = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)
                        )
                        context.startActivity(intent)
                    },
                    onOpenTermux = viewModel::openTermux
                )
            }

            // External Download Engine (yt-dlp ONLY)
            item {
                Text(
                    text = stringResource(R.string.external_download_engine),
                    style = MaterialTheme.typography.titleLarge
                )
            }
            item {
                EngineToolCard(
                    tool = ytDlpStatus,
                    testTagPrefix = "ytdlp",
                    onHealthCheck = { viewModel.checkEngineTool(EngineProbeTarget.YTDLP) },
                    onUpdate = { viewModel.requestMaintenance(MaintenanceType.UPDATE_YTDLP) },
                    onRepair = { viewModel.requestMaintenance(MaintenanceType.REPAIR_YTDLP) }
                )
            }

            // Media Processing Utilities (FFmpeg & FFprobe)
            item {
                Text(
                    text = stringResource(R.string.media_processing_utilities),
                    style = MaterialTheme.typography.titleLarge
                )
            }
            item {
                EngineToolCard(
                    tool = ffmpegStatus,
                    testTagPrefix = "ffmpeg",
                    onHealthCheck = { viewModel.checkEngineTool(EngineProbeTarget.FFMPEG) },
                    onUpdate = { viewModel.requestMaintenance(MaintenanceType.UPDATE_FFMPEG) },
                    onRepair = { viewModel.requestMaintenance(MaintenanceType.REPAIR_FFMPEG) }
                )
            }
            item {
                EngineToolCard(
                    tool = ffprobeStatus,
                    testTagPrefix = "ffprobe",
                    onHealthCheck = { viewModel.checkEngineTool(EngineProbeTarget.FFPROBE) },
                    onUpdate = { viewModel.requestMaintenance(MaintenanceType.UPDATE_FFMPEG) },
                    onRepair = { viewModel.requestMaintenance(MaintenanceType.REPAIR_FFMPEG) }
                )
            }

            // Installation & Execution Logs
            item {
                Text(
                    text = "Installation & Execution Logs",
                    style = MaterialTheme.typography.titleLarge
                )
            }

            if (logs.isEmpty()) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No Termux command logs recorded yet. Tap Health Check to probe binaries.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            } else {
                items(logs, key = { it.id }) { entry ->
                    LogEntryCard(entry)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TermuxBackendCard(
    status: TermuxEnvironmentStatus,
    missingRequiredPackages: Boolean,
    isMaintenanceRunning: Boolean,
    onRequestPermission: () -> Unit,
    onInstallRequiredPackages: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenTermux: () -> Unit
) {
    val accent = when {
        status.isChecking -> MaterialTheme.colorScheme.primary
        status.isConnected -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.error
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("termux_backend_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (status.isChecking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = accent
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Terminal,
                        contentDescription = "Termux Backend",
                        tint = accent
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Termux Execution Backend", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = when {
                            status.isChecking -> "Probing Termux RUN_COMMAND environment..."
                            status.isConnected -> "Connected (${status.termuxVersionName ?: "Installed"}) • ${status.architecture ?: "unknown arch"}"
                            else -> status.lastProbeError?.message ?: "Disconnected"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = accent
                    )
                }
            }

            val technical = status.lastProbeError?.technicalDetails
            if (!status.isConnected && !technical.isNullOrBlank() && technical != status.lastProbeError?.message) {
                Text(
                    text = technical,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DiagnosticChip("Package", status.isTermuxInstalled)
                DiagnosticChip("RunCommandService", status.isRunCommandServiceAvailable)
                DiagnosticChip("RUN_COMMAND", status.hasRunCommandPermission)
                DiagnosticChip(
                    label = "allow-external-apps",
                    ok = status.allowExternalAppsConfigured == true,
                    indeterminate = status.allowExternalAppsConfigured == null
                )
                if (status.isConnected) {
                    DiagnosticChip(
                        label = "HTML Parser (bs4+requests)",
                        ok = status.hasHtmlExtractorPackages
                    )
                }
            }

            if (!status.hasRunCommandPermission) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onRequestPermission,
                        modifier = Modifier.testTag("grant_termux_permission_button")
                    ) {
                        Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Grant Permission")
                    }
                    OutlinedButton(onClick = onOpenAppSettings) {
                        Text("App Info")
                    }
                }
            } else if (status.isTermuxInstalled) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (status.isConnected) {
                        FilledTonalButton(
                            onClick = onInstallRequiredPackages,
                            enabled = !isMaintenanceRunning && !status.isChecking,
                            modifier = Modifier.testTag("install_required_packages_button")
                        ) {
                            Icon(Icons.Rounded.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                if (missingRequiredPackages) "Install Required Packages"
                                else "Verify All Packages"
                            )
                        }
                    }
                    OutlinedButton(onClick = onOpenTermux) {
                        Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open Termux")
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticChip(
    label: String,
    ok: Boolean,
    indeterminate: Boolean = false
) {
    val color = when {
        indeterminate -> MaterialTheme.colorScheme.onSurfaceVariant
        ok -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.error
    }
    val statusText = when {
        indeterminate -> "UNVERIFIED"
        ok -> "OK"
        else -> "NO"
    }
    Surface(
        shape = MaterialTheme.shapes.small,
        color = color.copy(alpha = 0.14f)
    ) {
        Text(
            text = "$label: $statusText",
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun EngineToolCard(
    tool: EngineToolStatus,
    testTagPrefix: String,
    onHealthCheck: () -> Unit,
    onUpdate: () -> Unit,
    onRepair: () -> Unit
) {
    val statusColor = when (tool.state) {
        InstallState.INSTALLED -> MaterialTheme.colorScheme.secondary
        InstallState.CHECKING -> MaterialTheme.colorScheme.primary
        InstallState.MISSING, InstallState.ERROR -> MaterialTheme.colorScheme.error
        InstallState.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("engine_card_$testTagPrefix"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tool.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = tool.roleLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = statusColor.copy(alpha = 0.14f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (tool.state == InstallState.CHECKING) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = statusColor
                            )
                        } else {
                            Icon(
                                imageVector = if (tool.isReady) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (tool.isReady) "INSTALLED" else tool.state.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor
                        )
                    }
                }
            }

            Text(
                text = "Version: ${tool.version ?: "Not verified"}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Architecture: ${tool.architecture ?: "Unknown"} • Path: ${tool.executablePath ?: "Not found"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            tool.diagnosticMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onHealthCheck,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Check")
                }
                FilledTonalButton(
                    onClick = onUpdate,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("update_${testTagPrefix}_button")
                ) {
                    Icon(Icons.Rounded.SystemUpdate, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Update")
                }
                OutlinedButton(
                    onClick = onRepair,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("repair_${testTagPrefix}_button")
                ) {
                    Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Repair")
                }
            }
        }
    }
}

@Composable
private fun LogEntryCard(entry: CommandLogEntry) {
    val ok = entry.exitCode == 0 && entry.internalErrorCode in listOf(0, -1) && entry.internalErrorMessage.isNullOrBlank()
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(entry.commandTitle, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (entry.internalErrorCode != 0) "exit=${entry.exitCode} err=${entry.internalErrorCode}" else "exit=${entry.exitCode}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (ok) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                )
            }
            if (!entry.internalErrorMessage.isNullOrBlank()) {
                Text(
                    text = entry.internalErrorMessage.take(300),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (entry.stdout.isNotBlank()) {
                Text(
                    text = entry.stdout.take(1200),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (entry.stderr.isNotBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                ) {
                    Text(
                        text = entry.stderr.take(4000),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp)
                    )
                }
            }
        }
    }
}
