package com.cosmotune.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cosmotune.music.data.model.QueueTier
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.playback.isMusicSuggestion
import com.cosmotune.music.playback.isMusicTrack
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitPageSection
import com.cosmotune.ui.orbit.OrbitSongRow
import com.cosmotune.ui.sheets.CosmoAlertDialog

/** Keep duplicate recordings and their exact positions. A tap jumps in the live queue, never starts a new one. */
class HomeMusicQueue private constructor(
    val upcoming: List<Song>,
    val inParty: Boolean,
    val jump: (Int) -> Unit,
) {
    fun origin(song: Song): String = when {
        song.queueTier == QueueTier.USER_QUEUE -> if (inParty) "Added in room" else "Added by you"
        song.isMusicSuggestion -> "Suggested"
        else -> song.playbackSource?.takeIf { it.isNotBlank() } ?: "In queue"
    }

    companion object {
        fun from(queue: List<Song>, current: Int, inParty: Boolean, onJump: (Int) -> Unit): HomeMusicQueue? {
            if (queue.getOrNull(current)?.isMusicTrack != true || current >= queue.lastIndex) return null
            val first = current + 1
            val end = (first until queue.size).firstOrNull { !queue[it].isMusicTrack } ?: queue.size
            if (end == first) return null
            return HomeMusicQueue(queue.subList(first, end), inParty) { onJump(first + it) }
        }
    }
}

@Composable
internal fun HomeUpNext(queue: HomeMusicQueue, wide: Boolean, side: Dp, fonts: OrbitFonts, look: OrbitLook) {
    var showAll by remember { mutableStateOf(false) }

    @Composable
    fun Track(index: Int, modifier: Modifier = Modifier) {
        val song = queue.upcoming[index]
        OrbitSongRow(
            title = song.title, subtitle = song.artist, cover = song.thumbnailUrl, fonts = fonts, look = look,
            onClick = { showAll = false; queue.jump(index) },
            modifier = modifier.testTag("music:home:next:$index"),
            trailing = {
                Text(
                    queue.origin(song), style = fonts.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (song.queueTier == QueueTier.USER_QUEUE) look.accent else look.dim,
                    modifier = Modifier.padding(start = 8.dp).widthIn(max = 108.dp),
                )
            },
        )
    }

    Column(Modifier.padding(horizontal = side).testTag("music:home:queue")) {
        OrbitPageSection("Up next", Modifier.padding(start = 4.dp, bottom = 2.dp), action = "Show all", onAction = { showAll = true })
        if (wide) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                repeat(3) { index ->
                    if (index < queue.upcoming.size) Track(index, Modifier.weight(1f))
                    else Spacer(Modifier.weight(1f))
                }
            }
        } else {
            repeat(minOf(2, queue.upcoming.size)) { Track(it, Modifier.fillMaxWidth()) }
        }
    }
    if (showAll) {
        CosmoAlertDialog(
            onDismissRequest = { showAll = false }, title = "Up next", dismissLabel = "Close", scroll = false,
            message = if (queue.inParty) null else "Changing language or region keeps songs you added in place.",
        ) {
            LazyColumn(Modifier.fillMaxWidth().testTag("music:home:queue:all")) {
                items(queue.upcoming.size) { index -> Track(index, Modifier.fillMaxWidth()) }
            }
        }
    }
}
