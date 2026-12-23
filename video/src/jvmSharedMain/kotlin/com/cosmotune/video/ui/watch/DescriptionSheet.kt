package com.cosmotune.video.ui.watch

import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.orbitSheetGroundColor
import com.cosmotune.video.ui.library.OrbitGroupLabel
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.theme.CosmoRadii
import com.cosmotune.ui.theme.CosmoSpacing
import com.cosmotune.ui.theme.LocalCosmoColors
import com.cosmotune.ui.theme.LocalCosmoType
import com.cosmotune.ui.theme.tabular
import com.cosmotune.video.design.VideoMetrics
import com.cosmotune.video.design.VideoText
import com.cosmotune.video.model.Chapter
import com.cosmotune.video.model.Description
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_chapters
import com.cosmotune.video.resources.video_description
import com.cosmotune.video.resources.video_original_title
import com.cosmotune.video.ui.blocks.ThumbnailFrame
import com.cosmotune.video.ui.blocks.rememberMetaStyle
import com.cosmotune.video.ui.blocks.rememberTitleStyle
import com.cosmotune.video.ui.blocks.videoClickable
import com.cosmotune.music.sharedui.resources.cosmo_close
import org.jetbrains.compose.resources.stringResource
import com.cosmotune.music.sharedui.resources.Res as SharedRes
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip

/*
 * The description sheet (spec 5.4: "the full text with tappable timestamps and links, then the chapters as rows with a 96 x 54
 * frame"). It stands where the comments sheet stands: an attached sheet (Orbit: the sheet ground, 32 dp top corners, no glass) whose
 * top sits at the bottom of the player, so the video keeps playing above it while a timestamp or a chapter is tried. The caller places
 * it with the modifier and closes it on Back.
 */

private val SHEET_SHAPE = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
private val HEADER_PAD_START = 20.dp
private val HEADER_PAD_END = 8.dp
private val HEADER_PAD_V = 4.dp
private val CLOSE_BUTTON = 40.dp
private val BODY_GAP = 8.dp
private val ORIGINAL_GAP = 4.dp
private val TEXT_TOP = 12.dp
private val SHEET_END = 16.dp

/** A chapter's frame (spec 5.4: 96 x 54; `rSm`, a row's thumb). */
private val CHAPTER_FRAME_W = 96.dp
private val CHAPTER_FRAME_H = 54.dp
private val CHAPTER_FRAME_SHAPE = RoundedCornerShape(CosmoRadii.rSm)

/**
 * The sheet: "Description" and a close button at its head; under it, scrolling, the [title], the [originalTitle] when DeArrow
 * replaced it, the [meta] line, the full [description] (its timestamps call [onSeek], its links open the browser) and the
 * [chapters] as rows that seek. [onDismiss] is the close button.
 */
@Composable
internal fun DescriptionSheet(
    title: String,
    originalTitle: String?,
    meta: String,
    description: Description,
    chapters: List<Chapter>,
    onSeek: (Long) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    chapterIndex: Int = -1,
    /** What the navigation bar takes at the foot: the sheet's ground runs on under it and only the text stops clear of it. */
    bottom: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val look = orbitLook()
    val fonts = orbitFonts()
    val heading = stringResource(Res.string.video_description)
    Column(
        modifier
            .fillMaxSize()
            .clip(SHEET_SHAPE)
            .background(orbitSheetGroundColor(look)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = HEADER_PAD_START, end = HEADER_PAD_END, top = HEADER_PAD_V, bottom = HEADER_PAD_V),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                heading,
                style = fonts.section,
                color = look.ink,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            OrbitRoundButton(
                icon = CosmoIcons.Close,
                label = stringResource(SharedRes.string.cosmo_close),
                ink = look.ink,
                onClick = onDismiss,
                size = CLOSE_BUTTON,
            )
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(top = BODY_GAP, bottom = SHEET_END + bottom)) {
            DescriptionBody(title, originalTitle, meta, description, onSeek)
            if (chapters.isNotEmpty()) {
                OrbitGroupLabel(stringResource(Res.string.video_chapters))
                chapters.forEachIndexed { index, chapter -> ChapterRow(chapter, onSeek, current = index == chapterIndex) }
            }
        }
    }
}

/** The sheet's text: the title, the original title, the meta line and the whole description with its links. */
@Composable
private fun DescriptionBody(title: String, originalTitle: String?, meta: String, description: Description, onSeek: (Long) -> Unit) {
    val look = orbitLook()
    val fonts = orbitFonts()
    val type = LocalCosmoType.current
    val titleStyle = remember(fonts) { fonts.heroTitle.copy(fontSize = 21.sp, lineHeight = 25.sp) }
    val textStyle = remember(type, description.text) { type.descriptionStyle(description.text) }
    val text = rememberDescriptionText(description, onSeek)
    Column(Modifier.fillMaxWidth().padding(horizontal = CosmoSpacing.margin)) {
        Text(title, style = titleStyle, color = look.ink)
        if (originalTitle != null) {
            val line = stringResource(Res.string.video_original_title) + ": " + originalTitle
            Text(line, style = fonts.body, color = look.dim, modifier = Modifier.padding(top = ORIGINAL_GAP))
        }
        if (meta.isNotEmpty()) Text(meta, style = fonts.label, color = look.dim, modifier = Modifier.padding(top = ORIGINAL_GAP))
        if (description.text.isNotEmpty()) {
            Text(text, style = textStyle, color = look.ink, modifier = Modifier.padding(top = TEXT_TOP))
        }
    }
}

/**
 * A chapter (spec 5.4) as an Orbit row: radius 22, the page's ink at 5 %, its 96 x 54 frame (radius 14), the title up to two lines
 * and its start time in the mono label face; a tap seeks to the chapter ([onSeek]). One button for assistive technology. The sheet
 * and the watch pages' Chapters chip both list these.
 */
@Composable
internal fun ChapterRow(chapter: Chapter, onSeek: (Long) -> Unit, modifier: Modifier = Modifier, current: Boolean = false) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val time = VideoText.duration(chapter.startMs / 1000)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = CosmoSpacing.margin, vertical = 4.dp)
            .semantics { selected = current }
            .videoClickable(14.dp, { onSeek(chapter.startMs) }, null,
                surface = Modifier.clip(RoundedCornerShape(14.dp)).background(if (current) look.accent.copy(alpha = 0.16f) else look.row))
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!chapter.thumbnailUrl.isNullOrBlank()) {
            ThumbnailFrame(url = chapter.thumbnailUrl, modifier = Modifier.size(CHAPTER_FRAME_W, CHAPTER_FRAME_H), shape = RoundedCornerShape(10.dp))
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            if (chapter.title.isNotBlank()) Text(chapter.title, style = fonts.title.copy(fontSize = 14.sp, lineHeight = 19.sp),
                color = look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(time, style = fonts.label, color = if (current) look.accent else look.dim, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
        }
        if (current) androidx.compose.material3.Icon(CosmoIcons.Play, null, tint = look.accent, modifier = Modifier.size(22.dp))
    }
}
