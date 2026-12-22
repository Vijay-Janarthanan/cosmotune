package com.cosmotune.music.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.cosmotune.music.MainActivity
import com.cosmotune.music.R
import com.cosmotune.music.data.YtMusicRepository
import com.cosmotune.music.data.NetworkPolicy
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.settings.AppSettings
import com.cosmotune.ui.pages.KeepDownloaded
import com.cosmotune.ui.pages.SmartDownloads
import com.cosmotune.music.data.stats.ListeningStats
import com.cosmotune.music.data.stats.RankedSong
import com.cosmotune.music.data.stats.ReplayPeriod
import com.cosmotune.ui.settings.cosmoLookSettings
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Smart downloads stay daily. Only explicitly kept playlists use the configurable unmetered schedule. */
object KeepDownloadedScheduler {
    private const val DAILY = "cosmotune-keep-downloaded"
    private const val PLAYLISTS = "cosmotune-scheduled-playlists"
    private const val CATCH_UP = "cosmotune-catch-up-playlists"
    private const val SWITCHED_ON = "cosmotune-keep-downloaded-now"
    private const val LIKED_SOON = "cosmotune-keep-liked-soon"
    internal const val KEY_PLAYLISTS = "playlists"
    internal const val KEY_NEWEST_ONLY = "newest_only"
    internal const val KEY_SMART_ONLY = "smart_only"
    private const val SMART_NOW = "cosmotune-smart-downloads-now"

    fun init(context: Context) {
        val app = context.applicationContext
        val look = cosmoLookSettings(app)
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            val work = WorkManager.getInstance(app)
            fun catchUp() {
                if (KeepDownloaded.scheduled(look.keepDownloaded.value).isEmpty()) return
                if (!KeepDownloaded.due(look.keepDownloadedCheckedMs(), System.currentTimeMillis(), look.playlistDownloadSchedule.value)) return
                val now = OneTimeWorkRequestBuilder<KeepDownloadedWorker>().setConstraints(wifiOnly())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES).build()
                work.enqueueUniqueWork(CATCH_UP, ExistingWorkPolicy.KEEP, now)
            }
            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = catchUp()
            })
            var before: Set<String>? = null
            var smartBefore: Int? = null
            kotlinx.coroutines.flow.combine(look.keepDownloaded, look.smartDownloads, look.playlistDownloadSchedule) { kept, smart, schedule ->
                Triple(KeepDownloaded.scheduled(kept), smart, schedule)
            }.collect { (kept, smart, schedule) ->
                // Smart downloads just turned on or changed: its songs come down now (on Wi-Fi), not at the next daily pass.
                if (smartBefore != null && smart != smartBefore) {
                    val now = OneTimeWorkRequestBuilder<KeepDownloadedWorker>().setConstraints(wifiOnly())
                        .setInputData(workDataOf(KEY_SMART_ONLY to true)).build()
                    work.enqueueUniqueWork(SMART_NOW, ExistingWorkPolicy.REPLACE, now)
                }
                smartBefore = smart
                if (smart > 0 || look.smartKept().isNotEmpty()) {
                    val daily = PeriodicWorkRequestBuilder<KeepDownloadedWorker>(1, TimeUnit.DAYS)
                        .setInputData(workDataOf(KEY_SMART_ONLY to true))
                        .setConstraints(wifiOnly()).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES).build()
                    work.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.UPDATE, daily)
                } else work.cancelUniqueWork(DAILY)
                if (!schedule.enabled || kept.isEmpty()) {
                    work.cancelUniqueWork(PLAYLISTS)
                    work.cancelUniqueWork(CATCH_UP)
                    work.cancelUniqueWork(SWITCHED_ON)
                    work.cancelUniqueWork(LIKED_SOON)
                } else {
                    val remaining = KeepDownloaded.remainingMs(look.keepDownloadedCheckedMs(), System.currentTimeMillis(), schedule)
                    val periodic = PeriodicWorkRequestBuilder<KeepDownloadedWorker>(schedule.hours, TimeUnit.HOURS)
                        .setInitialDelay(remaining, TimeUnit.MILLISECONDS)
                        .setConstraints(wifiOnly()).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES).build()
                    work.enqueueUniquePeriodicWork(PLAYLISTS, ExistingPeriodicWorkPolicy.UPDATE, periodic)
                    // A new interval can make the whole set due. Otherwise just refresh a newly selected playlist.
                    val added = before?.let { kept - it }.orEmpty()
                    if (remaining == 0L) catchUp()
                    else if (added.isNotEmpty()) {
                        val now = OneTimeWorkRequestBuilder<KeepDownloadedWorker>().setConstraints(wifiOnly())
                            .setInputData(workDataOf(KEY_PLAYLISTS to added.toTypedArray())).build()
                        work.enqueueUniqueWork(SWITCHED_ON, ExistingWorkPolicy.APPEND_OR_REPLACE, now)
                    }
                }
                before = kept
            }
        }
        // A like, from any surface (the player, a menu, the notification), while Liked Music is kept downloaded: a quick pass over
        // its newest page a little later (upstream 1.10), instead of the next daily one. Each like restarts the wait.
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            var before = com.cosmotune.music.data.LikeState.overrides.value
            com.cosmotune.music.data.LikeState.overrides.collect { now ->
                if (look.playlistDownloadSchedule.value.enabled && KeepDownloaded.likedPassWanted(before, now, look.keepDownloaded.value)) {
                    val soon = OneTimeWorkRequestBuilder<KeepDownloadedWorker>().setConstraints(wifiOnly())
                        .setInitialDelay(KeepDownloaded.LIKED_SETTLE_MS, TimeUnit.MILLISECONDS)
                        .setInputData(workDataOf(KEY_PLAYLISTS to arrayOf(KeepDownloaded.LIKED_MUSIC), KEY_NEWEST_ONLY to true)).build()
                    WorkManager.getInstance(app).enqueueUniqueWork(LIKED_SOON, ExistingWorkPolicy.REPLACE, soon)
                }
                before = now
            }
        }
    }

    private fun wifiOnly(): Constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED)
        .setRequiresStorageNotLow(true).setRequiresBatteryNotLow(true).build()
}

