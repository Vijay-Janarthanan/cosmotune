package com.cosmotune.ui.watch

import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.cosmotune.music.ui.graphics.forPixelAccess
import com.cosmotune.music.ui.graphics.toImageBitmap
import com.cosmotune.music.sharedui.resources.Res
import com.cosmotune.music.sharedui.resources.ic_logo
import com.cosmotune.watch.model.TitleSummary
import org.jetbrains.compose.resources.painterResource
import com.cosmotune.music.ui.theme.PictureUnderStatusBar
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.LocalOrbitFramePicture
import com.cosmotune.ui.orbit.LocalOrbitHeadActions
import com.cosmotune.ui.orbit.OrbitFramePicture
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.PEACH
import com.cosmotune.ui.orbit.WatchRoundButton
import com.cosmotune.ui.orbit.pictureStandIn
import com.cosmotune.ui.theme.CosmoColors
import com.cosmotune.ui.theme.CosmoPaletteState
import com.cosmotune.ui.theme.LocalCosmoColors

/*
 * The stage of a Watch page: a film's picture from edge to edge behind the top of the page, melting into its ground, with the title
 * and what to do with it at its foot. Home, a film, a series and Live TV each open with one; everything under it is small.
 */

/** Words and buttons on a picture: white on a darkened foot, the same in both themes. */
internal val ON_ART = OrbitLook(
    dark = true, ink = Color.White, dim = Color.White.copy(alpha = 0.86f), chip = Color(0xB02D292B), row = Color(0x333C3C40), accent = PEACH, ground = Color(0xFF141012),
)

/** What stands on a stage draws with the dark theme's colours, whatever the app's theme is. */
@Composable
internal fun OnArt(content: @Composable () -> Unit) {
    val colors = remember { CosmoColors(CosmoPaletteState(com.cosmotune.theme.OnePalette.of(true), true)) }
    CompositionLocalProvider(LocalCosmoColors provides colors, content = content)
}

/** Draws past the list's own padding, so a picture runs under the status bar and to both edges of the window. */
internal fun Modifier.bleed(padding: PaddingValues): Modifier = layout { measurable, constraints ->
    val top = padding.calculateTopPadding().roundToPx()
    val start = padding.calculateStartPadding(LayoutDirection.Ltr).roundToPx()
    val end = padding.calculateEndPadding(LayoutDirection.Ltr).roundToPx()
    val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth + start + end, constraints.maxHeight + top))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-start, -top) }
}

/** Keep the original frame. The title sits to its left on wide pages and underneath it on phones. */
@Composable
internal fun StageArt(url: Any?, key: String, wide: Boolean, modifier: Modifier = Modifier, ground: Brush = pictureStandIn(key)) {
    Box(
        modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            val shade = ON_ART.ground
            drawRect(Brush.verticalGradient(
                0f to shade.copy(alpha = if (wide) 0.88f else 0.65f),
                (if (wide) 0.27f else 0.13f) to Color.Transparent,
                (if (wide) 0.70f else 0.86f) to Color.Transparent, 1f to shade,
            ))
            if (wide) drawRect(Brush.horizontalGradient(
                0f to shade, 0.43f to shade.copy(alpha = 0.94f), 0.57f to shade.copy(alpha = 0.72f), 0.73f to Color.Transparent,
            ))
            else drawRect(Brush.horizontalGradient(0f to shade, 0.12f to Color.Transparent, 0.88f to Color.Transparent, 1f to shade))
        }.background(ground),
    ) {
        if (url != null && (url !is String || url.isNotBlank())) AsyncImage(url, null,
            Modifier.align(Alignment.CenterEnd).fillMaxWidth(if (wide) 0.60f else 1f).fillMaxHeight(),
            contentScale = ContentScale.Fit)
    }
}

internal fun stagePictureRoom(frame: WatchFrame): Dp =
    if (frame.wide) 12.dp else (frame.height * 0.22f).coerceIn(130.dp, 220.dp)

