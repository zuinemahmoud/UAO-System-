package com.example.core.autopilot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.example.core.models.EngineAvailability
import com.example.core.models.ExportFormat
import com.example.core.models.ExportQualityLevel
import com.example.core.storage.UaoStorageManager
import com.example.data.UaoRepository
import com.example.data.db.UaoDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * WorkManager background Autopilot worker so mastering / conversion / DIN workflows
 * survive screen lock or backgrounding on Samsung Galaxy A05s using dataSync foreground service.
 */
class AutopilotWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val trackId = inputData.getLong(KEY_TRACK_ID, -1L)
        if (trackId <= 0L) {
            return Result.failure(workDataOf(KEY_ERROR to "Missing track ID"))
        }

        val goalId = inputData.getString(KEY_GOAL_ID) ?: AutopilotGoal.STREAMING_RELEASE.id
        val levelName = inputData.getString(KEY_LEVEL_NAME) ?: AutomationLevel.AUTO_INTELLIGENT.name
        val exportFormatName = inputData.getString(KEY_EXPORT_FORMAT) ?: ExportFormat.WAV_24.name
        val exportQualityName = inputData.getString(KEY_EXPORT_QUALITY) ?: ExportQualityLevel.VERY_HIGH.name
        val includeFingerprint = inputData.getBoolean(KEY_FINGERPRINT, true)
        val includeWatermark = inputData.getBoolean(KEY_WATERMARK, false)
        val forceRemaster = inputData.getBoolean(KEY_FORCE_REMASTER, false)
        val preserveSr = inputData.getBoolean(KEY_PRESERVE_SR, true)

        val prefs = AutopilotPreferences(
            level = AutomationLevel.entries.firstOrNull { it.name == levelName } ?: AutomationLevel.AUTO_INTELLIGENT,
            goal = AutopilotGoal.entries.firstOrNull { it.id == goalId } ?: AutopilotGoal.STREAMING_RELEASE,
            forceRemaster = forceRemaster,
            includeFingerprint = includeFingerprint,
            includeWatermark = includeWatermark,
            targetExportFormat = ExportFormat.entries.firstOrNull { it.name == exportFormatName } ?: ExportFormat.WAV_24,
            targetExportQuality = ExportQualityLevel.entries.firstOrNull { it.name == exportQualityName } ?: ExportQualityLevel.VERY_HIGH,
            preserveSourceSampleRate = preserveSr
        )

        ensureNotificationChannel(applicationContext)
        try {
            setForeground(createForegroundInfo("Initializing UAO Autopilot…", 0))
        } catch (_: Throwable) {
            // WorkManager headless test driver may run without Android Service binder
        }

        val storage = UaoStorageManager(applicationContext)
        val db = UaoDatabase.getInstance(applicationContext)
        val repo = UaoRepository(db, storage)
        val allTracks = repo.tracksFlow.first()
        val track = allTracks.firstOrNull { it.id == trackId }
            ?: return Result.failure(workDataOf(KEY_ERROR to "Track $trackId not found in library"))

        val thermal = DeviceThermalMonitor.refresh(applicationContext)
        val hw = com.example.core.runtime.HardwareAdaptationEngine.assessDevice(applicationContext)
        val adaptiveLowRam = hw.lowMemory || hw.totalRamMb <= 4608L || hw.availableRamMb < 1200L || thermal.shouldThrottle
        return try {
            val res = AutopilotOrchestrator.runTrackAutopilot(
                repository = repo,
                track = track,
                prefs = prefs,
                allTracks = allTracks,
                availability = EngineAvailability(),
                lowRamMode = adaptiveLowRam,
                controlState = { if (isStopped) PauseControlState.CANCELED else PauseControlState.RUNNING },
                onStepUpdate = { _, progress, stage ->
                    val pct = (progress * 100f).toInt().coerceIn(0, 100)
                    setProgressAsync(workDataOf(KEY_PROGRESS to pct, KEY_STAGE to stage))
                    try {
                        setForegroundAsync(createForegroundInfo("${track.displayName}: $stage", pct))
                    } catch (_: Throwable) {
                    }
                }
            )
            Result.success(
                workDataOf(
                    KEY_DIN_ID to res.din.dinId,
                    KEY_FINAL_STATUS to res.din.finalStatus,
                    KEY_JSON_PATH to res.exportFiles.jsonFile.absolutePath,
                    KEY_REPORT_ID to res.reportId
                )
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(workDataOf(KEY_ERROR to (t.message ?: "Autopilot worker failed")))
        }
    }

    private fun createForegroundInfo(contentText: String, progressPct: Int): ForegroundInfo {
        val notification = buildNotification(applicationContext, contentText, progressPct)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIF_ID, notification)
        }
    }

    companion object {
        const val CHANNEL_ID = "uao_background_jobs"
        const val NOTIF_ID = 4401

        const val KEY_TRACK_ID = "track_id"
        const val KEY_GOAL_ID = "goal_id"
        const val KEY_LEVEL_NAME = "level_name"
        const val KEY_EXPORT_FORMAT = "export_format"
        const val KEY_EXPORT_QUALITY = "export_quality"
        const val KEY_FINGERPRINT = "include_fp"
        const val KEY_WATERMARK = "include_wm"
        const val KEY_FORCE_REMASTER = "force_remaster"
        const val KEY_PRESERVE_SR = "preserve_sr"
        const val KEY_PROGRESS = "progress_pct"
        const val KEY_STAGE = "stage"
        const val KEY_DIN_ID = "din_id"
        const val KEY_FINAL_STATUS = "final_status"
        const val KEY_JSON_PATH = "json_path"
        const val KEY_REPORT_ID = "report_id"
        const val KEY_ERROR = "error"

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    nm.createNotificationChannel(
                        NotificationChannel(
                            CHANNEL_ID,
                            "UAO Background Processing",
                            NotificationManager.IMPORTANCE_LOW
                        ).apply {
                            description = "Shows progress for background Autopilot DSP & format conversions"
                        }
                    )
                }
            }
        }

        private fun buildNotification(context: Context, text: String, progressPct: Int): Notification {
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle("UAO System Autopilot")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setOngoing(true)
                .setProgress(100, progressPct.coerceIn(0, 100), progressPct <= 0)
                .build()
        }
    }
}

