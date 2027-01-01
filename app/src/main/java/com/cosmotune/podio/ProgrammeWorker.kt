package com.cosmotune.podio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.cosmotune.music.R
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Unlike an alarm, reaching the start time never starts playback. Only the notification tap can tune in. */
class ProgrammeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        val library = PodioLibrary(PodioRefreshWorker.libraryFile(app))
        val request = library.state.value.reminder ?: return Result.success()
        val slot = request.programme
        if (visible || inputData.getString("key") != key(request)) return Result.success()
        if (!request.tuned && !request.live(PodioCatalogue().stationSchedule(request.station.url), System.currentTimeMillis())) return Result.success()
        if (request.tuned && (request.resume == null || System.currentTimeMillis() < slot.endMs)) return Result.success()
        if (visible || library.state.value.reminder != request) return Result.success()
        val manager = app.getSystemService(NotificationManager::class.java) ?: return Result.success()
        if (!manager.areNotificationsEnabled()) return Result.success()
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Programme reminders", NotificationManager.IMPORTANCE_HIGH))
        fun action(name: String) = PendingIntent.getBroadcast(app, ID, Intent(app, PodioAlarmReceiver::class.java)
            .setAction(name).putExtra("key", key(request)), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val alert = NotificationCompat.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_notification_logo)
            .setContentTitle(if (request.tuned) "Return to your podcast?" else slot.title)
            .setContentText(if (request.tuned) request.resume?.episode?.title else "Tune in to ${request.station.name} · ${slot.timeRange()}")
            .setContentIntent(action(if (request.tuned) RESUME else TUNE)).setDeleteIntent(action(DISMISS))
            .setAutoCancel(true).setTimeoutAfter(if (request.tuned) 3_600_000 else (slot.endMs - System.currentTimeMillis()).coerceAtLeast(1)).build()
        try { manager.notify(ID, alert) } catch (_: SecurityException) { /* Notifications turned off. */ }
        return Result.success()
    }

    companion object {
        const val TUNE = "com.cosmotune.podio.PROGRAMME_TUNE"
        const val DISMISS = "com.cosmotune.podio.PROGRAMME_DISMISS"
        const val RESUME = "com.cosmotune.podio.PROGRAMME_RESUME"
        @Volatile var visible = false
        private const val ID = 8232
        private const val CHANNEL = "podio_programme"
        private fun key(request: PodioReminder) = PodioCatalogue.identity("${request.station.id}|${request.programme}|${request.tuned}")

        fun schedule(context: Context, request: PodioReminder?) {
            val work = WorkManager.getInstance(context.applicationContext)
            if (request == null || request.tuned && request.resume == null) {
                work.cancelUniqueWork(CHANNEL)
                context.getSystemService(NotificationManager::class.java)?.cancel(ID)
                return
            }
            val at = if (request.tuned) request.programme.endMs else request.programme.startMs
            work.enqueueUniqueWork(CHANNEL, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ProgrammeWorker>()
                .setInputData(workDataOf("key" to key(request)))
                .setInitialDelay((at - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS).build())
        }

        suspend fun respond(app: Context, intent: Intent) {
            val library = PodioLibrary(PodioRefreshWorker.libraryFile(app))
            val state = library.state.value
            val request = state.reminder ?: return
            if (intent.getStringExtra("key") != key(request)) return
            val tune = intent.action == TUNE && !request.tuned &&
                request.live(PodioCatalogue().stationSchedule(request.station.url), System.currentTimeMillis())
            val entry = library.queue().state.value.resumable(state, null)
            val next = if (!tune || entry == null) null else request.copy(tuned = true, resume = entry, positionMs = state.progress[entry.id] ?: 0L)
            var matched = false
            withContext(Dispatchers.IO) {
                library.update { old ->
                    matched = old.reminder == request
                    if (matched) old.copy(reminder = next) else old
                }
            }
            if (!matched) return
            schedule(app, next)
            if (tune) PodioRemotePlay.play(app, request.station.item().song())
            if (request.tuned && intent.action == RESUME) request.resume?.let { PodioRemotePlay.play(app, it.episode.item().song(), request.positionMs) }
        }
    }
}
