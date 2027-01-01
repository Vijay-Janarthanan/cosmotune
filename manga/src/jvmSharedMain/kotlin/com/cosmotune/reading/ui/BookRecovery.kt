package com.cosmotune.reading.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cosmotune.manga.ui.*
import com.cosmotune.reading.data.*
import com.cosmotune.ui.collectAsUiState
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.kit.KitSheet
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.rememberUiCoroutineScope
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class RecoverBook(val book: ReadingBook, val reason: String? = null, val locator: ReadingLocator? = null, val second: Boolean = false)

@Composable
internal fun BookRecoverySheet(repository: ReadingRepository, request: RecoverBook, onDismiss: () -> Unit,
    onOpen: (ReadingBook, ReadingLocator?) -> Unit) {
    val book = request.book
    val state by repository.state.collectAsUiState()
    val look = orbitLook()
    val scope = rememberUiCoroutineScope()
    val focus = remember { FocusRequester() }
    var plan by remember(request) { mutableStateOf<BookEditionPlan?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    fun run(label: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = label
        error = null
        scope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "The file could not be checked. Try another copy." }
            finally { busy = null }
        }
    }
    suspend fun check(target: ReadingBook) {
        if (target.id == book.id) onOpen(target, request.locator)
        else plan = repository.reviewEdition(book, target)
    }
    val pick = rememberReadingImport { name, stream -> run("Checking the imported file…") { check(repository.importFile(name, stream)) } }
    val choices = remember(state.books, request) {
        state.books.filter { it.id != book.id && File(it.filePath).isFile }.sortedByDescending { it.title.equals(book.title, true) }
    }
    KitSheet(onDismiss = onDismiss, expanded = true) {
        val preview = plan
        val list = rememberLazyListState()
        ReadSheetHeader(if (preview == null) "Find a copy" else "Check this edition", onDone = onDismiss, doneLabel = "Close")
        LazyColumn(Modifier.fillMaxWidth().testTag("books:recover"), state = list, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text(book.title, style = ReadType.rowTitle(), color = look.ink) }
            if (busy != null || error != null) item {
                Text(busy ?: error.orEmpty(), style = ReadType.body(), color = look.ink,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (preview == null) {
                item {
                    request.reason?.takeIf { error == null }?.let { Text(it, style = ReadType.body(), color = look.ink) }
                    Text("The same file opens with your place and notes. A different file is added as another book so you can check the matches first.",
                        style = ReadType.body(), color = look.dim)
                }
                item {
                    ReadButton("Import a copy", {
                        try { pick() } catch (_: Exception) { error = "No file picker is available. Choose a book below." }
                    }, Modifier.focusRequester(focus).testTag("books:recover:file"), enabled = busy == null, icon = CosmoIcons.Plus)
                }
                if (book.acquisitionLink() != null) item {
                    ReadTextButton("Download again", { run("Downloading this edition…") { check(repository.downloadAgain(book)) } },
                        Modifier.testTag("books:recover:download"), enabled = busy == null)
                }
                if (request.reason != null) item {
                    ReadTextButton("Try opening again", { onOpen(book, request.locator) }, enabled = busy == null)
                }
                if (choices.isNotEmpty()) item { Text("From your library", style = ReadType.rowTitle(), color = look.ink) }
                items(choices, key = { it.id }) { edition ->
                    ReadCoverRow(edition.title, listOf(state.bookLabel(edition).removePrefix("Book, "), edition.language,
                        edition.authors.joinToString(", ")).filter(String::isNotBlank).joinToString(" · "),
                        edition.coverPath?.let(::File), onClick = { run("Checking passages…") { check(edition) } }, key = edition.id,
                        modifier = Modifier.testTag("books:recover:edition:${edition.id}"))
                }
            } else {
                val canCopy = preview.count > 0 || preview.place != null
                item {
                    Text((listOf(preview.target.title) + preview.target.authors + preview.target.format.name).joinToString(" · "),
                        style = ReadType.rowTitle(), color = look.ink)
                    val marked = if (preview.highlights.size == 1) "1 highlight" else "${preview.highlights.size} highlights"
                    val saved = if (preview.bookmarks.size == 1) "1 bookmark" else "${preview.bookmarks.size} bookmarks"
                    Text("$marked · $saved matched",
                        style = ReadType.body(), color = look.ink, modifier = Modifier.testTag("books:recover:summary"))
                    Text(when {
                        book.format == ReadingFormat.PDF || preview.target.format == ReadingFormat.PDF ->
                            "Page numbers and drawings stay with the original PDF. Import the same file to restore them."
                        preview.unmatched > 0 -> "${preview.unmatched} skipped. Only unique passages and verified bookmarks can be copied. Existing notes stay untouched."
                        else -> "The originals stay in your library."
                    }, style = ReadType.body(), color = look.dim)
                    if (preview.originalPlace != null) Text(if (preview.place != null) "Your reading position matched." else "Each book keeps its own reading position.",
                        style = ReadType.meta(), color = look.dim)
                }
                item {
                    ReadButton(if (canCopy) "Copy matches and open" else "Open this edition", {
                        run("Checking the edition…") {
                            if (canCopy) repository.copyEdition(preview)
                            onOpen(preview.target, preview.destination(request.locator, repository.state.value))
                        }
                    }, Modifier.focusRequester(focus).testTag("books:recover:confirm"), enabled = busy == null)
                }
                item {
                    ReadTextButton("Choose another copy", { plan = null; error = null }, Modifier.testTag("books:recover:back"), enabled = busy == null)
                }
                items(preview.highlights.values.toList(), key = { it.id }) { mark ->
                    Text(mark.chapter.ifBlank { "Chapter ${mark.section + 1}" }, style = ReadType.meta(), color = look.dim)
                    Text(mark.text, style = ReadType.body(), color = look.ink, maxLines = 3)
                }
                items(preview.bookmarks.values.toList(), key = { it.id }) { mark ->
                    Text(mark.name, style = ReadType.body(), color = look.ink)
                }
            }
        }
        LaunchedEffect(preview) { list.scrollToItem(0); withFrameNanos { }; runCatching { focus.requestFocus() } }
    }
}
