package com.rinac.projectassistant

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rinac.projectassistant.core.ReminderSchedule
import com.rinac.projectassistant.data.LocalDb
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

object LocalMorningReminders {
    private const val KEY = "rinac-local-reminders"
    private const val PREF = "rinac-local-settings"
    private const val CHANNEL = "pending-tasks"
    private const val HOUR = "reminder-hour"
    private const val MINUTE = "reminder-minute"
    fun configuredTime(context: Context): Pair<Int, Int> {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return prefs.getInt(HOUR, 10).coerceIn(0, 23) to
            prefs.getInt(MINUTE, 0).coerceIn(0, 59)
    }
    fun setTime(context: Context, hour: Int, minute: Int) {
        require(hour in 0..23 && minute in 0..59)
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putInt(HOUR, hour).putInt(MINUTE, minute).apply()
        if (enabled(context)) setEnabled(context, true)
    }
    fun formattedTime(context: Context): String {
        val (hour, minute) = configuredTime(context)
        return String.format(java.util.Locale.ENGLISH, "%02d:%02d IST", hour, minute)
    }
    fun enabled(context: Context) =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY, enabled).apply()
        val work = WorkManager.getInstance(context)
        if (!enabled) {
            work.cancelUniqueWork(KEY)
            return
        }
        val (hour, minute) = configuredTime(context)
        val firstDelay = ReminderSchedule.delayUntilNext(ZonedDateTime.now(), hour, minute)
        val request = PeriodicWorkRequestBuilder<LocalMorningWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(firstDelay, TimeUnit.MILLISECONDS)
            .addTag(KEY)
            .build()
        work.enqueueUniquePeriodicWork(KEY, ExistingPeriodicWorkPolicy.REPLACE, request)
    }

    fun ensureScheduled(context: Context) {
        if (!enabled(context)) return
        // WorkManager persists its work across process death and device reboots.
        // KEEP avoids postponing the next notification every time the app is opened.
        val (hour, minute) = configuredTime(context)
        val request = PeriodicWorkRequestBuilder<LocalMorningWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(ReminderSchedule.delayUntilNext(ZonedDateTime.now(), hour, minute),
                TimeUnit.MILLISECONDS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            KEY, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    internal fun show(context: Context, pending: Int, projects: Int, nextTasks: String) {
        if (pending <= 0 || !enabled(context)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL,
                "R-assist task reminders", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val launch = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val tapIntent = PendingIntent.getActivity(context, 10, launch,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("R-assist • Next tasks")
            .setContentText("$pending pending tasks across $projects projects")
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "$pending next tasks across $projects projects. $nextTasks"))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(tapIntent)
            .setAutoCancel(true)
            .build()
        manager.notify(1002, notification)
    }
}

class LocalMorningWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!LocalMorningReminders.enabled(applicationContext)) return Result.success()
        return try {
            val pending = LocalDb.get(applicationContext).dao().getPendingTaskSnapshot()
            val titles = pending.take(3).joinToString(" • ") { it.title }
            LocalMorningReminders.show(applicationContext, pending.size,
                pending.map { it.projectId }.distinct().size, titles)
            Result.success()
        } catch (_: Exception) { Result.retry() }
    }
}
