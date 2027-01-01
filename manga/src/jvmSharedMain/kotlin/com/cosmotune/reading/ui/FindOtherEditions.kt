package com.cosmotune.reading.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.cosmotune.manga.ui.*
import com.cosmotune.reading.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl

internal enum class EditionCatalogue(val label: String, val source: String) {
    LIBRARY("Open Library", "openlibrary"),
    ARCHIVE("Historical books", ArchiveBookCatalogue.ID),
    COMMUNITY(ArchiveBookCatalogue.COMMUNITY_NAME, ArchiveBookCatalogue.COMMUNITY),
    GUTENBERG("Project Gutenberg", "gutenberg"),
    AUDIO("LibriVox", "librivox"),
}

internal fun librarySearchLink(title: String): String =
    "https://libbyapp.com/search/overdrive/search/".toHttpUrl().newBuilder()
        .addPathSegment("query-" + title.trim().take(240)).addPathSegment("page-1").build().toString()

/** A lookup is user initiated. Never pass a catalogue address, credentials or acquisition links to another source. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FindOtherEditions(scope: ReadScope, publication: ReadingPublication) {
    val uri = LocalUriHandler.current
    val query = publication.title.trim().take(240)
    var selected by remember { mutableStateOf<EditionCatalogue?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var books by remember { mutableStateOf(emptyList<ReadingPublication>()) }
    var recordings by remember { mutableStateOf(emptyList<ReadingAudiobook>()) }
    val jobs = rememberCoroutineScope()
    var opening by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    DisposableEffect(query, selected) { onDispose { opening?.cancel() } }
    LaunchedEffect(query, selected, retry) {
        val source = selected ?: return@LaunchedEffect
        busy = true
        failed = false
        books = emptyList()
        recordings = emptyList()
        try {
            when (source) {
                EditionCatalogue.LIBRARY -> books = scope.repository.search(query).publications
                EditionCatalogue.ARCHIVE -> books = scope.repository.archiveBooks(query, 0).publications
                EditionCatalogue.COMMUNITY -> books = scope.repository.communityEditions(publication).publications
                EditionCatalogue.GUTENBERG -> books = scope.repository.freeBooks(query, official = true).publications
                EditionCatalogue.AUDIO -> recordings = scope.repository.audio.librivox(query)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { busy = false }
    }
    Column(Modifier.fillMaxWidth().testTag("books:other-editions")) {
        ReadSection("Find another edition", subtitle = "Search by title for ebooks, scans and audiobooks")
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = ReadMargin),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            EditionCatalogue.entries.filterNot { it.source == publication.sourceId && it != EditionCatalogue.COMMUNITY }.forEach { choice ->
                val label = if (choice == EditionCatalogue.AUDIO) "Find on LibriVox" else choice.label
                ReadChip(label, selected == choice, { selected = choice.takeUnless { it == selected } },
                    Modifier.testTag("books:find:${choice.source}"))
            }
        }
        val source = selected
        if (source != null) Column(Modifier.fillMaxWidth().padding(horizontal = ReadMargin, vertical = 8.dp)) {
            when {
                busy -> Text("Searching ${source.label}…", style = ReadType.meta())
                failed -> ReadTextButton("Retry ${source.label}", { retry++ })
                books.isEmpty() && recordings.isEmpty() -> Text("No results on ${source.label}.", style = ReadType.meta())
                else -> {
                    books.distinctBy { it.id }.take(6).forEach { row ->
                        ReadCoverRow(row.title, row.editionLine(), row.coverUrl,
                            onClick = { scope.navigation.openEdition(row) }, key = row.id)
                    }
                    recordings.take(6).forEach { row ->
                        ReadCoverRow(row.title, row.author, row.coverUrl, onClick = {
                            if (!busy) opening = jobs.launch {
                                busy = true
                                try { scope.navigation.openRecording(scope.repository.audio.addLibrivox(row).id) }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { scope.onError("This recording could not be opened.") }
                                finally { busy = false }
                            }
                        }, key = row.id)
                    }
                }
            }
        }
        ReadSheetRow("Search your library in Libby", Icons.AutoMirrored.Rounded.OpenInNew, onClick = {
            runCatching { uri.openUri(librarySearchLink(query)) }.onFailure { scope.onError("Libby could not be opened.") }
        })
    }
}
