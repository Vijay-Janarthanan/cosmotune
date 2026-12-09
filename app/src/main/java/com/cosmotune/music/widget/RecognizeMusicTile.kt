package com.cosmotune.music.widget

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.app.NotificationCompat
import com.cosmotune.music.R
import com.cosmotune.music.data.room.voice.MicPermission
import com.cosmotune.music.playback.playSongs
import com.cosmotune.music.playback.rememberMediaController
import com.cosmotune.music.ui.theme.CosmotuneTheme
import com.cosmotune.ui.PhoneThemeChoice
import com.cosmotune.ui.settings.SongRecognitionDialog
import com.cosmotune.ui.theme.CosmoLookTheme
import kotlinx.coroutines.launch

class RecognizeMusicTile : TileService() {
    @Suppress("DEPRECATION")
    override fun onClick() {
        super.onClick()
        unlockAndRun {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(recognitionIntent(this))
            } else {
                startActivityAndCollapse(Intent(this, RecognizeMusicActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}

class RecognizeMusicActivity : ComponentActivity() {
    private var permissionAnswer: ((Boolean) -> Unit)? = null
    private val mic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val answer = permissionAnswer
        permissionAnswer = null
        answer?.invoke(granted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getSystemService(NotificationManager::class.java)?.cancel(RECOGNITION_NOTIFICATION)
        setContent {
            val controller = rememberMediaController()
            val scope = rememberCoroutineScope()
            val dark = isSystemInDarkTheme()
            CosmoLookTheme(dark = dark, legacy = { CosmotuneTheme(darkTheme = dark, content = it) }, themeChoice = PhoneThemeChoice) {
                SongRecognitionDialog(
                    onClose = ::finish,
                    listenOnOpen = savedInstanceState == null,
                    onPlay = { songs, index ->
                        val player = controller
                        if (player == null) Toast.makeText(this, "Player is connecting. Try again.", Toast.LENGTH_SHORT).show()
                        else scope.launch {
                            try {
                                player.playSongs(songs, index)
                                finish()
                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (_: Exception) { Toast.makeText(this@RecognizeMusicActivity, "Could not play this recording.", Toast.LENGTH_SHORT).show() }
                        }
                    },
                    ensureMicrophone = { answer ->
                        if (MicPermission.isGranted(this)) answer(true)
                        else { permissionAnswer = answer; mic.launch(Manifest.permission.RECORD_AUDIO) }
                    },
                )
            }
        }
    }
}

private fun recognitionIntent(context: Context) = PendingIntent.getActivity(context, RECOGNITION_NOTIFICATION,
    Intent(context, RecognizeMusicActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

/** A watch request opens through a visible phone action so Android can grant foreground microphone access. */
internal fun requestRecognitionFromWatch(context: Context): Boolean {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return false
    if (!manager.areNotificationsEnabled()) return false
    manager.createNotificationChannel(NotificationChannel(RECOGNITION_CHANNEL, "Song recognition", NotificationManager.IMPORTANCE_LOW))
    if (manager.getNotificationChannel(RECOGNITION_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
    val notification = NotificationCompat.Builder(context, RECOGNITION_CHANNEL)
        .setSmallIcon(R.drawable.ic_notification_logo)
        .setContentTitle(context.getString(R.string.recognize_music))
        .setContentText("Tap to listen for music requested from your watch.")
        .setContentIntent(recognitionIntent(context))
        .setSilent(true)
        .setAutoCancel(true)
        .build()
    return runCatching { manager.notify(RECOGNITION_NOTIFICATION, notification) }.isSuccess
}

private const val RECOGNITION_CHANNEL = "song_recognition"
private const val RECOGNITION_NOTIFICATION = 8235
