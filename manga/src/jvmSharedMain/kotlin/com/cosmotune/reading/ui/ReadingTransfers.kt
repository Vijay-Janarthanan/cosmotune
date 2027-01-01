package com.cosmotune.reading.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.cosmotune.manga.ui.*
import com.cosmotune.reading.data.ReadingTransfer
import com.cosmotune.reading.data.readingTransfers
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.kit.KitSheet
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.watch.WatchDownloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only initialise the host's downloads when the reader opens this picker. */
val LocalReadingDownloads = staticCompositionLocalOf<(() -> WatchDownloads)?> { null }

@Composable
internal fun readingTransferMenu(scope: ReadScope, onAudio: ((String) -> Unit)? = null): OrbitMenuItem? {
    val host = LocalReadingDownloads.current ?: return null
    val audio = onAudio != null
    var choices by remember { mutableStateOf<List<ReadingTransfer>?>(null) }
    choices?.let { transfers ->
        KitSheet(onDismiss = { choices = null }, expanded = true) {
            ReadSheetHeader("Torrent downloads", onDone = { choices = null }, doneLabel = "Close")
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp).testTag("books:torrent:files")) {
                if (transfers.isEmpty()) item {
                    ReadEmpty("No completed downloads", if (audio)
                        "Open a torrent in Watch and download the audiobook files. Select every chapter of the book you want."
                    else "Open a torrent in Watch and download the EPUB or PDF you want to read.")
                }
                if (transfers.isNotEmpty() && audio) item {
                    ReadInlineBanner("Listen uses the original files. Keep the download in Watch to continue listening.")
                }
                items(transfers, key = { it.files.first().path }) { entry ->
                    val info = if (audio) "${entry.files.size} " + if (entry.files.size == 1) "track" else "tracks"
                        else entry.files.single().extension.uppercase()
                    ReadCoverRow(entry.name, info, null, onClick = {
                        choices = null
                        scope.action {
                            val current = withContext(Dispatchers.IO) {
                                host().readingTransfers(audio).firstOrNull { it == entry }
                            } ?: error("This download is no longer available in Watch.")
                            if (onAudio != null) {
                                val files = withContext(Dispatchers.IO) { current.audioFiles() }
                                onAudio(scope.repository.audio.addFromDevice(current.name, files).id)
                            } else {
                                val file = current.files.single()
                                scope.open(scope.repository.importFile(file.name) { file.inputStream() })
                            }
                        }
                    }, modifier = Modifier.padding(horizontal = ReadMargin))
                }
            }
        }
    }
    return OrbitMenuItem("Torrent downloads", detail = if (audio) "Listen to completed audiobooks from Watch"
        else "Import completed EPUB or PDF files from Watch", icon = CosmoIcons.Download,
        enabled = !scope.busy, testTag = "books:torrent:open") {
        scope.action { choices = withContext(Dispatchers.IO) { host().readingTransfers(audio) } }
    }
}
