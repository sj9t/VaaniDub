package com.vaanidub.app.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.vaanidub.app.VaaniDubApp
import com.vaanidub.app.ai.pipeline.PipelineRunMode

/**
 * WorkManager integration for deferred/scheduled offline dubbing jobs when queued.
 */
class DubbingWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val projectId = inputData.getString(KEY_PROJECT_ID) ?: return Result.failure()
        val modeName = inputData.getString(KEY_RUN_MODE) ?: PipelineRunMode.FULL_AUTO.name
        val mode = runCatching { PipelineRunMode.valueOf(modeName) }.getOrDefault(PipelineRunMode.FULL_AUTO)

        val app = applicationContext as VaaniDubApp
        val res = app.orchestrator.runProject(projectId, mode)
        return if (res.isSuccess) Result.success() else Result.retry()
    }

    companion object {
        const val KEY_PROJECT_ID = "project_id"
        const val KEY_RUN_MODE = "run_mode"

        fun enqueue(context: Context, projectId: String, mode: PipelineRunMode) {
            val req = OneTimeWorkRequestBuilder<DubbingWorker>()
                .setInputData(
                    workDataOf(
                        KEY_PROJECT_ID to projectId,
                        KEY_RUN_MODE to mode.name
                    )
                )
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("dub_$projectId", ExistingWorkPolicy.REPLACE, req)
        }
    }
}
