package com.mediax.downloader.runtime

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.mediax.downloader.MediaXApplication

class RuntimePackageWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val manager = (applicationContext as? MediaXApplication)?.container?.runtimeManager
            ?: return Result.failure()

        val action = inputData.getString(KEY_ACTION) ?: return Result.failure()
        val pkgId = inputData.getString(KEY_PACKAGE_ID)?.let { RuntimePackageId.fromId(it) }

        return try {
            when (action) {
                ACTION_INSTALL -> {
                    if (pkgId != null) {
                        manager.installOrUpdatePackage(pkgId, forceReinstall = false)
                    } else {
                        manager.installDependencies()
                    }
                }
                ACTION_REINSTALL -> {
                    if (pkgId != null) manager.installOrUpdatePackage(pkgId, forceReinstall = true)
                }
                ACTION_UPDATE_ALL -> manager.updateAll()
                ACTION_VERIFY_ALL -> manager.verifyAll()
                ACTION_REPAIR -> manager.repairRuntime()
                ACTION_INSTALL_DEPS -> manager.installDependencies()
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val KEY_ACTION = "runtime_action"
        const val KEY_PACKAGE_ID = "runtime_package_id"

        const val ACTION_INSTALL = "install"
        const val ACTION_REINSTALL = "reinstall"
        const val ACTION_UPDATE_ALL = "update_all"
        const val ACTION_VERIFY_ALL = "verify_all"
        const val ACTION_REPAIR = "repair"
        const val ACTION_INSTALL_DEPS = "install_deps"

        fun enqueue(context: Context, action: String, packageId: RuntimePackageId? = null) {
            val req = OneTimeWorkRequestBuilder<RuntimePackageWorker>()
                .setInputData(
                    workDataOf(
                        KEY_ACTION to action,
                        KEY_PACKAGE_ID to packageId?.id
                    )
                )
                .build()
            val workName = "mediax_runtime_${action}_${packageId?.id ?: "all"}"
            WorkManager.getInstance(context).enqueueUniqueWork(
                workName,
                ExistingWorkPolicy.REPLACE,
                req
            )
        }
    }
}