/**
 * One "Keep downloaded" pass ([KeepDownloaded.run]): each kept playlist read whole, its songs that are on neither the device nor
 * fetched by the switch before downloaded here with the app's own downloads (under the playlist, so its page counts them), the rest
 * left alone. The foreground catch-up and the periodic job share one gate, checked again after any running pass.
 */
class KeepDownloadedWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = passLock.withLock { runPass() }

    private suspend fun runPass(): Result {
        val look = cosmoLookSettings(applicationContext)
        val only = inputData.getStringArray(KeepDownloadedScheduler.KEY_PLAYLISTS)?.toSet()
        val newestOnly = inputData.getBoolean(KeepDownloadedScheduler.KEY_NEWEST_ONLY, false)
        val smartOnly = inputData.getBoolean(KeepDownloadedScheduler.KEY_SMART_ONLY, false)
        val schedule = look.playlistDownloadSchedule.value
        val kept = KeepDownloaded.scheduled(look.keepDownloaded.value)
        if (smartOnly) {
            if (look.smartDownloads.value <= 0 && look.smartKept().isEmpty()) return Result.success()
        } else {
            if (!schedule.enabled || kept.isEmpty() || only?.none { it in kept } == true) return Result.success()
            if (only == null && !KeepDownloaded.due(look.keepDownloadedCheckedMs(), System.currentTimeMillis(), schedule)) return Result.success()
        }
        if (!AppSettings.downloadsAllowedNow || NetworkPolicy.offline) return Result.retry()
        return try {
            setForeground(notification())
            withTimeoutOrNull(45 * 60 * 1000L) {
                if (!smartOnly) KeepDownloaded.run(
                    look,
                    songsOf = { id ->
                        // A like lands at the top: the quick pass after one reads the newest page only.
                        if (newestOnly) YtMusicRepository.browseSongs(id).getOrThrow().songs
                        else YtMusicRepository.completePlaylistSongs(id).getOrThrow()
                    },
                    onDevice = { id -> id in Downloads.saved.value },
                    download = ::fetch,
                    playlists = only ?: kept,
                    stamp = only == null,
                )
                else SmartDownloads.run(
                    look,
                    ranked = {
                        ListeningStats.summary(ReplayPeriod.ALL_TIME).songs
                            .sortedWith(compareByDescending<RankedSong> { it.plays }.thenByDescending { it.ms })
                            .map { it.song }.filter { SmartDownloads.streamable(it.videoId) }
                    },
                    onDevice = { id -> id in Downloads.saved.value },
                    download = { songs -> fetch(SMART_COLLECTION, songs) },
                    remove = { id -> Downloads.delete(applicationContext, id) },
                )
                Result.success()
            } ?: Result.retry()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { Result.retry() }
    }

    /** Downloads [songs] of [playlistId] here, four at a time, as the playlist-additions job does; fails when any did not land. */
    private suspend fun fetch(playlistId: String, songs: List<Song>) {
        for (song in songs) Downloads.enqueue(applicationContext, song, null, startService = false)
        Downloads.markRequested(playlistId, songs.map { it.videoId })
        Downloads.flushQueueJournal()
        coroutineScope {
            repeat(4) {
                launch {
                    while (true) {
                        val work = Downloads.takeNext() ?: break
                        val task = launch { Downloads.run(applicationContext, work) }
                        Downloads.onRunning(work, task)
                        try { task.join() } finally { Downloads.onIdle(work) }
                    }
                }
            }
        }
        require(songs.all { Downloads.savedUri(applicationContext, it.videoId) != null }) { "Some songs did not download; the next pass tries again." }
    }

    private fun notification(): ForegroundInfo {
        val manager = checkNotNull(applicationContext.getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Keep downloaded", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(applicationContext, 8118, Intent(applicationContext, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val cancel = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL).setSmallIcon(R.drawable.ic_notification_logo)
            .setContentTitle("Keeping playlists downloaded").setContentText("Downloading new songs of the playlists you keep")
            .setContentIntent(open).setOngoing(true).setSilent(true).setProgress(0, 0, true).addAction(0, "Cancel", cancel).build()
        return ForegroundInfo(8118, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        private val passLock = Mutex()
        private const val CHANNEL = "keep_downloaded"
        /** The downloads Smart downloads hands over are filed under this collection id. */
        private const val SMART_COLLECTION = "cosmotune-smart-downloads"
    }
}
