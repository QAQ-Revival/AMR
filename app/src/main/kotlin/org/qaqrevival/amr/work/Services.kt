package org.qaqrevival.amr.work

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.app.ServiceCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import org.qaqrevival.amr.AmrApplication
import org.qaqrevival.amr.MainActivity
import java.util.concurrent.TimeUnit

/**
 * Keeps the process alive while files are being written and shows live progress.
 */
class OperationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private var lastStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        val runner = AmrApplication.graph.operations
        val first = runner.progress.value ?: OperationProgress(getString(org.qaqrevival.amr.R.string.progress_preparing))
        ServiceCompat.startForeground(
            this, Notifications.ID_PROGRESS, Notifications.progress(this, first),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        if (watcher == null) {
            watcher = scope.launch {
                @OptIn(kotlinx.coroutines.FlowPreview::class)
                runner.progress.sample(400).collectLatest { progress ->
                    if (progress == null) {
                        // A new operation may have started since the sample was taken.
                        if (runner.progress.value == null && stopSelfResult(lastStart)) {
                            ServiceCompat.stopForeground(this@OperationService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        }
                    } else {
                        getSystemService(NotificationManager::class.java).notify(Notifications.ID_PROGRESS, Notifications.progress(this@OperationService, progress))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/** The repair action on the update notification. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REPAIR) {
            Notifications.cancel(context, Notifications.ID_UPDATE)
            UpdateCheckWorker.repairNow(context)
        }
    }

    companion object {
        const val ACTION_REPAIR = "org.qaqrevival.amr.action.NOTIFICATION_REPAIR"
    }
}

/**
 * Background check: notices a game update and, when allowed, lays what is in use over the new files.
 * Needs root, or Shizuku running with permission; otherwise it quietly does nothing.
 */
class UpdateCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = AmrApplication.graph
        // An older library is converted by the app when it is opened; the check waits for that.
        graph.library.loaded.first { it }
        val repairOnly = inputData.getBoolean(KEY_REPAIR, false)
        val session = runCatching { graph.games.session(askPermission = false) }.getOrNull() ?: return Result.success()
        runCatching { graph.deviceCatalog.sync(session) }.onFailure { graph.log.warn("Catalog: ${it.message}") }
        val report = runCatching { graph.operations.checkWhenIdle(session) }.getOrNull() ?: return Result.success()
        if (!report.needsRepair && !repairOnly) return Result.success()
        if (!repairOnly && !graph.settings.current.autoRepair) {
            Notifications.gameUpdated(applicationContext, report.newVersion, report.affectedMods.size)
            return Result.success()
        }
        if (runCatching { session.fs.isRunning(session.server.packageName) }.getOrDefault(false) && !repairOnly) {
            // Do not pull files from under a running game; remind instead.
            Notifications.gameUpdated(applicationContext, report.newVersion, report.affectedMods.size)
            return Result.success()
        }
        setForeground(foreground(OperationProgress(applicationContext.getString(org.qaqrevival.amr.R.string.op_repair))))
        val result = runCatching {
            graph.operations.repairExclusive { progress -> setForegroundAsync(foreground(progress)) }
        }
        result.onSuccess {
            Notifications.result(applicationContext, applicationContext.getString(org.qaqrevival.amr.R.string.notify_repaired), applicationContext.resources.getQuantityString(org.qaqrevival.amr.R.plurals.notify_repaired_detail, it.written.size, report.newVersion, it.written.size))
        }.onFailure {
            Notifications.result(applicationContext, applicationContext.getString(org.qaqrevival.amr.R.string.notify_repair_failed), it.message ?: applicationContext.getString(org.qaqrevival.amr.R.string.result_failed))
        }
        return Result.success()
    }

    private fun foreground(progress: OperationProgress) = ForegroundInfo(
        Notifications.ID_PROGRESS,
        Notifications.progress(applicationContext, progress),
        if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
    )

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(OperationProgress(applicationContext.getString(org.qaqrevival.amr.R.string.op_repair)))

    companion object {
        private const val NAME = "update-check"
        private const val KEY_REPAIR = "repair"

        fun schedule(context: Context, enabled: Boolean, hours: Int) {
            val manager = WorkManager.getInstance(context)
            if (!enabled) {
                manager.cancelUniqueWork(NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(hours.coerceIn(1, 24).toLong(), TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).build())
                .build()
            manager.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        fun repairNow(context: Context) {
            val request = androidx.work.OneTimeWorkRequestBuilder<UpdateCheckWorker>()
                .setInputData(androidx.work.workDataOf(KEY_REPAIR to true))
                .setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}

/** Quick Settings tile: check the mods, repair if needed, then start the game. */
class LaunchTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = getString(org.qaqrevival.amr.R.string.tile_label)
            updateTile()
        }
    }

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_LAUNCH
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(pending) else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