object UaoBackgroundWorkScheduler {

    private const val UNIQUE_WORK_NAME = "uao_autopilot_bg_job"

    fun buildRequest(trackId: Long, prefs: AutopilotPreferences): OneTimeWorkRequest {
        val data = workDataOf(
            AutopilotWorker.KEY_TRACK_ID to trackId,
            AutopilotWorker.KEY_GOAL_ID to prefs.goal.id,
            AutopilotWorker.KEY_LEVEL_NAME to prefs.level.name,
            AutopilotWorker.KEY_EXPORT_FORMAT to prefs.targetExportFormat.name,
            AutopilotWorker.KEY_EXPORT_QUALITY to prefs.targetExportQuality.name,
            AutopilotWorker.KEY_FINGERPRINT to prefs.includeFingerprint,
            AutopilotWorker.KEY_WATERMARK to prefs.includeWatermark,
            AutopilotWorker.KEY_FORCE_REMASTER to prefs.forceRemaster,
            AutopilotWorker.KEY_PRESERVE_SR to prefs.preserveSourceSampleRate
        )
        return OneTimeWorkRequestBuilder<AutopilotWorker>()
            .setInputData(data)
            .addTag("uao_autopilot")
            .build()
    }

    fun enqueueAutopilot(context: Context, trackId: Long, prefs: AutopilotPreferences): UUID {
        val req = buildRequest(trackId, prefs)
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            UNIQUE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            req
        )
        return req.id
    }

    fun observeWork(context: Context, id: UUID): Flow<WorkInfo?> =
        WorkManager.getInstance(context.applicationContext).getWorkInfoByIdFlow(id).map { it }

    fun cancelWork(context: Context, id: UUID) {
        WorkManager.getInstance(context.applicationContext).cancelWorkById(id)
    }
}
