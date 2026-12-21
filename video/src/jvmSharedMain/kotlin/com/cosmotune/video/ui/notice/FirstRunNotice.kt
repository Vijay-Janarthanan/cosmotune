package com.cosmotune.video.ui.notice

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cosmotune.design.TypeScale
import com.cosmotune.ui.components.cosmoGlass
import com.cosmotune.ui.theme.CosmoRadii
import com.cosmotune.ui.theme.CosmoSpacing
import com.cosmotune.ui.theme.LocalCosmoColors
import com.cosmotune.ui.theme.LocalCosmoType
import com.cosmotune.video.graph.LocalVideoGraph
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_disclaimer_ok
import com.cosmotune.video.resources.video_disclaimer_text
import com.cosmotune.video.resources.video_disclaimer_title
import com.cosmotune.video.settings.VideoSettings
import com.cosmotune.video.settings.VideoSettingsRepository
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.orbit.OrbitActionPill
import com.cosmotune.ui.orbit.orbitFloatGroundColor
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import androidx.compose.runtime.getValue

/**
 * The first-run notice's place in a shell (spec 5.14): call it last in the box that holds the page, so it is drawn over everything.
 * It shows [FirstRunNotice] while the stored flag `firstRunSeen` is false and nothing afterwards; "Got it" sets the flag
 * ([acknowledgeFirstRun]), so the notice comes once. The phone shell and the desktop page both call it.
 *
 * Only a change of the flag recomposes it: no other setting does.
 */
@Composable
fun FirstRunNoticeLayer() {
    val settings = LocalVideoGraph.current.settings
    val shown by remember(settings) { settings.settings.map(::firstRunNoticeShown).distinctUntilChanged() }
        .collectAsState(firstRunNoticeShown(settings.settings.value))
    if (shown) FirstRunNotice(onDismiss = { acknowledgeFirstRun(settings) })
}

/** The notice is shown until the person has said "Got it". */
internal fun firstRunNoticeShown(settings: VideoSettings): Boolean = !settings.firstRunSeen

/** "Got it": keeps that the notice was seen, and changes nothing else. */
internal fun acknowledgeFirstRun(settings: VideoSettingsRepository) {
    settings.update { it.copy(firstRunSeen = true) }
}

/**
 * The notice itself (spec 5.14): a flat Orbit card over the page (radius 34, the dialog's ground, no glass, 20 dp of padding) with the title
 * "Before you watch", the disclaimer and a primary "Got it" button that calls [onDismiss]. It stands on a 40 % black scrim that takes
 * every touch, so the page below waits until the button is pressed; the button has the focus when the notice appears, so Enter does it
 * on the desktop. The card is at most 440 dp wide and keeps the page margin on a phone. Only the button closes it: a touch outside
 * does nothing, and Back or Escape leave the page as they always do.
 */
@Composable
fun FirstRunNotice(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val look = orbitLook()
    val fonts = orbitFonts()
    val title = stringResource(Res.string.video_disclaimer_title)
    val text = stringResource(Res.string.video_disclaimer_text)
    val ok = stringResource(Res.string.video_disclaimer_ok)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(
        modifier
            .fillMaxSize()
            // It comes in under the top edge: beside a top bar of the window's own, an edge to it read as a band across the page.
            .background(Brush.verticalGradient(0f to Color.Transparent, 1f to SCRIM, endY = with(LocalDensity.current) { 120.dp.toPx() }))
            // A pointer handler on the front sibling keeps the page behind it from seeing touches, clicks and the wheel.
            .pointerInput(Unit) { detectTapGestures() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(horizontal = CosmoSpacing.margin)
                .widthIn(max = CARD_MAX_WIDTH)
                .fillMaxWidth()
                .clip(CARD_SHAPE)
                .background(orbitFloatGroundColor(look))
                .semantics { paneTitle = title }
                .verticalScroll(rememberScrollState())
                .padding(CosmoSpacing.s5),
        ) {
            Text(
                text = title,
                style = fonts.section,
                color = look.ink,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(CosmoSpacing.s3))
            Text(
                text = text,
                style = fonts.body.copy(fontSize = 15.sp, lineHeight = 21.sp),
                color = look.dim,
            )
            Spacer(Modifier.height(CosmoSpacing.s5))
            OrbitActionPill(
                label = ok,
                onClick = onDismiss,
                fonts = fonts,
                look = look,
                modifier = Modifier.align(Alignment.End).focusRequester(focus).focusProperties {
                    // A keyboard or remote must not activate controls behind the scrim.
                    next = FocusRequester.Cancel
                    previous = FocusRequester.Cancel
                    up = FocusRequester.Cancel
                    down = FocusRequester.Cancel
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                },
                primary = true,
            )
        }
    }
}

/** `.scrim-dim`: the black behind a dialog, 40 % (the documented exception: the black scrims of sheets and dialogs). */
private val SCRIM = Color.Black.copy(alpha = 0.40f)

/** A flat Orbit card (the dialog's ground, no glass), radius 32. */
private val CARD_SHAPE = RoundedCornerShape(34.dp)

/** The width of the desktop's dialogs (spec 5.16: 440 dp); on a phone the card is the window less its margins. */
private val CARD_MAX_WIDTH = 440.dp
