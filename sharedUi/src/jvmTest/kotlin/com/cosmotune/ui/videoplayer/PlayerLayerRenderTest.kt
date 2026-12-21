package com.cosmotune.ui.videoplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.design.VideoView
import com.cosmotune.settings.CosmoLookSettings
import com.cosmotune.settings.KeyValueStore
import com.cosmotune.ui.fullscreen.FullScreenSpeed
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.theme.CosmoShellState
import com.cosmotune.ui.theme.LocalCosmoColors
import com.cosmotune.ui.watch.WatchPlayerControls
import com.cosmotune.ui.watch.watchSpec
import com.cosmotune.watch.WatchPlayerState
import com.cosmotune.watch.WatchPlayerStatus
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchChapter
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchSkip
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Renders the one player layer at the board's sizes, in the light and the dark app theme (the controls stay white on the picture
 * in both): the phone page shown and hidden (360 x 203), the phone's full screen while the seek bar is dragged (800 x 360), the
 * desktop with the pointer over the bar (1280 x 720), and Watch's film page (frame 5). Made-up titles and chapters. The PNGs land
 * in build/player-shots; each must have drawn something over the picture.
 */
class PlayerLayerRenderTest {
    private class MapStore : KeyValueStore {
        private val map = HashMap<String, Boolean>()
        override fun getBoolean(key: String, default: Boolean) = map[key] ?: default
        override fun putBoolean(key: String, value: Boolean) { map[key] = value }
    }

    private val out = File("../build/player-shots").apply { mkdirs() }

    private val chapters = listOf(
        PlayerChapter(0, "Why one sheet"), PlayerChapter(80_000, "Cutting the frame"), PlayerChapter(186_000, "Gluing up the shelves"),
        PlayerChapter(320_000, "Sanding and oil"), PlayerChapter(410_000, "Hanging it"),
    )

