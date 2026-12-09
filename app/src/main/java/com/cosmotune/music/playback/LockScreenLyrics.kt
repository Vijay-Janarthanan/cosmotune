package com.cosmotune.music.playback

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
import com.cosmotune.music.R
import com.cosmotune.music.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow

internal data class LockScreenLyricCard(val song: Song, val line: String?)

internal class LockScreenLyrics(private val context: Context) {
    private var shown: LockScreenLyricCard? = null

    fun show(card: LockScreenLyricCard?) {
        current.value = card
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (shown == card) return
        if (card == null) {
            shown = null
            manager.cancel(NOTIFICATION)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Lock screen lyrics", NotificationManager.IMPORTANCE_DEFAULT).apply {
            setShowBadge(false)
            // Keep the card eligible for the lock screen when Android hides low-priority notifications.
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        val open = PendingIntent.getActivity(context, NOTIFICATION,
            Intent(context, LockScreenLyricsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_logo)
            .setContentTitle(card.song.title)
            .setContentText(card.line ?: card.song.artist)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()
        if (runCatching { manager.notify(NOTIFICATION, notification) }.isSuccess) shown = card
    }

    companion object {
        val current = MutableStateFlow<LockScreenLyricCard?>(null)
        private const val CHANNEL = "lock_screen_lyrics_display"
        private const val NOTIFICATION = 8234
    }
}
