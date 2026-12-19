package org.qaqrevival.amr.work

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.qaqrevival.amr.MainActivity
import org.qaqrevival.amr.R

data class OperationProgress(val title: String, val step: String = "", val done: Int = 0, val total: Int = 0) {
    val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
    val percent: Int get() = (fraction * 100).toInt()
}

object Notifications {
    const val CHANNEL_PROGRESS = "operations"
    const val CHANNEL_ALERTS = "alerts"
    const val ID_PROGRESS = 1
    const val ID_RESULT = 2
    const val ID_UPDATE = 3

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_PROGRESS, context.getString(R.string.channel_operations), NotificationManager.IMPORTANCE_LOW).apply {
                    description = context.getString(R.string.channel_operations_desc)
                    setShowBadge(false)
                },
                NotificationChannel(CHANNEL_ALERTS, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = context.getString(R.string.channel_alerts_desc)
                },
            ),
        )
    }

    fun canPost(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(context: Context, action: String? = null): PendingIntent = PendingIntent.getActivity(
        context,
        action.hashCode(),
        Intent(context, MainActivity::class.java).apply {
            this.action = action
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * Ongoing progress. On Android 16+ it is a promoted Live Update with a progress-centric style
     * and a short status chip; older versions get a regular progress notification.
     */
    fun progress(context: Context, progress: OperationProgress): Notification {
        val text = progress.step.ifEmpty { context.getString(R.string.progress_working) }
        if (Build.VERSION.SDK_INT >= 36) {
            val style = Notification.ProgressStyle()
                .setProgressIndeterminate(progress.total <= 0)
                .setStyledByProgress(true)
            if (progress.total > 0) {
                style.setProgressSegments(listOf(Notification.ProgressStyle.Segment(progress.total)))
                style.setProgress(progress.done)
            }
            val builder = Notification.Builder(context, CHANNEL_PROGRESS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(progress.title)
                .setContentText(text)
                .setStyle(style)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setContentIntent(openApp(context))
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            // Live Updates (promoted ongoing notifications) arrived in Android 16 QPR2.
            if (Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) {
                builder.setRequestPromotedOngoing(true)
                    .setShortCriticalText(if (progress.total > 0) "${progress.percent}%" else context.getString(R.string.progress_chip))
            }
            return builder.build()
        }
        return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(progress.title)
            .setContentText(text)
            .setProgress(progress.total.coerceAtLeast(0), progress.done.coerceAtLeast(0), progress.total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openApp(context))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    fun result(context: Context, title: String, message: String) {
        if (!canPost(context)) return
        val notification = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        context.getSystemService(NotificationManager::class.java).notify(ID_RESULT, notification)
    }

    fun gameUpdated(context: Context, version: String, modCount: Int) {
        if (!canPost(context)) return
        val repair = PendingIntent.getBroadcast(
            context, 7,
            Intent(context, NotificationActionReceiver::class.java).setAction(NotificationActionReceiver.ACTION_REPAIR),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notify_game_updated))
            .setContentText(if (modCount > 0) context.resources.getQuantityString(R.plurals.notify_mods_need_repair, modCount, modCount, version) else context.getString(R.string.notify_resource_version, version))
            .setAutoCancel(true)
            .setContentIntent(openApp(context, MainActivity.ACTION_REPAIR))
            .addAction(0, context.getString(R.string.action_repair_now), repair)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(ID_UPDATE, notification)
    }

    fun cancel(context: Context, id: Int) = context.getSystemService(NotificationManager::class.java).cancel(id)
}