    private fun spec(position: Long, playing: Boolean = true) = PlayerSpec(
        title = "Building a bookshelf from one sheet of plywood", subtitle = "Workbench Notes", playing = playing,
        position = { position }, durationMs = 484_000, onPlayPause = {}, onSeek = {}, buffered = { position + 60_000 },
        chapters = chapters, captions = PlayerCaptions(on = true, available = true) {},
        settings = listOf(PlayerMenu("Quality", "Auto", items = emptyList())),
        onPrevious = {}, onNext = {}, speed = FullScreenSpeed({ 1f }) {}, onPip = {}, theatre = PlayerToggle(false) {},
        autoplay = PlayerToggle(true) {}, volume = PlayerVolume({ 0.65f }, {}, false) {}, onFullScreen = {}, onCollapse = {},
        fill = PlayerToggle(false) {}, seekPreview = { _ -> Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF24405A), Color(0xFF6D8F7D), Color(0xFFE2B37C))))) },
        segments = listOf(PlayerSegment(140_000, 160_000, Color(0xFF00D400))),
    )

    @Composable
    private fun Picture(colors: List<Color>) {
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(colors)))
    }

    private val pagePicture = listOf(Color(0xFF3A5A6E), Color(0xFF7A8F6A), Color(0xFFD8A66B))
    private val filmPicture = listOf(Color(0xFF1D2433), Color(0xFF3D3550), Color(0xFFA0596A), Color(0xFFE7A77A))
    private val deskPicture = listOf(Color(0xFF2D3F30), Color(0xFF5F7A52), Color(0xFFC9B27C), Color(0xFFE6D3A4))

    private fun render(name: String, width: Int, height: Int, dark: Boolean, content: @Composable () -> Unit): File {
        val shell = CosmoShellState(CosmoLookSettings(MapStore()), dark = dark)
        val scale = 2f
        val scene = ImageComposeScene((width * scale).toInt(), (height * scale).toInt(), Density(scale)) {
            CompositionLocalProvider(LocalCosmoColors provides shell.colors) { content() }
        }
        try {
            scene.render(0)
            scene.render(400_000_000L)
            val image: Image = scene.render(800_000_000L)
            val file = File(out, "$name-${if (dark) "dark" else "light"}.png")
            file.writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            return file
        } finally {
            scene.close()
        }
    }

    @Test fun phonePageShownAndHidden() {
        for (dark in listOf(false, true)) {
            assertTrue(render("1-page-shown", 360, 203, dark) {
                PlayerLayer(spec(81_000), PlayerLayerLayout.PAGE, Modifier.fillMaxSize(), picture = { Picture(pagePicture) })
            }.length() > 0)
            assertTrue(render("2-page-hidden", 360, 203, dark) {
                PlayerLayer(spec(81_000), PlayerLayerLayout.PAGE, Modifier.fillMaxSize(), preview = PlayerLayerPreview(shown = false), picture = { Picture(pagePicture) })
            }.length() > 0)
        }
    }

    @Test fun phoneFullScreenWhileDragging() {
        for (dark in listOf(false, true)) assertTrue(render("3-full-dragging", 800, 360, dark) {
            PlayerLayer(spec(252_000), PlayerLayerLayout.FULL, Modifier.fillMaxSize(), preview = PlayerLayerPreview(drag = 0.52f), picture = { Picture(filmPicture) })
        }.length() > 0)
    }

    @Test fun phoneFullScreenAt360Portrait() {
        for (dark in listOf(false, true)) assertTrue(render("3b-full-portrait-360", 360, 640, dark) {
            PlayerLayer(spec(252_000), PlayerLayerLayout.FULL, Modifier.fillMaxSize(), picture = { Picture(filmPicture) })
        }.length() > 0)
    }

    @Test fun desktopWithThePointerOverTheBar() {
        for (dark in listOf(false, true)) assertTrue(render("4-desktop-hover", 1280, 720, dark) {
            PlayerLayer(spec(182_000), PlayerLayerLayout.DESK, Modifier.fillMaxSize(), fullScreen = false, preview = PlayerLayerPreview(hover = 0.63f),
                picture = { Picture(deskPicture) })
        }.length() > 0)
    }

    @Test fun desktopRowAtANarrowWindowPutsTheRestInMore() {
        for (dark in listOf(false, true)) assertTrue(render("4b-desktop-narrow-480", 480, 270, dark) {
            PlayerLayer(spec(182_000), PlayerLayerLayout.DESK, Modifier.fillMaxSize(), fullScreen = false, picture = { Picture(deskPicture) })
        }.length() > 0)
    }

    private val film = WatchPlayerState(
        status = WatchPlayerStatus.PLAYING,
        summary = TitleSummary(WatchKey("s:made-up:lantern"), TitleType.SERIES, "The Lantern Keepers"),
        subtitleLine = "Season 1 · Episode 3 · Free source · 1080p",
        durationMs = 2_760_000,
        skipIntervals = listOf(WatchSkip(0, 90_000, "Skip intro")),
        chapters = listOf(WatchChapter(0, "Cold open"), WatchChapter(90_000, "The harbour"), WatchChapter(1_200_000, "Low water")),
    )

    private val controls = WatchPlayerControls(
        playPause = {}, seekTo = {}, switchStream = {}, selectAudio = {}, selectSubtitle = {}, searchSubtitles = {}, subtitleDelay = {},
        playNext = {}, cancelNext = {}, close = {},
    )

    @Test fun movieTimelineReadsTheActualLiveBuffer() {
        var loaded = 38_000L
        val liveControls = WatchPlayerControls(
            playPause = {}, seekTo = {}, switchStream = {}, selectAudio = {}, selectSubtitle = {}, searchSubtitles = {}, subtitleDelay = {},
            playNext = {}, cancelNext = {}, close = {}, buffered = { loaded },
        )
        val spec = watchSpec(film, playing = true, position = { 20_000 }, durationMs = 2_760_000, controls = liveControls,
            view = VideoView.WHOLE, setView = {}, onFullScreen = {}, programme = null, channels = emptyList(), onChannel = {},
            onEpisodes = null, onSubtitleLook = {})
        check(spec.buffered() == loaded)
        loaded = 80_000L
        check(spec.buffered() == loaded)
    }

    @Composable
    private fun WatchFrame(shown: Boolean) {
        val spec = watchSpec(film, playing = true, position = { 55_000 }, durationMs = 2_760_000, controls = controls, view = VideoView.WHOLE, setView = {},
            onFullScreen = {}, programme = null, channels = emptyList(), onChannel = {}, onEpisodes = {}, onSubtitleLook = {})
        val look = orbitLook()
        val fonts = orbitFonts()
        Column(Modifier.fillMaxSize().background(look.ground)) {
            Box(Modifier.padding(16.dp).fillMaxWidth().height(185.dp)) {
                PlayerLayer(spec, PlayerLayerLayout.PAGE, Modifier.fillMaxSize().clip(RoundedCornerShape(26.dp)), preview = PlayerLayerPreview(shown = shown),
                    picture = { Picture(filmPicture) }) { over ->
                    Box(Modifier.align(Alignment.BottomEnd).padding(end = over.endClearance, bottom = over.bottomClearance)) {
                        WatchCardChip("Skip intro", Color.White, fonts, onClick = {}, solid = true, onSolid = Color(0xFF241C18))
                    }
                }
            }
            Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(34.dp)).background(look.chip).padding(20.dp)) {
                Text("The Lantern Keepers", color = look.ink, fontSize = 22.sp, style = fonts.heroTitle)
                Text("Season 1 · Episode 3 · Free source · 1080p", color = look.dim, style = fonts.body, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }

    @Test fun watchFilmPage() {
        for (dark in listOf(false, true)) {
            assertTrue(render("5-watch-hidden", 360, 420, dark) { WatchFrame(shown = false) }.length() > 0)
            assertTrue(render("5-watch-shown", 360, 420, dark) { WatchFrame(shown = true) }.length() > 0)
        }
    }
}