/** How tall a stage is: most of a phone's window and half a desktop's, never so tall that nothing shows under it. */
internal fun stageHeight(frame: WatchFrame): Dp =
    if (frame.wide) (frame.height * 0.62f).coerceIn(340.dp, 520.dp) else (frame.height * 0.66f - frame.padding.calculateTopPadding()).coerceIn(400.dp, 560.dp)

/** The room under a stage's last line, where the picture is already fading. */
internal val STAGE_FOOT = 62.dp

/** A stage of [height]: its [art] runs under the bars, [content] stands at its foot and [top], the page's head, over both. */
@Composable
internal fun WatchStage(height: Dp, frame: WatchFrame, art: @Composable () -> Unit, modifier: Modifier = Modifier, top: (@Composable () -> Unit)? = null, content: @Composable BoxScope.() -> Unit) {
    // In the desktop window the frame draws the picture, under the top bar and the sidebar; the page keeps its room and says where it is.
    val host = LocalOrbitFramePicture.current.takeIf { !frame.chrome }
    val backdrop: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize().background(ON_ART.ground)) { if (frame.wide) art() }
    }
    val shown by rememberUpdatedState(backdrop)
    val picture = remember(host) { host?.let { OrbitFramePicture { shown() } } }
    if (host != null && picture != null) DisposableEffect(host, picture) {
        host.value = picture
        onDispose { if (host.value === picture) host.value = null }
    }
    Box(modifier.fillMaxWidth().heightIn(min = height)) {
        if (picture == null) Box(Modifier.matchParentSize().bleed(frame.padding)) { backdrop() }
        else Box(Modifier.matchParentSize().onGloballyPositioned { picture.at(Rect(it.positionInWindow(), it.size.toSize())) })
        OnArt {
            // Measure the header at the actual font scale. Filters, Back and title actions must
            // never compete for the same vertical space, including after a desktop resize.
            Column(Modifier.fillMaxWidth().heightIn(min = height), verticalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.fillMaxWidth().testTag("watch:stage:header")) { top?.invoke() }
                Box(Modifier.fillMaxWidth().testTag("watch:stage:body")) {
                    if (!frame.wide) Box(Modifier.fillMaxWidth().height(stagePictureRoom(frame)).testTag("watch:stage:art")) { art() }
                    content()
                }
            }
        }
    }
}

/**
 * A title on its stage: the name (a tap on it is [onName]), what it is, its [actions] and whatever belongs [under] them; centred on
 * a phone, at the start on a wide page. The stage grows with the words at a large text size, so they never run up into the head.
 */
@Composable
internal fun StageWords(
    name: String, line: String?, height: Dp, fonts: OrbitFonts, frame: WatchFrame, modifier: Modifier = Modifier, blurb: String? = null,
    onName: (() -> Unit)? = null, under: (@Composable ColumnScope.() -> Unit)? = null, actions: @Composable RowScope.() -> Unit,
) {
    val wide = frame.wide
    val align = if (wide) TextAlign.Start else TextAlign.Center
    Box(modifier.fillMaxWidth().heightIn(min = height), contentAlignment = if (wide) Alignment.BottomStart else Alignment.BottomCenter) {
        Column(
            Modifier.padding(horizontal = frame.side + 6.dp).padding(top = 76.dp, bottom = STAGE_FOOT).widthIn(max = 520.dp),
            horizontalAlignment = if (wide) Alignment.Start else Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val size = when { wide -> 38.sp; name.length <= 16 -> 34.sp; name.length <= 34 -> 29.sp; else -> 25.sp }
            val press = remember { MutableInteractionSource() }
            Text(
                name, style = fonts.heroTitle.copy(fontSize = size, lineHeight = size * 1.1f), color = ON_ART.ink, textAlign = align, maxLines = 3, overflow = TextOverflow.Ellipsis,
                modifier = (if (onName == null) Modifier else Modifier.cosmoFocusRing(press, 10.dp).clickable(press, null, onClickLabel = "Open its page", onClick = onName)).semantics { heading() },
            )
            if (wide && !blurb.isNullOrBlank()) Text(blurb, style = fonts.body.copy(fontSize = 14.sp, lineHeight = 20.sp), color = ON_ART.dim, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 420.dp))
            if (!line.isNullOrBlank()) Text(line, style = fonts.title.copy(fontSize = 13.5.sp, lineHeight = 18.sp), color = ON_ART.dim, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
            if (!wide && !blurb.isNullOrBlank()) Text(blurb, style = fonts.body.copy(fontSize = 13.5.sp, lineHeight = 18.sp), color = ON_ART.dim, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 330.dp))
            under?.invoke(this)
        }
    }
}

