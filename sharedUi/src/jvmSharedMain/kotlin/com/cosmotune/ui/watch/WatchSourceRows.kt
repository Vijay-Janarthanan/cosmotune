package com.cosmotune.ui.watch

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.PEACH
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.WatchRoundButton
import com.cosmotune.watch.SourcesState
import com.cosmotune.watch.WatchDownload
import com.cosmotune.watch.WatchDownloads
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.watchAudio
import com.cosmotune.watch.watchDelivery
import com.cosmotune.watch.watchQuality
import com.cosmotune.watch.watchRuntime
import com.cosmotune.watch.watchSize
import com.cosmotune.watch.watchSubtitleLanguages
import com.cosmotune.watch.watchVideo

/** The same secondary control beside Play, on each episode, and in the picker. */
@Composable
internal fun SourcePill(
    text: String?, icon: ImageVector?, fonts: OrbitFonts, look: OrbitLook,
    modifier: Modifier = Modifier, label: String? = null, opens: Boolean = false, selected: Boolean = false,
    fill: Color = if (selected) look.accent.copy(alpha = 0.16f) else look.chip,
    height: Dp = 44.dp, onClick: () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    val ink = if (selected) look.accent else look.ink
    Row(
        modifier.heightIn(min = height).cosmoFocusRing(press, height / 2).clip(CircleShape).background(fill)
            .clickable(press, LocalIndication.current, role = Role.Button, onClick = onClick)
            .then(if (label == null) Modifier else Modifier.semantics { contentDescription = label })
            .then(if (text == null) Modifier.size(height) else Modifier.padding(horizontal = 13.dp, vertical = 8.dp)),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, null, tint = ink, modifier = Modifier.size(if (text == null) 20.dp else 18.dp))
        if (text != null) Text(text, style = fonts.chip, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 210.dp))
        if (opens) Icon(CosmoIcons.ChevronDown, null, tint = ink, modifier = Modifier.size(16.dp))
    }
}

@Composable
internal fun SourceFailure(
    sources: SourcesState, id: String, retry: (Set<String>) -> Unit, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier,
) {
    val cause = if (id in sources.timedOut) "Timed out" else "Unavailable"
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(CosmoIcons.Clock, null, tint = look.dim, modifier = Modifier.size(19.dp))
        Text("${sources.providerName(id)} · $cause", style = fonts.body, color = look.dim, modifier = Modifier.weight(1f))
        WatchCardChip("Retry", look.ink, fonts, onClick = { retry(if (id == "lookup") emptySet() else setOf(id)) },
            enabled = sources.done, modifier = Modifier.testTag("watch:source:retry:$id"))
    }
}

internal fun SourcesState.providerName(id: String): String =
    sourceNames[id]?.takeIf { it.isNotBlank() } ?: if (id == "lookup") "Source lookup" else "Provider"

