package com.mediax.downloader

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.mediax.downloader.data.MediaXDatabase
import com.mediax.downloader.data.MediaXPreferences
import com.mediax.downloader.data.MediaXRepository
import com.mediax.downloader.data.PrivateMediaStorage
import com.mediax.downloader.player.MediaPlaybackController
import com.mediax.downloader.termux.TermuxConnectionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    val database: MediaXDatabase = Room.databaseBuilder(
        context.applicationContext,
        MediaXDatabase::class.java,
        "mediax_database.db"
    ).addMigrations(MediaXDatabase.MIGRATION_1_2, MediaXDatabase.MIGRATION_2_3)
        .build()

    val termuxManager = TermuxConnectionManager(context.applicationContext)
    val runtimeManager = com.mediax.downloader.runtime.RuntimePackageManager(context.applicationContext)
    val nativeMediaEngine = com.mediax.downloader.runtime.NativeRuntimeMediaEngine(runtimeManager)
    val storage = PrivateMediaStorage(context.applicationContext)
    val preferences = MediaXPreferences(context.applicationContext)
    val repository = MediaXRepository(
        context = context.applicationContext,
        dao = database.mediaXDao(),
        termuxManager = termuxManager,
        storage = storage,
        preferences = preferences,
        nativeMediaEngine = nativeMediaEngine
    )
    val playbackController = MediaPlaybackController(context.applicationContext)
}

class MediaXApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch {
            container.repository.recoverInterruptedOnStartup()
        }
    }
}
