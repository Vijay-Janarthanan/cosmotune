package com.cosmotune.ui.nowplaying

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import com.cosmotune.music.ui.theme.stableStatusBarInsets
import com.cosmotune.ui.shell.WindowCaptionArea
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

/**
 * Now Playing in a wide window (the desktop, or a tablet on its side; the Moonlight board): the [sky] over the whole window, the song on
 * the left and the open [panel] (the lyrics, Up next, Related) on the right, over the pill of icons ([foot]) at its bottom end.
 *
 * On the left the picture ([media]) and, under it and exactly as wide, the [title] and the [controls]. The picture is as large as the
 * window allows: a square cover ([aspect] 1), a video at its own shape, or all the room (null: the video shown as Fill). [more] is
 * what the page adds under the controls ([moreHeight] tall).
 *
 * The [topRow] lies in the window's caption area, so an empty stretch of it still moves the window. Everything is marked as what the
 * sheets blur ([hazeState]) and keeps clear of the system bars and the cutout.
 */
@Composable
internal fun NowPlayingWide(
    hazeState: HazeState,
    sky: @Composable (Modifier) -> Unit,
    topRow: @Composable (Modifier) -> Unit,
    aspect: Float?,
    media: @Composable (Modifier) -> Unit,
    title: @Composable (Modifier) -> Unit,
    controls: @Composable (Modifier) -> Unit,
    panel: @Composable (Modifier) -> Unit,
    foot: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    moreHeight: Dp = 0.dp,
    more: @Composable (Modifier) -> Unit = {},
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    // The status bar's stable inset is folded in: hiding the bar in the player drops it out of systemBars, and the layout keeps its place.
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout).union(stableStatusBarInsets())
    val left = with(density) { insets.getLeft(density, direction).toDp() }
    val top = with(density) { insets.getTop(density).toDp() }
    val right = with(density) { insets.getRight(density, direction).toDp() }
    val bottom = with(density) { insets.getBottom(density).toDp() }
    Box(modifier.fillMaxSize().hazeSource(hazeState)) {
        sky(Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().padding(start = left, end = right, bottom = bottom + 24.dp)) {
            WindowCaptionArea(Modifier.fillMaxWidth()) { topRow(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = top + 18.dp)) }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                BoxWithConstraints(
                    Modifier.weight(if (aspect == 1f) 0.46f else 0.56f).fillMaxHeight().padding(start = 48.dp, end = 24.dp), contentAlignment = Alignment.Center,
                ) {
                    val room = (maxHeight - UNDER_MEDIA - moreHeight).coerceAtLeast(140.dp)
                    val across = when (aspect) {
                        null -> maxWidth
                        1f -> room.coerceAtMost(COVER_MAX)
                        else -> room * aspect
                    }.coerceAtMost(maxWidth)
                    // The words and the controls never get narrower than their own row, however low the window is.
                    val column = across.coerceAtLeast(CONTROLS_MIN).coerceAtMost(maxWidth)
                    Column(Modifier.width(column), horizontalAlignment = Alignment.CenterHorizontally) {
                        media(Modifier.width(across).height(if (aspect == null) room else (across / aspect).coerceAtMost(room)))
                        Spacer(Modifier.height(20.dp))
                        title(Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                        controls(Modifier.fillMaxWidth())
                        if (moreHeight > 0.dp) more(Modifier.fillMaxWidth().height(moreHeight))
                    }
                }
                Column(Modifier.weight(if (aspect == 1f) 0.54f else 0.44f).fillMaxHeight().padding(start = 24.dp, end = 40.dp, top = 12.dp)) {
                    Box(Modifier.weight(1f).fillMaxWidth()) { panel(Modifier.fillMaxSize()) }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) { foot(Modifier) }
                }
            }
        }
    }
}

/** The open panel, crossing over to the next in [PANEL_FADE_MS]. */
@Composable
internal fun NowPlayingPanelSwitch(
    panel: NowPlayingPanel,
    lyrics: @Composable (Modifier) -> Unit,
    upNext: @Composable (Modifier) -> Unit,
    related: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(panel, modifier, transitionSpec = { fadeIn(tween(PANEL_FADE_MS)) togetherWith fadeOut(tween(PANEL_FADE_MS)) }, label = "panel") { shown ->
        when (shown) {
            NowPlayingPanel.UP_NEXT -> upNext(Modifier.fillMaxSize())
            NowPlayingPanel.RELATED -> related(Modifier.fillMaxSize())
            else -> lyrics(Modifier.fillMaxSize())
        }
    }
}

/** What stands under the picture: the gap, the title, the seek line with its times, and the buttons. */
private val UNDER_MEDIA = 222.dp
private val COVER_MAX = 480.dp
private val CONTROLS_MIN = 340.dp
