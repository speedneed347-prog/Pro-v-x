package com.mediax.downloader.runtime

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mediax.downloader.domain.ExecutionRuntimeMode
import com.mediax.downloader.ui.components.RuntimeModeSwitcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RuntimeManagerScreen(
    onBack: () -> Unit,
    runtimeViewModel: RuntimeManagerViewModel = viewModel()
) {
    BackHandler { onBack() }

    val state by runtimeViewModel.uiState.collectAsStateWithLifecycle()
    val executionRuntimeMode by runtimeViewModel.executionRuntimeMode.collectAsStateWithLifecycle()
    var pendingUninstall by remember { mutableStateOf<RuntimePackageRecord?>(null) }

    LaunchedEffect(Unit) {
        runtimeViewModel.refresh()
    }

    pendingUninstall?.let { pkg ->
        AlertDialog(
            onDismissRequest = { pendingUninstall = null },
            title = { Text("Remove ${pkg.packageId.displayName}?") },
            text = {
                Text("This removes ${pkg.packageId.displayName} from private runtime storage (files/runtime/packages/). Existing media library files are untouched.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        runtimeViewModel.uninstall(pkg.packageId)
                        pendingUninstall = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_uninstall_runtime_pkg")
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingUninstall = null }) { Text("Cancel") }
            }
        )
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("runtime_manager_screen"),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp)
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("runtime_back_button")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Native Runtime Manager",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${state.environment.primaryAbi} • API ${state.environment.androidSdkInt} • extractNativeLibs=${state.environment.extractNativeLibsEnabled}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (state.isBusy || state.activeProcesses.isNotEmpty()) {
                    IconButton(
                        onClick = runtimeViewModel::cancelActiveOperation,
                        modifier = Modifier.testTag("runtime_cancel_button")
                    ) {
                        Icon(
                            Icons.Rounded.Cancel,
                            contentDescription = "Cancel operation",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    IconButton(
                        onClick = runtimeViewModel::refresh,
                        modifier = Modifier.testTag("runtime_refresh_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh runtime status")
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp)
                    .testTag("runtime_manager_list"),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Status & Core Actions
                item {
                    RuntimeOverviewCard(
                        state = state,
                        executionRuntimeMode = executionRuntimeMode,
                        onExecutionRuntimeModeChange = runtimeViewModel::setExecutionRuntimeMode,
                        onVerifyRuntime = runtimeViewModel::verifyAll,
                        onRepair = runtimeViewModel::repairRuntime,
                        onCheckGitHub = runtimeViewModel::checkGitHubConnection,
                        onCheckCompatibility = runtimeViewModel::checkBinaryCompatibility,
                        onUpdateYtDlp = runtimeViewModel::updateAll
                    )
                }

                // Android 15 Native Architecture Notice
                item {
                    CompatibilityNoticeCard(env = state.environment)
                }

                // GitHub DNS & HTTPS Diagnostics Report (when checked)
                state.githubReport?.let { report ->
                    item {
                        GitHubConnectionReportCard(report = report)
                    }
                }

                // ELF & ABI Compatibility Report (when checked)
                state.compatibilityReport?.let { report ->
                    item {
                        BinaryCompatibilityReportCard(report = report)
                    }
                }

                // Packages header
                item {
                    Text(
                        text = "Runtime Components",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Component Cards (FFmpeg, FFprobe, Python, yt-dlp)
                items(state.packages, key = { it.packageId.id }) { pkg ->
                    RuntimePackageCard(
                        record = pkg,
                        primaryAbi = state.environment.primaryAbi,
                        isGlobalBusy = state.isBusy,
                        onDownloadOrUpdate = { runtimeViewModel.installOrUpdate(pkg.packageId) },
                        onVerify = { runtimeViewModel.verifyPackage(pkg.packageId) },
                        onCheckCompatibility = runtimeViewModel::checkBinaryCompatibility,
                        onProbe = { runtimeViewModel.runVersionProbe(pkg.packageId) },
                        onUninstall = { pendingUninstall = pkg }
                    )
                }

                // Storage & Directory Layout
                item {
                    DirectoryLayoutCard(
                        env = state.environment,
                        storage = state.storageStats
                    )
                }

                // Active Processes
                if (state.activeProcesses.isNotEmpty()) {
                    item {
                        Text(
                            text = "Active Processes",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    items(state.activeProcesses, key = { it.jobId }) { proc ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(proc.label, style = MaterialTheme.typography.labelLarge)
                                    if (proc.lastOutputLine.isNotBlank()) {
                                        Text(
                                            proc.lastOutputLine,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Persistent Logs
                item {
                    Text(
                        text = "Runtime Execution Logs",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (state.logs.isEmpty()) {
                    item {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "No runtime events logged yet. Run Verify Runtime, Check GitHub Connection, or Check Binary Compatibility.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                } else {
                    itemsIndexed(state.logs.take(30), key = { index, it -> "log_${index}_${it.timestampMs}_${it.tag}" }) { _, log ->
                        RuntimeLogRow(log)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuntimeOverviewCard(
    state: RuntimeUiState,
    executionRuntimeMode: ExecutionRuntimeMode,
    onExecutionRuntimeModeChange: (ExecutionRuntimeMode) -> Unit,
    onVerifyRuntime: () -> Unit,
    onRepair: () -> Unit,
    onCheckGitHub: () -> Unit,
    onCheckCompatibility: () -> Unit,
    onUpdateYtDlp: () -> Unit
) {
    val accent = when (state.overallStatus) {
        RuntimeOverallStatus.READY -> MaterialTheme.colorScheme.secondary
        RuntimeOverallStatus.PARTIAL -> MaterialTheme.colorScheme.primary
        RuntimeOverallStatus.WORKING -> MaterialTheme.colorScheme.primary
        RuntimeOverallStatus.MISSING_BUNDLE -> MaterialTheme.colorScheme.tertiary
        RuntimeOverallStatus.NETWORK_ERROR,
        RuntimeOverallStatus.VERIFICATION_FAILED -> MaterialTheme.colorScheme.error
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("runtime_overview_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Memory, contentDescription = null, tint = accent, modifier = Modifier.size(26.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Status: ${state.overallStatus.label}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = accent
                    )
                    Text(
                        text = "Storage: ${formatBytes(state.storageStats.totalBytes)} • Free: ${formatBytes(state.environment.availableStorageBytes)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (state.isBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
                }
            }

            Text(
                text = "Active Downloader Runtime: ${executionRuntimeMode.label}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            RuntimeModeSwitcher(
                selectedMode = executionRuntimeMode,
                onModeSelected = onExecutionRuntimeModeChange,
                testTagPrefix = "runtime_manager_switch"
            )

            state.activeOperationLabel?.let { op ->
                Text(op, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            state.lastMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onVerifyRuntime,
                    enabled = !state.isBusy,
                    modifier = Modifier.testTag("runtime_verify_all_button")
                ) {
                    Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Verify Runtime")
                }
                FilledTonalButton(
                    onClick = onRepair,
                    enabled = !state.isBusy,
                    modifier = Modifier.testTag("runtime_repair_button")
                ) {
                    Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Repair Runtime")
                }
                OutlinedButton(
                    onClick = onCheckGitHub,
                    enabled = !state.isBusy,
                    modifier = Modifier.testTag("runtime_check_github_button")
                ) {
                    Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Check GitHub Connection")
                }
                OutlinedButton(
                    onClick = onCheckCompatibility,
                    enabled = !state.isBusy,
                    modifier = Modifier.testTag("runtime_check_compat_button")
                ) {
                    Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Check Binary Compatibility")
                }
                OutlinedButton(
                    onClick = onUpdateYtDlp,
                    enabled = !state.isBusy,
                    modifier = Modifier.testTag("runtime_update_all_button")
                ) {
                    Icon(Icons.Rounded.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Check yt-dlp Release")
                }
            }
        }
    }
}

@Composable
private fun CompatibilityNoticeCard(env: RuntimeEnvironmentInfo) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("runtime_compatibility_card")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (env.isFilesDirExecRestrictedByOs) Icons.Rounded.WarningAmber else Icons.Rounded.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(20.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Android 15 Native Architecture (API ${env.androidSdkInt}, targetSdk ${env.targetSdkInt})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Native CLI executables (FFmpeg, FFprobe, Python) must be genuine Android Bionic ${env.primaryAbi} PIE binaries bundled under app/src/main/jniLibs/${env.primaryAbi}/lib*.so (extractNativeLibs=${env.extractNativeLibsEnabled}) and invoked via ProcessBuilder — never System.loadLibrary() or downloaded into files/runtime/bin/. Only pure-Python packages like yt-dlp are downloadable into private storage, and updating native executables requires an updated APK.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun GitHubConnectionReportCard(report: GitHubConnectionReport) {
    val accent = if (report.isHealthy) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("runtime_github_report_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (report.isHealthy) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (report.isHealthy) "GitHub API Reachable" else "GitHub Connection Issue",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
            }
            Text(
                text = "INTERNET perm: ${if (report.hasInternetPermission) "OK" else "MISSING"} • Network: ${report.activeTransport} (validated=${report.hasValidatedInternet})",
                style = MaterialTheme.typography.labelSmall
            )
            Text(
                text = "System DNS: ${if (report.systemDnsResolved) "OK (${report.systemDnsAddresses.joinToString()})" else "FAIL (${report.systemDnsError ?: "unknown"})"}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace
            )
            if (report.dohFallbackAttempted) {
                Text(
                    text = "DoH Fallback: ${if (report.dohFallbackResolved) "OK (${report.dohAddresses.joinToString()})" else "FAIL (${report.dohError ?: "no record"})"}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
            }
            Text(
                text = "HTTPS: ${if (report.httpsReachable) "HTTP ${report.httpStatusCode} • ${report.tlsProtocol ?: "TLS"} • ${report.latencyMs}ms" else "UNREACHABLE"}" +
                    (report.rateLimitRemaining?.let { " • rate-limit=$it" } ?: ""),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace
            )
            report.latestYtDlpVersion?.let {
                Text("Latest yt-dlp release: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
            }
            report.errorSummary?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (report.recommendation.isNotBlank()) {
                Text(report.recommendation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun BinaryCompatibilityReportCard(report: BinaryCompatibilityReport) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("runtime_compat_report_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Binary Compatibility Report", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            Text(
                text = "ABIs: ${report.deviceAbis.joinToString()} • extractNativeLibs=${report.extractNativeLibsEnabled}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = report.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            report.entries.forEach { entry ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "${entry.packageId.displayName}: ${if (entry.isCompatible) "VERIFIED" else if (entry.isPresent) "INCOMPATIBLE" else "MISSING FROM APK"}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (entry.isCompatible) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                        )
                        Text("Format: ${entry.formatDetail}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                        Text("ABI: ${entry.abiDetail} • Libc: ${entry.libcDetail}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                        Text("Page Align: ${entry.pageAlignmentDetail} • exec=${entry.executablePermissionOk}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                        entry.versionOutput?.let {
                            Text("Output: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                        }
                        entry.issueSummary?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuntimePackageCard(
    record: RuntimePackageRecord,
    primaryAbi: String,
    isGlobalBusy: Boolean,
    onDownloadOrUpdate: () -> Unit,
    onVerify: () -> Unit,
    onCheckCompatibility: () -> Unit,
    onProbe: () -> Unit,
    onUninstall: () -> Unit
) {
    val badgeColor = when (record.status) {
        RuntimePackageStatus.INSTALLED -> MaterialTheme.colorScheme.secondary
        RuntimePackageStatus.APK_BUNDLE_AVAILABLE,
        RuntimePackageStatus.STAGED_NEEDS_PYTHON,
        RuntimePackageStatus.DOWNLOADING,
        RuntimePackageStatus.VERIFYING -> MaterialTheme.colorScheme.primary
        RuntimePackageStatus.MISSING_FROM_APK,
        RuntimePackageStatus.UPDATE_REQUIRED -> MaterialTheme.colorScheme.tertiary
        RuntimePackageStatus.VERIFICATION_FAILED,
        RuntimePackageStatus.NETWORK_ERROR,
        RuntimePackageStatus.MISSING -> MaterialTheme.colorScheme.error
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("runtime_pkg_card_${record.packageId.id}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = record.packageId.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = record.packageId.componentKind.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = record.packageId.roleDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = badgeColor.copy(alpha = 0.14f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        when (record.status) {
                            RuntimePackageStatus.INSTALLED -> Icon(Icons.Rounded.CheckCircle, null, tint = badgeColor, modifier = Modifier.size(13.dp))
                            RuntimePackageStatus.VERIFICATION_FAILED,
                            RuntimePackageStatus.NETWORK_ERROR -> Icon(Icons.Rounded.ErrorOutline, null, tint = badgeColor, modifier = Modifier.size(13.dp))
                            else -> Unit
                        }
                        if (record.status == RuntimePackageStatus.INSTALLED ||
                            record.status == RuntimePackageStatus.VERIFICATION_FAILED ||
                            record.status == RuntimePackageStatus.NETWORK_ERROR
                        ) {
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            text = record.status.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColor
                        )
                    }
                }
            }

            if (record.downloadProgress != null) {
                LinearProgressIndicator(
                    progress = { record.downloadProgress },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Version: ${record.installedVersion ?: "Not installed"}" +
                        (record.sizeBytes.takeIf { it > 0 }?.let { " • Size: ${formatBytes(it)}" } ?: ""),
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    text = "Arch: ${record.architecture ?: "Unknown"} • SHA-256: " +
                        (record.sha256?.take(16)?.let { "$it..." + if (record.sha256Verified) " (verified)" else "" } ?: "—"),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (record.packageId.componentKind == RuntimeComponentKind.APK_BUNDLED_NATIVE) {
                    Text(
                        text = "Expected APK path: app/src/main/jniLibs/$primaryAbi/${record.packageId.bundledLibName}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (record.lastUpdatedMs > 0L) {
                    Text(
                        text = "Last updated: ${formatDateTime(record.lastUpdatedMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            record.diagnosticMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (record.status == RuntimePackageStatus.NETWORK_ERROR ||
                        record.status == RuntimePackageStatus.VERIFICATION_FAILED
                    ) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (record.packageId.componentKind == RuntimeComponentKind.DOWNLOADABLE_PYTHON_PACKAGE) {
                    Button(
                        onClick = onDownloadOrUpdate,
                        enabled = !isGlobalBusy,
                        modifier = Modifier.testTag("runtime_install_${record.packageId.id}_button")
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (record.installedVersion != null) "Update yt-dlp" else "Download yt-dlp")
                    }
                } else if (!record.isBundledInApk) {
                    OutlinedButton(
                        onClick = onCheckCompatibility,
                        enabled = !isGlobalBusy,
                        modifier = Modifier.testTag("runtime_compat_${record.packageId.id}_button")
                    ) {
                        Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Check APK Bundle")
                    }
                }

                OutlinedButton(
                    onClick = onVerify,
                    enabled = !isGlobalBusy,
                    modifier = Modifier.testTag("runtime_verify_${record.packageId.id}_button")
                ) {
                    Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Verify")
                }

                if (record.isBundledInApk || (record.packageId == RuntimePackageId.YTDLP && record.isExecutable)) {
                    OutlinedButton(
                        onClick = onProbe,
                        enabled = !isGlobalBusy
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Probe")
                    }
                }

                if (!record.isBundledInApk && record.resolvedPath != null) {
                    OutlinedButton(
                        onClick = onUninstall,
                        enabled = !isGlobalBusy,
                        modifier = Modifier.testTag("runtime_uninstall_${record.packageId.id}_button")
                    ) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Remove", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectoryLayoutCard(
    env: RuntimeEnvironmentInfo,
    storage: RuntimeStorageStats
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Runtime Paths & Storage", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            Text(
                text = "nativeLibraryDir: ${env.nativeLibraryDir}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "privateRuntime: ${env.runtimeRootPath}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "bin: ${formatBytes(storage.binBytes)} • lib: ${formatBytes(storage.libBytes)} • packages: ${formatBytes(storage.packagesBytes)} • config: ${formatBytes(storage.configBytes)}",
                style = MaterialTheme.typography.labelSmall
            )
            Text(
                text = "logs: ${formatBytes(storage.logsBytes)} • temp: ${formatBytes(storage.tempBytes)} • downloads: ${formatBytes(storage.downloadsBytes)} • manifests: ${formatBytes(storage.manifestsBytes)}",
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun RuntimeLogRow(log: RuntimeLogEntry) {
    val levelColor = when (log.level.uppercase()) {
        "ERROR" -> MaterialTheme.colorScheme.error
        "WARN" -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.secondary
    }
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${log.level} • ${log.tag}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = levelColor
                )
                if (log.timestampMs > 0L) {
                    Text(
                        text = formatDateTime(log.timestampMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                text = log.message,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}

private fun formatDateTime(ms: Long): String {
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))
}
