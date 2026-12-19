package com.vaanidub.app

import android.app.Application
import com.vaanidub.app.ai.pipeline.DubbingPipelineOrchestrator
import com.vaanidub.app.data.local.DubbingDatabase
import com.vaanidub.app.data.local.DubbingRepository
import com.vaanidub.app.data.local.UserPreferencesRepository
import com.vaanidub.app.data.models.ModelDownloadManager
import com.vaanidub.app.data.models.ModelStorageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class VaaniDubApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: DubbingDatabase
        private set
    lateinit var repository: DubbingRepository
        private set
    lateinit var preferences: UserPreferencesRepository
        private set
    lateinit var modelStorage: ModelStorageManager
        private set
    lateinit var modelDownloader: ModelDownloadManager
        private set
    lateinit var orchestrator: DubbingPipelineOrchestrator
        private set

    override fun onCreate() {
        super.onCreate()
        database = DubbingDatabase.getInstance(this)
        repository = DubbingRepository(database)
        preferences = UserPreferencesRepository(this)
        modelStorage = ModelStorageManager(this)
        modelDownloader = ModelDownloadManager(modelStorage)
        orchestrator = DubbingPipelineOrchestrator(
            appContext = this,
            repository = repository,
            preferences = preferences,
            storageManager = modelStorage
        )
        appScope.launch {
            runCatching { repository.recoverInterruptedProjectsOnStartup() }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::orchestrator.isInitialized) {
            orchestrator.onTrimMemory(level)
        }
    }
}