// Some providers supply black lettering for a light page. Measure ink only, never the
// transparent space around it. Preserve coloured logos and use the title for blank art.
internal enum class StageInk { ORIGINAL, LIGHT, TEXT }

internal fun stageInk(image: ImageBitmap): StageInk {
    val row = IntArray(image.width)
    var opaque = 0
    var dark = 0
    var total = 0
    for (y in 0 until image.height step (image.height / 24).coerceAtLeast(1)) {
        image.readPixels(row, startY = y, width = image.width, height = 1)
        for (pixel in row) {
            total++
            if ((pixel ushr 24) < 112) continue
            opaque++
            if ((pixel shr 16 and 255) < 110 && (pixel shr 8 and 255) < 110 && (pixel and 255) < 110) dark++
        }
    }
    return when {
        opaque == 0 -> StageInk.TEXT
        dark * 4 < opaque * 3 -> StageInk.ORIGINAL
        opaque * 10 > total * 9 -> StageInk.TEXT
        else -> StageInk.LIGHT
    }
}

/** A logo is optional provider artwork. Keep a readable title during fetch and after a failed image request. */
@Composable
internal fun StageTitle(summary: TitleSummary, fonts: OrbitFonts, wide: Boolean, modifier: Modifier = Modifier, centered: Boolean = false) {
    val url = summary.logoUrl?.takeIf { it.isNotBlank() }
    val tv = LocalWatchTv.current
    val height = when { tv -> 66.dp; wide -> 88.dp; else -> 64.dp }
    val size = when { tv -> 31.sp; wide -> 40.sp; summary.name.length <= 20 -> 32.sp; else -> 26.sp }
    var ink by remember(url) { mutableStateOf(StageInk.TEXT) }
    val context = LocalPlatformContext.current
    val logo = remember(context, url) {
        url?.let { ImageRequest.Builder(context).data(it).size(960, 352).forPixelAccess().build() }
    }
    val loaded = ink != StageInk.TEXT
    Box(modifier.semantics(mergeDescendants = true) { heading() },
        contentAlignment = if (centered) Alignment.BottomCenter else Alignment.BottomStart) {
        if (logo != null) AsyncImage(
            model = logo, contentDescription = if (loaded) summary.name else null,
            alpha = if (loaded) 1f else 0f,
            colorFilter = if (ink == StageInk.LIGHT) ColorFilter.tint(ON_ART.ink) else null,
            modifier = Modifier.size(if (wide) 310.dp else 224.dp, height),
            alignment = if (centered) Alignment.BottomCenter else Alignment.BottomStart,
            contentScale = ContentScale.Fit,
            onSuccess = { result ->
                ink = try { stageInk(result.result.image.toImageBitmap()) } catch (_: Exception) { StageInk.TEXT }
            },
            onError = { ink = StageInk.TEXT },
        )
        if (!loaded) Text(summary.name, style = fonts.heroTitle.copy(fontSize = size, lineHeight = size * 1.2f),
            color = ON_ART.ink, textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun StageMetadata(line: String, fonts: OrbitFonts, modifier: Modifier = Modifier, centered: Boolean = false) {
    if (line.isBlank()) return
    Text(buildAnnotatedString {
        if (line.startsWith("★")) {
            withStyle(SpanStyle(color = Color(0xFFFFCC70))) { append("★") }
            append(line.drop(1))
        } else append(line)
    }, style = fonts.title.copy(fontSize = 15.sp, lineHeight = 21.sp), color = ON_ART.ink,
        textAlign = if (centered) TextAlign.Center else TextAlign.Start, modifier = modifier)
}

/** The same mark is used in the profile drawer. Keep the text readable in both themes. */
@Composable
fun WatchWordmark(fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(painterResource(Res.drawable.ic_logo), null, tint = com.cosmotune.ui.chrome.brandMarkColor(look.dark),
            modifier = Modifier.size(26.dp))
        Text(buildAnnotatedString {
            append("Watch")
            withStyle(SpanStyle(color = look.accent)) { append(".") }
        }, style = fonts.greeting.copy(fontSize = 23.sp, lineHeight = 28.sp), color = look.ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
    }
}

/** A round button on a picture. */
@Composable
internal fun StageButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, on: Boolean = false, enabled: Boolean = true, size: Dp = 44.dp) {
    Box(modifier.clip(CircleShape).background(if (on) Color.White else ON_ART.chip)) {
        WatchRoundButton(icon, label, ON_ART, onClick, ink = if (on) Color.Black else Color.White, size = size, enabled = enabled)
    }
}

/** The dots under a stage that turns: one for each title, the one shown drawn long; a press on a dot goes to its title. */
@Composable
internal fun StageDots(names: List<String>, current: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        names.forEachIndexed { i, name ->
            val press = remember { MutableInteractionSource() }
            Box(
                Modifier.cosmoFocusRing(press, 12.dp).clickable(press, null, onClickLabel = "Show $name", role = Role.Tab) { onPick(i) }
                    .semantics { contentDescription = name; selected = i == current }.size(36.dp, 42.dp),
                contentAlignment = Alignment.Center,
            ) { Box(Modifier.size(if (i == current) 20.dp else 7.dp, 7.dp).clip(CircleShape).background(if (i == current) PEACH else Color.White.copy(alpha = 0.5f))) }
        }
    }
}

/** The primary action stays distinct from the translucent secondary controls. */
@Composable
internal fun StagePlay(label: String, fonts: OrbitFonts, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector = CosmoIcons.Play) {
    val press = remember { MutableInteractionSource() }
    Row(
        modifier.cosmoFocusRing(press, 25.dp).heightIn(min = 48.dp).clip(CircleShape).background(PEACH).clickable(press, androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClick = onClick).padding(start = 16.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, null, tint = Color.Black, modifier = Modifier.size(20.dp))
        Text(label, style = fonts.title.copy(fontSize = 15.5.sp, lineHeight = 21.sp), color = Color.Black,
            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 245.dp))
    }
}

