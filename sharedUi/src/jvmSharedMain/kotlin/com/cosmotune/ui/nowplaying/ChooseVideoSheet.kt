package com.cosmotune.ui.nowplaying

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.cosmotune.music.data.canvas.CanvasVideoPicks
import com.cosmotune.music.data.canvas.OpenCanvasProvider
import com.cosmotune.music.data.canvas.VideoChoice
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.durationMillis
import com.cosmotune.music.ui.player.PlayerDrawer
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLabel
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.clock
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import dev.chrisbanes.haze.HazeState

/**
 * "Choose the video" (the Now Playing board, section E), opened from More: the videos found for the song as flat 60 dp rows (the
 * 16:9 still with its length, the title, "channel · length"), the one playing ([current]) in peach with a check, and "No video"
 * last under a hairline. A pick is the manual-video path of the lookup ([CanvasVideoPicks]: the lookup then measures that video
 * alone, with `videoId`), kept for the song; the host's remembered answer is dropped first, so the song is looked up again.
 */
@Composable
internal fun ChooseVideoSheet(
    song: Song, current: String?, hazeState: HazeState, onPick: (String?, VideoChoice?) -> Unit,
    onWatch: ((VideoChoice) -> Unit)?, onDismiss: () -> Unit,
) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val seconds = song.durationMillis() / 1_000L
    val choices by key(song.videoId, song.title, song.artist, song.albumName, seconds) {
        produceState(OpenCanvasProvider.cachedChoices(song.title, song.artist, song.albumName, seconds)) {
            if (value == null) value = OpenCanvasProvider.videoChoices(song.title, song.artist, song.albumName, seconds)
        }
    }
    val picked = CanvasVideoPicks.pick(song.title, song.artist)
    val lookups by OpenCanvasProvider.status.collectAsState()
    val lookup = lookups[OpenCanvasProvider.lookupKey(song.title, song.artist)]
    PlayerDrawer(hazeState, "Choose the video", onDismiss, titleGap = 4.dp) {
        val preview = OpenCanvasProvider.unconfirmedChoice(song.videoId)
        val results = if (preview == null) choices else {
            val described = choices.orEmpty().find { it.videoId == preview.videoId } ?: preview
            listOf(described) + choices.orEmpty()
        }
        val found = CanvasVideoPicks.rows(picked, current, results)
        Text(
            when {
                picked != null && picked != CanvasVideoPicks.NO_VIDEO && lookup?.selectionFailed == true -> lookup.message
                choices == null && found.isNotEmpty() -> "Looking for more videos…"
                choices == null -> "Looking for this song's videos…"
                found.isEmpty() -> "No videos available right now"
                found.size == 1 -> "1 video found for this song"
                else -> "${found.size} videos found for this song"
            },
            style = fonts.body, color = look.dim, modifier = Modifier.padding(bottom = 8.dp),
        )
        Column(Modifier.fillMaxWidth().testTag("nowplaying:choose-video")) {
            found.forEach { choice ->
                val on = choice.videoId == (picked ?: current)
                VideoChoiceRow(
                    title = choice.title, line = listOfNotNull(
                        "Timing unverified".takeIf { choice.videoId == preview?.videoId },
                        choice.channel.takeIf { it.isNotBlank() },
                    ).joinToString(" · "),
                    on = on, fonts = fonts, look = look, onClick = { onPick(choice.videoId, choice) },
                    onWatch = onWatch?.let { watch -> { watch(choice) } },
                    still = { m ->
                        Box(m) {
                            AsyncImage(choice.thumbnailUrl, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                            if (onWatch != null) Icon(
                                CosmoIcons.Play, "Play ${choice.title} in Video mode",
                                tint = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier.align(Alignment.CenterStart).padding(start = 6.dp)
                                    .size(26.dp).background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.7f), CircleShape)
                                    .padding(3.dp),
                            )
                            if (choice.durationSec > 0) Text(
                                clock(choice.durationSec * 1000), style = fonts.label, color = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(3.dp)
                                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.7f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
                            )
                        }
                    },
                )
            }
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(look.ink.copy(alpha = 0.12f)))
            if (picked != null) VideoChoiceRow(
                title = "Use automatic matching", line = "Clear your choice for this song", on = false,
                fonts = fonts, look = look, onClick = { onPick(null, null) },
                still = { m -> Box(m.background(look.chip), contentAlignment = Alignment.Center) { Icon(CosmoIcons.Video, null, tint = look.dim, modifier = Modifier.size(22.dp)) } },
            )
            VideoChoiceRow(
                title = "No video", line = "Play the song with its cover", on = picked == CanvasVideoPicks.NO_VIDEO,
                fonts = fonts, look = look, onClick = { onPick(CanvasVideoPicks.NO_VIDEO, null) },
                still = { m -> Box(m.background(look.chip), contentAlignment = Alignment.Center) { Icon(CosmoIcons.VideoOff, null, tint = look.dim, modifier = Modifier.size(22.dp)) } },
            )
            OrbitLabel(
                "Your pick is saved for this song. It can use your signed-in YouTube session.",
                fonts, look.dim, Modifier.padding(top = 14.dp, bottom = 4.dp),
            )
        }
    }
}

/** Watching the original video is independent of changing the song's saved visual. */
@Composable
private fun VideoChoiceRow(
    title: String, line: String, on: Boolean, fonts: OrbitFonts, look: OrbitLook, onClick: () -> Unit,
    onWatch: (() -> Unit)? = null,
    still: @Composable (Modifier) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val thumbnail = Modifier.size(85.dp, 48.dp).clip(RoundedCornerShape(10.dp))
        if (onWatch != null) still(thumbnail.clickable(role = Role.Button, onClick = onWatch))
        Row(
            Modifier.weight(1f).heightIn(min = 60.dp).clip(RoundedCornerShape(12.dp))
                .selectable(selected = on, role = Role.RadioButton, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onWatch == null) still(thumbnail)
            Column(Modifier.weight(1f).padding(start = 12.dp, top = 4.dp, bottom = 4.dp)) {
                Text(title, style = fonts.title, color = if (on) look.accent else look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (line.isNotBlank()) Text(line, style = fonts.body, color = look.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                if (on) Box(Modifier.size(24.dp).background(look.accent, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(CosmoIcons.Check, "Chosen", tint = look.ground, modifier = Modifier.size(16.dp))
                } else Box(Modifier.size(22.dp).border(2.dp, look.dim.copy(alpha = 0.6f), CircleShape))
            }
        }
    }
}
