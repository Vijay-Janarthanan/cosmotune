package com.cosmotune.ui.nowplaying

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cosmotune.music.playback.recovery.PlaybackReconnectStatus
import com.cosmotune.music.ui.theme.stableStatusBarInsets
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.shell.LocalCosmoPlayerDismiss
import com.cosmotune.ui.shell.WindowCaptionArea
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

/**
 * Now Playing on a phone held upright (the Moonlight board): the [sky] over the whole screen, the grab line that closes the page, the
 * song's picture ([media]) in the room above, and at the foot, in the same place whatever is open, the song's title ([title], gone
 * while a [panel] is open: the panel's own small header says it), what is switched on ([status]) and the [controls]. Everything keeps
 * clear of the status bar (its stable inset, so hiding it moves nothing), the navigation bar and the cutout.
 */
@Composable
internal fun NowPlayingPhone(
    hazeState: HazeState,
    sky: @Composable (Modifier) -> Unit,
    grab: @Composable () -> Unit,
    media: @Composable (Modifier) -> Unit,
    panel: (@Composable (Modifier) -> Unit)?,
    title: @Composable (Modifier) -> Unit,
    controls: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    status: (@Composable (Modifier) -> Unit)? = null,
) {
    Box(modifier.fillMaxSize().hazeSource(hazeState)) {
        sky(Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().playerInsets().padding(bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            WindowCaptionArea(Modifier.fillMaxWidth()) { grab() }
            if (panel != null) {
                Box(Modifier.weight(1f).widthIn(max = COLUMN_MAX).fillMaxWidth().padding(horizontal = PANEL_SIDE)) { panel(Modifier.fillMaxSize()) }
                Spacer(Modifier.height(8.dp))
            } else {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { media(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 6.dp)) }
                if (status != null) status(Modifier.widthIn(max = COLUMN_MAX).fillMaxWidth().padding(top = 10.dp))
                title(Modifier.widthIn(max = COLUMN_MAX).fillMaxWidth().padding(horizontal = PHONE_SIDE).padding(top = 14.dp, bottom = 14.dp))
            }
            controls(Modifier.widthIn(max = COLUMN_MAX).fillMaxWidth().padding(horizontal = PHONE_SIDE))
        }
    }
}

/**
 * The phone on its side, without Cinema (Cinema is what turning the phone shows a video as; leaving it lands here): the picture or the
 * open [panel] on the left, the title and the controls on the right.
 */
@Composable
internal fun NowPlayingPhoneLandscape(
    hazeState: HazeState,
    sky: @Composable (Modifier) -> Unit,
    grab: @Composable () -> Unit,
    media: @Composable (Modifier) -> Unit,
    panel: (@Composable (Modifier) -> Unit)?,
    title: @Composable (Modifier) -> Unit,
    controls: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    status: (@Composable (Modifier) -> Unit)? = null,
) {
    Box(modifier.fillMaxSize().hazeSource(hazeState)) {
        sky(Modifier.fillMaxSize())
        Row(Modifier.fillMaxSize().playerInsets().padding(horizontal = PHONE_SIDE, vertical = 10.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { if (panel != null) panel(Modifier.fillMaxSize()) else media(Modifier.fillMaxSize()) }
            Spacer(Modifier.width(24.dp))
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                grab()
                if (status != null) status(Modifier.fillMaxWidth().padding(bottom = 8.dp))
                if (panel == null) title(Modifier.fillMaxWidth().padding(bottom = 10.dp))
                controls(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Modifier.playerInsets(): Modifier = windowInsetsPadding(stableStatusBarInsets())
    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))

/**
 * The short line at the top of the page: a pull down on the page closes it, and so does a tap here. While a dropped connection is being
 * waited out the line says so.
 */
@Composable
internal fun NowPlayingGrab(fonts: OrbitFonts, look: OrbitLook) {
    val dismiss = LocalCosmoPlayerDismiss.current
    val waiting by PlaybackReconnectStatus.reconnecting.collectAsState()
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = dismiss).semantics(mergeDescendants = true) { contentDescription = "Close the player" }
                .width(160.dp).height(44.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            Box(Modifier.size(38.dp, 5.dp).background(look.ink.copy(alpha = 0.5f), CircleShape))
            if (waiting != null) Text(PlaybackReconnectStatus.LABEL, style = fonts.label, color = look.dim, maxLines = 1)
        }
    }
}

/** What is switched on (the sleep timer, repeat, Automix and the rest), centred; wider than the phone it scrolls sideways. */
@Composable
internal fun PhoneStatus(modifier: Modifier, status: @Composable () -> Unit) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = PHONE_SIDE),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) { status() }
    }
}

private val PHONE_SIDE = 28.dp
/** A panel's words stand [PANEL_INSET] further in: its rows' light reaches that far past them. */
private val PANEL_SIDE = 12.dp
internal val PANEL_INSET = 8.dp

/** The widest the words and the controls grow on a tablet held upright. */
private val COLUMN_MAX = 560.dp

/** Fades the first [top] and the last [foot] of a panel out, over an offscreen copy of it, so a list never ends in a hard cut. */
internal fun Modifier.panelFade(top: Dp = 0.dp, foot: Dp = 28.dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val low = foot.toPx().coerceAtMost(size.height / 2f)
        val high = top.toPx().coerceAtMost(size.height / 2f)
        drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - low, endY = size.height),
            topLeft = Offset(0f, size.height - low), blendMode = BlendMode.DstIn)
        if (high > 0f) drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = 0f, endY = high), size = Size(size.width, high), blendMode = BlendMode.DstIn)
    }
