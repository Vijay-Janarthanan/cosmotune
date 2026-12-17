package com.cosmotune.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.cosmotune.audio.KaraokeDsp
import com.cosmotune.audio.karaoke.prepareInstrumental
import com.cosmotune.music.data.model.Song
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.*
import com.cosmotune.ui.sheets.CosmoDialog
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** Follow the main deck even when the lyrics panel is closed, cancelling as soon as the song changes. */
private class KaraokeSession(val song: Song, private val scope: CoroutineScope, val play: (Song) -> Unit) {
    val source = PlayerPlatform.host.karaokeSource(song)
    var job by mutableStateOf<Job?>(null)
    val status = MutableStateFlow<String?>(null)
    var result by mutableStateOf<File?>(null)

    fun prepare() {
        val input = source ?: return
        val folder = PlayerPlatform.host.karaokeDirectory() ?: return
        if (job != null) return
        job = scope.launch {
            try {
                result = withContext(Dispatchers.IO) {
                    prepareInstrumental(folder, input) { status.value = it }
                }
                status.value = "Ready to play from the beginning."
            } catch (cancelled: CancellationException) {
                status.value = null
                throw cancelled
            } catch (_: Throwable) {
                ensureActive()
                status.value = "Couldn’t prepare this track. Try a fully cached song or local file. Live reduction still works."
            } finally {
                job = null
            }
        }
    }
}

private var activeSession by mutableStateOf<KaraokeSession?>(null)

@Composable
fun BindKaraoke(song: Song?, onPlay: (Song) -> Unit) {
    val play by rememberUpdatedState(onPlay)
    val scope = rememberCoroutineScope()
    DisposableEffect(song?.videoId, song?.localUri) {
        val current = song?.takeUnless { it.videoId.startsWith("local:karaoke-") }
            ?.let { KaraokeSession(it, scope) { track -> play(track) } }
        activeSession = current
        onDispose {
            current?.job?.cancel()
            if (activeSession === current) activeSession = null
        }
    }
}

@Composable
internal fun KaraokeControl(wordTimed: Boolean, modifier: Modifier = Modifier) {
    val session = activeSession
    val level by KaraokeDsp.level.collectAsState()
    if (!wordTimed && level == 0f && session?.source == null) return
    var open by remember(session) { mutableStateOf(false) }
    val on = level > 0f
    Box(
        modifier.size(48.dp).clip(CircleShape).background(if (on) Color.White else Color.Black.copy(alpha = 0.35f))
            .clickable(role = Role.Button, onClickLabel = "Open karaoke") { open = true }
            .semantics { contentDescription = if (on) "Karaoke on" else "Karaoke" },
        contentAlignment = Alignment.Center,
    ) { Icon(CosmoIcons.Mic, null, tint = if (on) Color.Black else Color.White, modifier = Modifier.size(22.dp)) }
    if (!open) return
    val look = orbitLook()
    val fonts = orbitFonts()
    CosmoDialog(onDismiss = { open = false }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Karaoke", style = fonts.section, color = look.ink, modifier = Modifier.weight(1f))
                OrbitRoundButton(CosmoIcons.Close, "Close karaoke", look.ink, { open = false })
            }
            Text("Live voice volume · ${((1f - level) * 100).toInt()}%", style = fonts.label, color = look.ink)
            Slider(
                value = 1f - level,
                onValueChange = { KaraokeDsp.level.value = 1f - it },
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "Singing volume"
                    stateDescription = "${((1f - level) * 100).toInt()} percent"
                },
                colors = SliderDefaults.colors(thumbColor = look.ink, activeTrackColor = look.ink,
                    inactiveTrackColor = look.ink.copy(alpha = 0.25f)),
            )
            if (session?.source != null) {
                val status by session.status.collectAsState()
                val result = session.result
                Text("AI instrumental", style = fonts.section, color = look.ink)
                Text("Separate vocals on this device for songs up to 10 minutes. The first run downloads a verified 30 MB model. Preparing the song may use data and temporary storage.",
                    style = fonts.body, color = look.dim)
                status?.let { Text(it, style = fonts.label, color = look.ink) }
                when {
                    result != null -> OrbitPillButton("Play instrumental", {
                        if (result.isFile) {
                            KaraokeDsp.level.value = 0f
                            session.play(session.song.copy(
                                videoId = "local:karaoke-${result.nameWithoutExtension}",
                                localPath = result.path, localUri = result.toURI().toString(),
                                isVideo = false, isVideoOrigin = false, queueEntryId = null, setVideoId = null,
                            ))
                            open = false
                        } else {
                            session.result = null
                            session.status.value = "Temporary file removed. Prepare the song again."
                        }
                    }, fonts, look, Modifier.fillMaxWidth(), primary = true)
                    session.job != null -> OrbitPillButton("Cancel preparation", { session.job?.cancel() },
                        fonts, look, Modifier.fillMaxWidth())
                    else -> OrbitPillButton("Prepare instrumental", { session.prepare() },
                        fonts, look, Modifier.fillMaxWidth(), primary = true)
                }
            }
        }
    }
}
