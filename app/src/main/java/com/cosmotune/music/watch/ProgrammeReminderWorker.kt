package com.cosmotune.music.watch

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
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.cosmotune.music.MainActivity
import com.cosmotune.music.R
import com.cosmotune.ui.live.LiveNowSettings
import com.cosmotune.ui.live.androidLiveNowSettings
import com.cosmotune.watch.model.LiveEvent
import java.util.concurrent.TimeUnit

class ProgrammeReminderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val id = inputData.getString("id") ?: return Result.failure()
        val now = System.currentTimeMillis()
        val reminder = androidLiveNowSettings(applicationContext).takeDue(now) { it.id == id }
            .singleOrNull() ?: return Result.success()
        if (now > reminder.startMs + 10 * 60_000L) return Result.success()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return Result.success()
        val manager = applicationContext.getSystemService(NotificationManager::class.java) ?: return Result.success()
        val code = id.hashCode()
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Live TV programme reminders", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(applicationContext, code, Intent(applicationContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val channel = inputData.getString("channel").orEmpty()
        manager.notify(id, code, NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_logo).setContentTitle(reminder.title)
            .setContentText(if (now < reminder.startMs) "Starting soon on $channel" else "On now · $channel")
            .setContentIntent(open).setAutoCancel(true).build())
        return Result.success()
    }

    companion object {
        private const val CHANNEL = "cosmotune_live_programmes"

        fun schedule(context: Context, event: LiveEvent, enabled: Boolean) {
            val start = event.startMs ?: return
            val work = WorkManager.getInstance(context.applicationContext)
            val name = "$CHANNEL:${event.id}"
            if (!enabled) { work.cancelUniqueWork(name); return }
            val delay = (start - LiveNowSettings.REMIND_BEFORE_MS - System.currentTimeMillis()).coerceAtLeast(0)
            work.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ProgrammeReminderWorker>()
                .setInputData(workDataOf("id" to event.id, "channel" to event.source.take(300)))
                .setInitialDelay(delay, TimeUnit.MILLISECONDS).build())
        }
    }
}
