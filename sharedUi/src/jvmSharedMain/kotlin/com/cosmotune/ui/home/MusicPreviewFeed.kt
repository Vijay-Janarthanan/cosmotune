package com.cosmotune.ui.home

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.cosmotune.music.data.model.HomeShelf
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.recommendations.LocalPreferenceLearning
import com.cosmotune.music.ui.player.CanvasArtworkPlayer
import com.cosmotune.music.ui.player.CanvasSyncSpec
import com.cosmotune.music.ui.player.rememberCanvasArtwork
import com.cosmotune.music.ui.rememberIsForeground
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.*
import com.cosmotune.ui.sheets.CosmoDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

/** The host owns a separate, cancellable audio session. It never replaces the listener's queue. */
fun interface PreviewAudio {
    suspend fun play(song: Song, paused: () -> Boolean, onPosition: (Long) -> Unit)
}

const val PREVIEW_DURATION_MS = 30_000L
private val youtubeId = Regex("[a-zA-Z0-9_-]{11}")

/** Personal shelves have already been ranked by the on-device recommender. Keep their order. */
internal fun previewSongs(shelves: List<HomeShelf>, library: List<Song>): List<Song> {
    val items = shelves.asSequence().flatMap { it.items.asSequence() }.mapNotNull { item ->
        item.song ?: item.videoId?.let { Song(it, item.title, item.subtitle, item.thumbnailUrl) }
    }
    return (items + library.asSequence()).filter {
        it.videoId.matches(youtubeId) && it.title.isNotBlank() && !LocalPreferenceLearning.lessLikeThis(it)
    }.distinctBy { it.videoId }.take(30).toList()
}

@Composable
internal fun MusicPreviewFeed(
    suggestions: List<Song>,
    audio: PreviewAudio?,
    loading: Boolean,
    musicPlaying: Boolean,
    pauseMusic: () -> Unit,
    onDismiss: () -> Unit,
    playFull: (List<Song>, Int) -> Unit,
) {
    val foreground = rememberIsForeground()
    // Freeze the order once the first songs arrive. New shelves may arrive while a clip is playing.
    val songs = remember(suggestions.isEmpty()) { suggestions }
    val fonts = orbitFonts()
    val look = orbitLook()
    var index by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    var playingStarted by remember { mutableStateOf(false) }
    val song = songs.getOrNull(index)
    val currentMusicPlaying by rememberUpdatedState(musicPlaying)
    var position by remember(song, attempt) { mutableLongStateOf(0L) }
    var error by remember(song, attempt) { mutableStateOf(false) }
    var finished by remember(song, attempt) { mutableStateOf(false) }
    val shouldPause by rememberUpdatedState(paused || !foreground || musicPlaying)
    val currentAudio by rememberUpdatedState(audio)
    fun select(next: Int) {
        if (next !in songs.indices) return
        paused = false
        index = next
        attempt++
    }
    LaunchedEffect(foreground, musicPlaying) {
        if (!foreground || (playingStarted && musicPlaying)) onDismiss()
    }
    LaunchedEffect(song, attempt, audio != null) {
        val source = currentAudio ?: return@LaunchedEffect
        if (song == null) return@LaunchedEffect
        if (!playingStarted && currentMusicPlaying) {
            pauseMusic()
            val stopped = kotlinx.coroutines.withTimeoutOrNull(2500L) {
                while (currentMusicPlaying) kotlinx.coroutines.delay(50)
                true
            }
            if (stopped != true) {
                error = true
                return@LaunchedEffect
            }
        }
        playingStarted = true
        try {
            source.play(song, { shouldPause }) { position = it.coerceIn(0L, PREVIEW_DURATION_MS) }
            ensureActive()
            if (index < songs.lastIndex) select(index + 1) else finished = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = true
        }
    }
    CosmoDialog(onDismiss = onDismiss) {
        PreviewColumn { artworkWidth ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Previews", style = fonts.section, color = look.ink, modifier = Modifier.weight(1f))
                if (song != null) Text("${index + 1} / ${songs.size}", style = fonts.label, color = look.dim)
                OrbitRoundButton(CosmoIcons.Close, "Close previews", look.ink, onDismiss, Modifier.padding(start = 8.dp))
            }
            when {
                audio == null -> Text("Leave Listen Together to play previews.", style = fonts.body, color = look.dim)
                song == null -> Text(if (loading) "Getting your mix…" else "No songs available to preview yet.", style = fonts.body, color = look.dim)
                else -> {
                    Box(Modifier.widthIn(max = artworkWidth).fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(22.dp))
                        .pointerInput(index, songs) {
                            var distance = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { distance = 0f },
                                onDragEnd = {
                                    if (distance > 50.dp.toPx()) select(index - 1)
                                    if (distance < -50.dp.toPx()) select(index + 1)
                                },
                            ) { change, dx -> change.consume(); distance += dx }
                        }) {
                        AsyncImage(song.thumbnailUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        key(song.videoId, attempt) {
                            val art = rememberCanvasArtwork(song)
                            if (art != null) {
                                val sync = remember(art) {
                                    art.syncMap?.let { CanvasSyncSpec(it, art.videoDurationMs, { position }, { 0L }) }
                                }
                                CanvasArtworkPlayer(art, !shouldPause && !error && !finished && position > 0L,
                                    Modifier.fillMaxSize(), previewSync = sync)
                            }
                        }
                    }
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(song.title, style = fonts.section, color = look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(song.artist, style = fonts.body, color = look.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    OrbitProgressLine({ position.toFloat() / PREVIEW_DURATION_MS }, look.ink, Modifier.fillMaxWidth())
                    Text(when {
                        error -> "Preview unavailable. Try again or skip."
                        finished -> "End of previews"
                        position == 0L && !paused -> "Loading preview…"
                        else -> "${position / 1000} / 30 seconds"
                    }, style = fonts.label, color = look.dim)
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        OrbitRoundButton(CosmoIcons.Previous, "Previous preview", look.ink, { select(index - 1) }, enabled = index > 0)
                        val play = paused || finished || error
                        OrbitRoundButton(if (play) CosmoIcons.Play else CosmoIcons.Pause,
                            if (play) "Play preview" else "Pause preview", look.ink,
                            { if (error || finished) select(index) else paused = !paused }, size = 52.dp)
                        OrbitRoundButton(CosmoIcons.Next, "Next preview", look.ink, { select(index + 1) }, enabled = index < songs.lastIndex)
                    }
                    OrbitPillButton("Play full song", { playFull(songs, index) }, fonts, look, Modifier.fillMaxWidth(), primary = true)
                }
            }
        }
    }
}

@Composable
private fun PreviewColumn(content: @Composable ColumnScope.(Dp) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Keep the 4:5 cover. Reserve room for the two-line title, artist, status and controls
        // before sizing it. A short landscape window can still scroll the entire card.
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val controls = 246.dp + 142.dp * scale
        val artworkWidth = ((maxHeight - controls) * 0.8f).coerceIn(92.dp, 276.dp)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp).testTag("music:previews"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            content(artworkWidth)
        }
    }
}
