package com.cosmotune.music.playback

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cosmotune.music.ui.theme.CosmotuneTheme
import com.cosmotune.ui.PhoneThemeChoice
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.Disc
import com.cosmotune.ui.theme.CosmoLookTheme

/** Opened by an explicit tap on the quiet lyrics notification, while Android keeps the device locked. */
class LockScreenLyricsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val card by LockScreenLyrics.current.collectAsStateWithLifecycle()
            LaunchedEffect(card == null) { if (card == null) finish() }
            val controller = rememberMediaController()
            val playback = rememberPlayerState(controller)
            val now = card ?: return@setContent
            CosmoLookTheme(dark = true, legacy = { CosmotuneTheme(darkTheme = true, content = it) }, themeChoice = PhoneThemeChoice) {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        TextButton(onClick = ::finish, modifier = Modifier.align(Alignment.End)) { Text("Close") }
                        Disc(now.song.thumbnailUrl, 128.dp)
                        Text(now.song.title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                        Text(now.song.artist, textAlign = TextAlign.Center)
                        Text(now.line.orEmpty(), Modifier.heightIn(min = 88.dp), style = MaterialTheme.typography.headlineSmall,
                            textAlign = TextAlign.Center)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            IconButton(onClick = { controller?.seekToPrevious() }, enabled = controller != null) {
                                Icon(CosmoIcons.Previous, "Previous")
                            }
                            IconButton(onClick = { if (playback.isPlaying) controller?.pause() else controller?.play() }, enabled = controller != null) {
                                Icon(if (playback.isPlaying) CosmoIcons.Pause else CosmoIcons.Play, if (playback.isPlaying) "Pause" else "Play")
                            }
                            IconButton(onClick = { controller?.seekToNext() }, enabled = controller != null) {
                                Icon(CosmoIcons.Next, "Next")
                            }
                        }
                    }
                }
            }
        }
    }
}
