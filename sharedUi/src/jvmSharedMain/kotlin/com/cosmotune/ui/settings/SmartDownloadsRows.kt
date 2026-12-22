package com.cosmotune.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cosmotune.settings.CosmoLookSettings
import com.cosmotune.settings.PlaylistDownloadSchedule
import com.cosmotune.ui.orbit.OrbitSelectChip
import com.cosmotune.ui.orbit.OrbitSwitchRow
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.pages.KeepDownloaded
import com.cosmotune.ui.pages.SmartDownloads

const val AAC_DOWNLOADS_TITLE = "Download YouTube audio as AAC"
const val AAC_DOWNLOADS_LINE = "Save new YouTube downloads as AAC in M4A files. Streaming and other sources keep their settings."
const val PLAYLIST_SCHEDULE_TITLE = "Playlist download schedule"
const val PLAYLIST_SCHEDULE_LINE = "Turn on Keep downloaded on a YouTube Music playlist or Liked Music."

@Composable
fun AacDownloadsRow(look: CosmoLookSettings, export: Boolean = false) {
    val aac by look.aacDownloads.collectAsState()
    OrbitSwitchRow(
        title = AAC_DOWNLOADS_TITLE,
        checked = export || aac,
        onChange = look::setAacDownloads,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        detail = when {
            export -> "Music folder exports require AAC. Your in-app choice is saved."
            aac -> "New YouTube files use M4A. A track without AAC will show a download error."
            else -> AAC_DOWNLOADS_LINE
        },
        enabled = !export,
        plain = true,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaylistDownloadScheduleRows(look: CosmoLookSettings, desktop: Boolean = false) {
    val fonts = orbitFonts()
    val ink = orbitLook()
    val schedule by look.playlistDownloadSchedule.collectAsState()
    val kept by look.keepDownloaded.collectAsState()
    val count = KeepDownloaded.scheduled(kept).size
    val selected = if (count == 1) "1 playlist" else "$count playlists"
    val status = when {
        !schedule.enabled -> "Paused for $selected. Your saved songs stay on this device."
        count == 0 -> PLAYLIST_SCHEDULE_LINE
        desktop -> "Checks $selected for new songs while Cosmotune is open and catches up on launch."
        else -> "Checks $selected for new songs on unmetered networks. Android may delay a check."
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(PLAYLIST_SCHEDULE_TITLE, style = fonts.title, color = ink.ink)
        Text(status, style = fonts.body, color = ink.dim)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PlaylistDownloadSchedule.entries.forEach { option ->
                OrbitSelectChip(option.label, schedule == option, fonts, ink, onClick = { look.setPlaylistDownloadSchedule(option) }, haptic = false)
            }
        }
    }
}

/** The setting's name, for both hosts' settings search. */
const val SMART_DOWNLOADS_TITLE = "Smart downloads"
const val SMART_DOWNLOADS_LINE = "Keep your most played songs downloaded"

/** Smart downloads in a host's Downloads settings: Off, 25, 50 or 100 of the most played songs kept on the device. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SmartDownloadsRows(look: CosmoLookSettings) {
    val fonts = orbitFonts()
    val ink = orbitLook()
    val count by look.smartDownloads.collectAsState()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(SMART_DOWNLOADS_TITLE, style = fonts.title, color = ink.ink)
        Text(
            if (count <= 0) "$SMART_DOWNLOADS_LINE. They download on Wi-Fi once a day."
            else "Your $count most played songs stay downloaded. Songs that drop out are removed again.",
            style = fonts.body, color = ink.dim,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SmartDownloads.COUNTS.forEach { option ->
                OrbitSelectChip(if (option == 0) "Off" else "$option songs", count == option, fonts, ink, onClick = { look.setSmartDownloads(option) }, haptic = false)
            }
        }
    }
}