@Composable
internal fun SourceOffer(
    stream: Stream, recommended: Boolean, current: Boolean, first: Boolean, expanded: Boolean,
    compact: Boolean, fonts: OrbitFonts, look: OrbitLook, select: () -> Unit, inspect: () -> Unit,
    playModifier: Modifier = Modifier, showFilename: Boolean = false, details: @Composable () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    val focused by press.collectIsFocusedAsState()
    val hovered by press.collectIsHoveredAsState()
    val highlighted = hovered || focused
    val shape = RoundedCornerShape(17.dp)
    val fill = when {
        current -> look.accent.copy(alpha = 0.12f)
        highlighted || expanded -> look.ink.copy(alpha = 0.105f)
        else -> look.row
    }
    Column(
        Modifier.fillMaxWidth().background(fill, shape)
            .then(if (current) Modifier.border(1.dp, look.accent.copy(alpha = 0.55f), shape) else Modifier),
    ) {
        Box(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(end = if (compact) 0.dp else 46.dp)
                    .then(playModifier).cosmoFocusRing(press, 17.dp).clip(shape)
                    .clickable(press, LocalIndication.current, role = Role.Button,
                        onClickLabel = if (current) "Return to player" else "Play this source", onClick = select)
                    .padding(start = if (compact) 15.dp else 19.dp, end = 8.dp, top = 14.dp, bottom = 14.dp),
                verticalAlignment = if (compact) Alignment.Top else Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 14.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(stream.qualityBadge?.let { stream.watchQuality } ?: stream.label.ifBlank { "Quality unknown" },
                                style = fonts.title.copy(fontSize = if (compact) 17.sp else 19.sp, lineHeight = 22.sp), color = look.ink,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            stream.hdr?.takeIf(String::isNotBlank)?.let {
                                Text(it, style = fonts.label.copy(fontSize = 12.sp), color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.border(1.dp, look.dim.copy(alpha = 0.55f), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                            }
                            if (current || recommended) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Icon(if (current) CosmoIcons.Play else CosmoIcons.Check, null, tint = look.accent, modifier = Modifier.size(14.dp))
                                Text(if (current) "Playing" else "Top pick", style = fonts.label.copy(lineHeight = 21.sp), color = look.accent)
                            }
                        }
                        Text(stream.watchSize, style = fonts.title.copy(fontSize = 14.sp), color = look.ink,
                            modifier = Modifier.widthIn(max = if (compact) 104.dp else 144.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(CosmoIcons.Volume, null, tint = look.ink, modifier = Modifier.size(17.dp))
                        Text(stream.watchAudio, style = fonts.body.copy(fontSize = 14.5.sp, lineHeight = 20.sp), color = look.ink,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    val cc = stream.watchSubtitleLanguages
                    val ccLine = cc.firstOrNull()?.let { if (cc.size > 1) "$it +${cc.size - 1}" else it }
                        ?: if (stream.subtitles.isNotEmpty()) "${stream.subtitles.size} tracks" else "Unknown"
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(13.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        SourceAttribute(Icons.Outlined.Layers, stream.source.pluginName, fonts, look)
                        SourceAttribute(Icons.Outlined.ClosedCaption, ccLine, fonts, look, "Subtitles")
                        stream.videoCodec?.takeIf { it.isNotBlank() }?.let { SourceAttribute(null, it.uppercase(), fonts, look) }
                        if (stream.isTorrent || stream.hasAds) SourceAttribute(null, if (stream.isTorrent) "Peer-to-peer" else "With ads", fonts, look)
                    }
                    if (showFilename && !expanded) stream.filename?.substringAfterLast('/')?.takeIf(String::isNotBlank)?.let {
                        Text(it, style = fonts.label, color = look.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Box(Modifier.size(if (compact) 36.dp else 42.dp).clip(CircleShape)
                    .background(if (first || highlighted) PEACH else look.chip), contentAlignment = Alignment.Center) {
                    Icon(CosmoIcons.Play, null, tint = if (first || highlighted) Color.Black else look.ink, modifier = Modifier.size(20.dp))
                }
            }
            Box(Modifier.align(if (compact) Alignment.BottomEnd else Alignment.CenterEnd).padding(end = 4.dp, bottom = if (compact) 4.dp else 0.dp)) {
                WatchRoundButton(
                    if (expanded) CosmoIcons.ChevronUp else CosmoIcons.ChevronDown,
                    "Details for ${stream.source.pluginName} ${stream.watchQuality}", look, inspect, size = 44.dp, ink = look.dim,
                    modifier = Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
                )
            }
        }
        if (expanded) details()
    }
}

@Composable
private fun SourceAttribute(icon: ImageVector?, text: String, fonts: OrbitFonts, look: OrbitLook, label: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (icon != null) Icon(icon, label, tint = look.dim, modifier = Modifier.size(16.dp))
        Text(text, style = fonts.body, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Only provider-supplied display fields belong here. Stream URLs, request headers and session IDs stay in the resolver. */
@Composable
internal fun SourceDetails(
    stream: Stream, current: Boolean, durationMs: Long?, runtime: Int?, target: PlayTarget?, summary: TitleSummary?,
    downloads: WatchDownloads?, fonts: OrbitFonts, look: OrbitLook, select: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(look.chip))
        val tracks = stream.audioTracks.mapNotNull { it.codec?.takeIf(String::isNotBlank)?.uppercase() }.distinct()
        val cc = stream.watchSubtitleLanguages.joinToString(", ").ifBlank {
            if (stream.subtitles.isEmpty()) "Not reported" else "Language unknown"
        }
        SourceFact("Audio", (listOf(stream.watchAudio) + tracks).joinToString(" · "), fonts, look)
        SourceFact("Subtitles", cc, fonts, look)
        SourceFact("Video", stream.watchVideo, fonts, look)
        SourceFact("Length", stream.watchRuntime(durationMs, runtime), fonts, look)
        SourceFact("Delivery", stream.watchDelivery + if (stream.hasAds) " · With ads" else "", fonts, look)
        val release = listOfNotNull(stream.label, stream.description).filter { it.isNotBlank() && it != stream.filename }.distinct().joinToString("\n")
        if (release.isNotBlank()) SourceFact("Release", release, fonts, look)
        stream.filename?.takeIf { it.isNotBlank() }?.let { SourceFact("File", it, fonts, look) }
        FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StagePlay(if (current) "Return to player" else "Play this source", fonts, select)
            if (target != null && target !is PlayTarget.Live && downloads != null && downloads.canDownload(stream)) {
                val items by downloads.items.collectAsState()
                val status = remember(items, target, stream) { downloads.find(target, stream)?.status }
                val label = when (status) {
                    WatchDownload.Status.DOWNLOADING -> "Downloading"
                    WatchDownload.Status.DONE -> "Downloaded"
                    WatchDownload.Status.PAUSED -> "Resume download"
                    WatchDownload.Status.FAILED -> "Retry download"
                    null -> "Download"
                }
                WatchCardChip(label, look.ink, fonts, icon = if (status == WatchDownload.Status.DONE) CosmoIcons.Check else CosmoIcons.Download,
                    enabled = status != WatchDownload.Status.DOWNLOADING && status != WatchDownload.Status.DONE,
                    onClick = { downloads.start(target, summary, stream, "${stream.source.pluginName}, ${stream.label}") })
            }
        }
    }
}

@Composable
internal fun SourceFact(label: String, value: String, fonts: OrbitFonts, look: OrbitLook, color: Color = look.ink) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, style = fonts.body, color = look.dim, modifier = Modifier.weight(0.34f))
        Text(value, style = fonts.title.copy(fontSize = 14.sp, lineHeight = 20.sp), color = color, modifier = Modifier.weight(0.66f))
    }
}

@Composable
internal fun ExternalOffer(name: String, detail: String, fonts: OrbitFonts, look: OrbitLook, open: (() -> Unit)?) {
    val press = remember { MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().cosmoFocusRing(press, 15.dp).clip(RoundedCornerShape(15.dp)).background(look.row)
        .then(if (open == null) Modifier else Modifier.clickable(press, LocalIndication.current, role = Role.Button, onClick = open))
        .padding(15.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(CosmoIcons.Explore, null, tint = look.dim, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = fonts.title, color = look.ink)
            Text(detail, style = fonts.body, color = look.dim)
        }
        if (open != null) Icon(Icons.Rounded.OpenInNew, "Open outside Cosmotune", tint = look.ink, modifier = Modifier.size(18.dp))
    }
}
