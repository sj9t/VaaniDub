package com.vaanidub.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.vaanidub.app.MainActivity
import com.vaanidub.app.VaaniDubApp
import com.vaanidub.app.ai.pipeline.PipelineRunMode
import com.vaanidub.app.domain.model.PipelineStage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class DubbingForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null
    private var observerJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                (application as VaaniDubApp).orchestrator.requestCancelOrPause()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START_PROJECT -> {
                val projectId = intent.getStringExtra(EXTRA_PROJECT_ID) ?: run {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val modeName = intent.getStringExtra(EXTRA_RUN_MODE) ?: PipelineRunMode.FULL_AUTO.name
                val runMode = runCatching { PipelineRunMode.valueOf(modeName) }
                    .getOrDefault(PipelineRunMode.FULL_AUTO)

                startForegroundCompat(buildNotification("Starting offline AI dubbing...", 0))
                startProjectPipeline(projectId, runMode)
            }
            ACTION_START_BATCH -> {
                startForegroundCompat(buildNotification("Starting batch Hindi dubbing queue...", 0))
                startBatchQueue()
            }
        }
        return START_NOT_STICKY
    }

    private fun startProjectPipeline(projectId: String, runMode: PipelineRunMode) {
        val app = application as VaaniDubApp
        activeJob?.cancel()
        observerJob?.cancel()

        observerJob = serviceScope.launch {
            app.orchestrator.runtime.collectLatest { snap ->
                val pct = (snap.overallProgress * 100f).toInt().coerceIn(0, 100)
                val title = "${snap.stage.label} ($pct%)"
                val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildNotification("$title — ${snap.statusDetail}", pct))
            }
        }

        activeJob = serviceScope.launch {
            app.orchestrator.runProject(projectId, runMode)
            observerJob?.cancel()
            stopSelf()
        }
    }

    private fun startBatchQueue() {
        val app = application as VaaniDubApp
        activeJob?.cancel()
        observerJob?.cancel()

        observerJob = serviceScope.launch {
            app.orchestrator.runtime.collectLatest { snap ->
                val pct = (snap.overallProgress * 100f).toInt().coerceIn(0, 100)
                val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildNotification("Batch: ${snap.stage.label} ($pct%)", pct))
            }
        }

        activeJob = serviceScope.launch {
            val queue = app.repository.getBatchQueue()
            for (job in queue) {
                if (job.status == PipelineStage.COMPLETED) continue
                app.repository.upsertBatchJob(job.copy(status = PipelineStage.EXTRACTING_AUDIO, progress = 0.05f))
                val res = app.orchestrator.runProject(job.projectId, PipelineRunMode.FULL_AUTO)
                if (res.isSuccess) {
                    app.repository.upsertBatchJob(job.copy(status = PipelineStage.COMPLETED, progress = 1f))
                } else {
                    val failedStage = if (app.orchestrator.runtime.value.stage == PipelineStage.PAUSED) {
                        PipelineStage.PAUSED
                    } else {
                        PipelineStage.FAILED
                    }
                    app.repository.upsertBatchJob(job.copy(status = failedStage, progress = app.orchestrator.runtime.value.overallProgress))
                    if (failedStage == PipelineStage.PAUSED) break
                }
            }
            observerJob?.cancel()
            stopSelf()
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(text: String, progressPercent: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DubbingForegroundService::class.java).apply { action = ACTION_CANCEL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("VaaniDub Offline AI")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progressPercent, progressPercent == 0)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Pause / Cancel", cancelIntent)
            .build()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "AI Dubbing Pipeline",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "vaanidub_pipeline"
        const val NOTIFICATION_ID = 4101
        const val ACTION_START_PROJECT = "com.vaanidub.action.START_PROJECT"
        const val ACTION_START_BATCH = "com.vaanidub.action.START_BATCH"
        const val ACTION_CANCEL = "com.vaanidub.action.CANCEL"
        const val EXTRA_PROJECT_ID = "extra_project_id"
        const val EXTRA_RUN_MODE = "extra_run_mode"

        fun startProject(context: Context, projectId: String, mode: PipelineRunMode) {
            val intent = Intent(context, DubbingForegroundService::class.java).apply {
                action = ACTION_START_PROJECT
                putExtra(EXTRA_PROJECT_ID, projectId)
                putExtra(EXTRA_RUN_MODE, mode.name)
            }
            context.startForegroundService(intent)
        }

        fun startBatch(context: Context) {
            val intent = Intent(context, DubbingForegroundService::class.java).apply {
                action = ACTION_START_BATCH
            }
            context.startForegroundService(intent)
        }

        fun cancelActive(context: Context) {
            val intent = Intent(context, DubbingForegroundService::class.java).apply {
                action = ACTION_CANCEL
            }
            context.startService(intent)
        }
    }
}
