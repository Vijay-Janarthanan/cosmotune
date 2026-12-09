package com.cosmotune.music.providers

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
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cosmotune.music.MainActivity
import com.cosmotune.music.R
import com.cosmotune.providers.ProviderAutoUpdates
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Provider packages and Watch scripts keep themselves current on this phone or TV: shortly after the app starts and about every
 * 12 hours while online. An update that asks for more than the installed copy is announced once in a notification and waits on
 * Sources > Provider packages.
 */
class ProviderUpdateWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        val manager = ProviderAutoUpdates.hubManager()
        if (manager == null) Result.retry() else {
            ProviderAutoUpdates.runOnce(manager,
                scripts = { com.cosmotune.music.watch.AndroidWatch.repository(applicationContext).updateScripts { android.util.Log.i("Cosmotune", it) } },
                notify = { title, text -> notify(applicationContext, title, text) })
            Result.success()
        }
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { Result.retry() }

    companion object {
        private const val CHANNEL = "provider_updates"
        private const val NOTIFICATION = 8233
        private const val PERIODIC = "cosmotune-provider-updates"
        private const val SOON = "cosmotune-provider-updates-start"

        /** From the Application: one check two minutes after start, and the periodic one kept scheduled. */
        fun schedule(context: Context) {
            val work = WorkManager.getInstance(context.applicationContext)
            val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ProviderUpdateWorker>(12, TimeUnit.HOURS).setConstraints(online)
                    .setInitialDelay(12, TimeUnit.HOURS).build())
            work.enqueueUniqueWork(SOON, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<ProviderUpdateWorker>().setConstraints(online).setInitialDelay(2, TimeUnit.MINUTES).build())
        }

        private fun notify(context: Context, title: String, text: String) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Provider updates", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(context, NOTIFICATION, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            manager.notify(NOTIFICATION, NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification_logo)
                .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open).setAutoCancel(true).build())
        }
    }
}
