package com.cosmotune.ui.nowplaying

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.playback.PlaybackPosition
import com.cosmotune.music.ui.player.PlayerScrub
import com.cosmotune.settings.CosmoLookSettings
import com.cosmotune.settings.KeyValueStore
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.theme.CosmoShellState
import com.cosmotune.ui.theme.LocalCosmoColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The player's controls laid out for real at the widths they get: no button is lost, and nothing runs past the column or over another. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class NowPlayingControlsTest {
    private class MapStore : KeyValueStore {
        private val map = HashMap<String, Boolean>()
        override fun getBoolean(key: String, default: Boolean) = map[key] ?: default
        override fun putBoolean(key: String, value: Boolean) { map[key] = value }
    }

    private val shell = CosmoShellState(CosmoLookSettings(MapStore()), dark = true)

    private val transport = NowPlayingTransport(
        song = Song(videoId = "controls", title = "A title that is long enough to need a second line", artist = "Someone", thumbnailUrl = null, fromAutoplay = false),
        coverUrl = null, isPlaying = true, position = PlaybackPosition().apply { report(60_000L); advancing = false }, durationMs = 200_000L,
        scrub = PlayerScrub(), liked = false, shuffle = false, repeatMode = 0, hasPrevious = true, hasNext = true, onPlayPause = {},
        onPrevious = {}, onNext = {}, onToggleShuffle = {}, onCycleRepeat = {}, onToggleLike = {}, onSeekFraction = {}, onOpenArtist = {},
    )

    private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }

    private fun check(width: Int, modes: Boolean) {
        val shuffle = CardButton(CosmoIcons.Shuffle, "Shuffle", {}).takeIf { modes }
        val repeat = CardButton(CosmoIcons.Repeat, "Repeat", {}).takeIf { modes }
        val foot = listOf("Lyrics", "Video", "Devices", "Sleep timer", "Up next").map { CardButton(CosmoIcons.Lyrics, it, {}) }
        val scene = ImageComposeScene(width = width, height = 500, density = Density(1f)) {
            CompositionLocalProvider(LocalCosmoColors provides shell.coverColors) {
                val fonts = orbitFonts()
                val look = orbitLook()
                Column(Modifier.width(width.dp).testTag("column")) {
                    NowPlayingTitle(transport, fonts, look, CardButton(CosmoIcons.Heart, "Like", {}), more = { Box(Modifier.width(38.dp)) })
                    NowPlayingSeek(transport, fonts, look, quality = null)
                    NowPlayingButtons(transport, look, CardButton(CosmoIcons.Previous, "Previous", {}), CardButton(CosmoIcons.Next, "Next", {}), start = shuffle, end = repeat)
                    NowPlayingFoot(foot, look)
                }
            }
        }
        try {
            scene.render()
            scene.render(100_000_000L)
            val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.all() }
            fun named(name: String): Rect = nodes.first { name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.boundsInRoot
            fun tagged(tag: String): Rect = nodes.first { it.config.getOrNull(SemanticsProperties.TestTag) == tag }.boundsInRoot
            val row = listOfNotNull("Shuffle".takeIf { modes }, "Previous", "Next", "Repeat".takeIf { modes }).map(::named)
            row.zipWithNext { a, b -> assertTrue(a.right <= b.left + 0.5f, "$width: ${a.right} then ${b.left}") }
            for (r in row + foot.map { named(it.label) }) assertTrue(r.left >= 0f && r.right <= width + 0.5f, "$width: $r stays in the column")
            assertTrue(tagged("nowplaying:card:seek").top >= tagged("nowplaying:title").bottom, "the line is under the title")
            assertTrue(tagged("nowplaying:transport").top >= tagged("nowplaying:card:times").bottom, "the buttons are under the times")
            assertEquals(5, foot.map { named(it.label).left }.distinct().size, "every icon of the pill has its own place")
        } finally {
            scene.close()
        }
    }

    @Test fun aNarrowPhone() = check(width = 312, modes = false)
    @Test fun aPhone() = check(width = 342, modes = false)
    @Test fun theDesktopColumnWithShuffleAndRepeat() = check(width = 360, modes = true)
}
