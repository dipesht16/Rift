package com.dipesht16.riftwalls.data.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.dipesht16.riftwalls.MainActivity
import com.dipesht16.riftwalls.R
import com.dipesht16.riftwalls.data.model.AppSettings
import com.dipesht16.riftwalls.data.repository.AppUpdater
import java.util.concurrent.TimeUnit

object UpdateNotificationHelper {

    private const val CHANNEL_ID = "rift_updates"
    private const val CHANNEL_NAME = "App Updates"
    private const val WORK_NAME = "rift_periodic_update_check"
    private const val PREFS_NAME = "rift_update_notifications"
    private const val KEY_LAST_NOTIFIED_CODE = "last_notified_version_code"
    private const val KEY_LAST_CHECKED_MS = "last_checked_ms"
    private const val NOTIFICATION_ID = 4201

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notif_channel_updates_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = context.getString(R.string.notif_channel_updates_desc)
                }
                mgr.createNotificationChannel(ch)
            }
        }
    }

    fun schedulePeriodicCheck(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(12, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun cancelPeriodicCheck(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
    }

    fun getLastNotifiedVersionCode(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_LAST_NOTIFIED_CODE, 0)
    }

    fun markVersionNotified(context: Context, versionCode: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_LAST_NOTIFIED_CODE, versionCode)
            .apply()
    }

    fun recordCheckedNow(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_CHECKED_MS, System.currentTimeMillis())
            .apply()
    }

    fun getLastCheckedMillis(context: Context): Long {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_CHECKED_MS, 0L)
    }

    fun showUpdateNotification(
        context: Context,
        versionName: String,
        changelog: String
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        ensureChannel(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open_update_check", true)
        }
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val contentPending = PendingIntent.getActivity(context, 100, openIntent, pendingFlags)

        val cleanBody = changelog.trim().ifBlank {
            context.getString(R.string.notif_update_default_body)
        }
        val title = context.getString(R.string.notif_update_available_title, versionName)
        val summaryLine = cleanBody.lineSequence().firstOrNull { it.isNotBlank() } ?: cleanBody

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rift)
            .setContentTitle(title)
            .setContentText(summaryLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText(cleanBody))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(contentPending)
            .addAction(0, context.getString(R.string.notif_update_download_action), contentPending)
            .setAutoCancel(true)
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}

class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val settings = AppSettings.load(applicationContext)
        if (!settings.updateNotificationsEnabled) return Result.success()
        if (!UpdateNotificationHelper.hasNotificationPermission(applicationContext)) {
            return Result.success()
        }

        UpdateNotificationHelper.recordCheckedNow(applicationContext)
        val info = AppUpdater.checkForUpdate(applicationContext) ?: return Result.success()
        val lastNotified = UpdateNotificationHelper.getLastNotifiedVersionCode(applicationContext)
        if (info.versionCode > lastNotified) {
            val shown = UpdateNotificationHelper.showUpdateNotification(
                context = applicationContext,
                versionName = info.versionName,
                changelog = info.changelog
            )
            if (shown) {
                UpdateNotificationHelper.markVersionNotified(applicationContext, info.versionCode)
            }
        }
        return Result.success()
    }
}