/** A tab's name over its stage with the mode's buttons at its end, on one line. */
@Composable
internal fun StageHead(title: String, fonts: OrbitFonts, frame: WatchFrame, actions: (@Composable () -> Unit)? = null) {
    val head = LocalOrbitHeadActions.current
    Row(
        Modifier.fillMaxWidth().padding(start = frame.side + 6.dp, end = frame.side, top = if (frame.wide) 20.dp else 10.dp).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (title == "Watch") WatchWordmark(fonts, ON_ART, Modifier.weight(1f)) else Text(
            buildAnnotatedString { append(title); withStyle(SpanStyle(color = ON_ART.accent)) { append(".") } },
            style = fonts.greeting, color = ON_ART.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { heading() },
        )
        actions?.invoke()
        head?.invoke(this)
    }
}

/** Says that this page starts with a picture, for as long as the picture is under the status bar: no band there, and light icons. */
@Composable
internal fun StageUnderBars(list: LazyListState) {
    DisposableEffect(list) { onDispose { PictureUnderStatusBar.release(list) } }
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.key == STAGE_KEY } }.collect {
            if (it) PictureUnderStatusBar.claim(list) else PictureUnderStatusBar.release(list)
        }
    }
}

internal const val STAGE_KEY = "watch:stage"

/** A page's round buttons over its picture: Back at the start ([onBack], null where the host draws its own) and [trailing] at the end. */
@Composable
internal fun StageBar(frame: WatchFrame, onBack: (() -> Unit)?, trailing: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = frame.side).padding(top = 6.dp).testTag("watch:back-head"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onBack != null) StageButton(CosmoIcons.ChevronLeft, "Back", onBack)
        Box(Modifier.weight(1f))
        trailing()
    }
}
