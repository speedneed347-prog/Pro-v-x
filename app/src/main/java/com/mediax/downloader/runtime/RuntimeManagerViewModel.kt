package com.mediax.downloader.runtime

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mediax.downloader.MediaXApplication
import com.mediax.downloader.domain.ExecutionRuntimeMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class RuntimeManagerViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as MediaXApplication).container
    private val manager = container.runtimeManager

    val executionRuntimeMode: StateFlow<ExecutionRuntimeMode> = container.preferences.executionRuntimeMode
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ExecutionRuntimeMode.TERMUX
        )

    val uiState: StateFlow<RuntimeUiState> = combine(
        manager.uiState,
        manager.processEngine.runningJobs
    ) { state, running ->
        state.copy(activeProcesses = running.values.sortedBy { it.startedAtMs })
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = manager.uiState.value
    )

    fun setExecutionRuntimeMode(mode: ExecutionRuntimeMode) {
        viewModelScope.launch {
            container.preferences.setExecutionRuntimeMode(mode)
        }
    }

    fun refresh() {
        viewModelScope.launch { manager.refreshState() }
    }

    fun installOrUpdate(pkgId: RuntimePackageId, forceReinstall: Boolean = false) {
        viewModelScope.launch {
            manager.installOrUpdatePackage(pkgId, forceReinstall = forceReinstall)
        }
    }

    fun installInBackground(pkgId: RuntimePackageId) {
        RuntimePackageWorker.enqueue(
            getApplication(),
            RuntimePackageWorker.ACTION_INSTALL,
            pkgId
        )
    }

    fun uninstall(pkgId: RuntimePackageId) {
        viewModelScope.launch { manager.uninstallPackage(pkgId) }
    }

    fun verifyPackage(pkgId: RuntimePackageId) {
        viewModelScope.launch { manager.verifyPackage(pkgId) }
    }

    fun verifyAll() {
        viewModelScope.launch { manager.verifyAll() }
    }

    fun updateAll() {
        viewModelScope.launch { manager.updateAll() }
    }

    fun installDependencies() {
        viewModelScope.launch { manager.installDependencies() }
    }

    fun repairRuntime() {
        viewModelScope.launch { manager.repairRuntime() }
    }

    fun runVersionProbe(pkgId: RuntimePackageId) {
        viewModelScope.launch { manager.runVersionProbe(pkgId) }
    }

    fun checkGitHubConnection() {
        viewModelScope.launch { manager.checkGitHubConnection() }
    }

    fun checkBinaryCompatibility() {
        viewModelScope.launch { manager.checkBinaryCompatibility() }
    }

    fun cancelActiveOperation() {
        manager.cancelActiveDownload()
    }
}
