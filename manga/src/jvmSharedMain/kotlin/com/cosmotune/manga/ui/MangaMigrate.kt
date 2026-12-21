package com.cosmotune.manga.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cosmotune.manga.data.*
import com.cosmotune.ui.kit.KitSheet
import com.cosmotune.ui.orbit.OrbitInputField
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.rememberUiCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun MangaChapterHint.label(): String = when {
    number > 0f -> "Chapter " + (if (number % 1f == 0f) number.toInt().toString() else number.toString())
    else -> title
}

private fun MangaTranslation.label(book: MangaBook): String {
    val chapter = book.chapters.firstOrNull { it.translation == this }
    return listOfNotNull(mangaEditionLanguage(book, chapter) ?: language, branch, scanlator)
        .filter(String::isNotBlank).distinct().joinToString(" · ").ifBlank { "Source edition" }
}

/** Previewing a match never saves it. Every source and translation is named before a switch. */
@Composable
internal fun MangaMigrateSheet(scope: MangaScope, book: MangaBook, wanted: MangaChapterHint?, onDismiss: () -> Unit) {
    val repository = scope.repository
    val state by repository.store.state.collectAsState()
    val look = orbitLook()
    val coroutines = rememberUiCoroutineScope()
    var query by remember(book.id) { mutableStateOf(book.title.take(200)) }
    var submitted by remember(book.id) { mutableStateOf(query.trim()) }
    var search by remember(book.id) { mutableIntStateOf(1) }
    var results by remember(book.id) { mutableStateOf(MangaSearchResults()) }
    var preview by remember(book.id) { mutableStateOf<MangaBook?>(null) }
    var selected by remember { mutableStateOf<MangaTranslation?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val targets = state.sources.filter { it.enabled && it.id != book.sourceId && MangaSourcePolicy.allowed(it) }
    val origin = wanted ?: book.savedHint(state)
    val localAlternatives = book.chapters.map { it.translation }.distinct().filter { it != origin?.translation }
    val otherEditions = localAlternatives.isNotEmpty() && (origin != null || localAlternatives.size > 1)
    LaunchedEffect(search, targets) {
        val term = submitted
        if (term.length < 2 || targets.isEmpty()) return@LaunchedEffect
        try {
            mangaGlobalSearch(targets, term) { config, text -> repository.browse(config.id, text, 0) }.collect { value ->
                withContext(Dispatchers.Main.immediate) { results = value }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { withContext(Dispatchers.Main.immediate) { message = "Sources could not be searched. Try again." } }
    }
    val matches = remember(results, state.books, state.downloads, submitted) {
        val local = state.books.filter { candidate -> candidate.chapters.any { it.id in state.downloads } && !MangaSourcePolicy.blocked(candidate.sourceId) }
        mangaMigrationMatches(book.copy(title = submitted), (local + results.books).distinctBy { it.id })
    }
    fun choose(candidate: MangaBook) {
        if (busy) return
        busy = true
        message = null
        coroutines.launch {
            try {
                val detail = if (candidate.chapters.isNotEmpty()) candidate else repository.previewChapters(candidate)
                val editions = if (detail.id == book.id) localAlternatives else detail.chapters.map { it.translation }.distinct()
                require(editions.isNotEmpty()) { "No chapters found. Choose another match." }
                selected = editions.firstOrNull { it == origin?.translation }
                    ?: editions.firstOrNull { it.language.isNotBlank() && it.language == origin?.translation?.language }
                    ?: editions.first()
                preview = detail
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { message = error.message ?: "The chapter list is unavailable. Try another edition." }
            finally { busy = false }
        }
    }
    KitSheet(onDismiss = onDismiss, expanded = true) {
        ReadSheetHeader(mangaText(if (wanted != null) "Find this chapter" else "Switch edition"), onDone = onDismiss, doneLabel = mangaText("Close"))
        val detail = preview
        val edition = selected
        key(detail?.id) {
            LazyColumn(Modifier.fillMaxWidth().testTag("manga:migrate"), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text(book.title, style = ReadType.rowTitle(), color = look.ink)
                    origin?.let { Text(listOf(it.label(), it.translation.label(book)).joinToString(" · "), style = ReadType.meta(), color = look.dim) }
                }
                if (message != null || busy) item {
                    Text(message ?: mangaText("Checking this edition…"), style = ReadType.body(), color = look.ink,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("manga:migrate:status"))
                }
                if (detail == null || edition == null) {
                    if (otherEditions) item {
                        ReadButton(mangaText("Other translations"), { choose(book) }, Modifier.testTag("manga:translations"), enabled = !busy)
                    }
                    if (targets.isEmpty()) item {
                        Text(mangaText("Turn on another source in Sources first, then search again."), style = ReadType.meta(), color = look.dim)
                        ReadTextButton(mangaText("Manga sources"), { onDismiss(); scope.navigation.select(MangaTabs.MANAGE) }, Modifier.padding(top = 8.dp))
                    } else item {
                        OrbitInputField(query, { query = it.take(200) }, mangaText("Title"), modifier = Modifier.fillMaxWidth().testTag("manga:migrate:query"))
                        ReadTextButton(mangaText("Search again"), { message = null; submitted = query.trim(); results = MangaSearchResults(); search++ },
                            enabled = !busy && query.trim().length >= 2, modifier = Modifier.padding(vertical = 8.dp))
                        Text(when {
                            results.completed < results.total -> "Searching ${results.completed} of ${results.total} sources…"
                            matches.isEmpty() -> mangaText("No match found. Try a shorter or different title.")
                            else -> "${matches.size} matches"
                        }, style = ReadType.meta(), color = look.dim)
                        if (results.errors.isNotEmpty()) {
                            val names = targets.filter { it.id in results.errors }.joinToString(", ", limit = 4) { it.name }
                            Text("Unavailable · $names", style = ReadType.meta(), color = look.dim, modifier = Modifier.testTag("manga:migrate:failures"))
                        }
                    }
                    items(matches, key = { it.book.id }) { match ->
                        val candidate = match.book
                        val source = state.sources.find { it.id == candidate.sourceId }?.name ?: candidate.sourceId
                        val line = listOfNotNull(source, mangaEditionLanguage(candidate, null), candidate.authors.firstOrNull(),
                            mangaText("Offline").takeIf { candidate.chapters.any { it.id in state.downloads } }).joinToString(" · ")
                        ReadCoverRow(candidate.title, line, rememberMangaCover(repository, candidate), key = candidate.id,
                            modifier = Modifier.testTag("manga:migrate:match:${candidate.id}"), onClick = { choose(candidate) })
                    }
                } else {
                    val editions = if (detail.id == book.id) localAlternatives else detail.chapters.map { it.translation }.distinct()
                    val source = state.sources.find { it.id == detail.sourceId }?.name ?: detail.sourceId
                    val plan = state.planEdition(book, detail, edition, wanted)
                    val chapter = plan.chapter
                    item {
                        Text(detail.title, style = ReadType.rowTitle(), color = look.ink)
                        Text(listOfNotNull(source, detail.authors.firstOrNull()).joinToString(" · "), style = ReadType.meta(), color = look.dim)
                    }
                    items(editions.size) { index ->
                        val option = editions[index]
                        ReadChip(option.label(detail), option == edition, { if (!busy) { selected = option; message = null } },
                            Modifier.testTag("manga:migrate:translation:$index"))
                    }
                    item {
                        val progress = plan.place?.takeUnless { it.finished }?.let { mangaPlace(it, edition.text) }
                        val summary = if (chapter == null) "No unique chapter matches this place. Choose another edition."
                            else listOfNotNull(chapter.title, progress, mangaText("Offline").takeIf { chapter.id in state.downloads }).joinToString(" · ")
                        Text(summary, style = ReadType.body(), color = look.ink, modifier = Modifier.testTag("manga:migrate:summary"))
                        if (chapter != null) {
                            Text("${plan.read.size} of ${plan.readBefore} read chapters · ${plan.bookmarked.size} bookmarks matched",
                                style = ReadType.meta(), color = look.dim)
                            Text(mangaText("Your previous edition, place and downloads stay in the library."), style = ReadType.meta(), color = look.dim)
                        }
                    }
                    if (chapter != null) item {
                        ReadButton(mangaText("Switch and open"), enabled = !busy, modifier = Modifier.testTag("manga:migrate:move"), onClick = {
                            if (!busy) {
                                busy = true; message = null
                                coroutines.launch {
                                    try {
                                        val result = repository.switchEdition(plan)
                                        onDismiss()
                                        scope.onError(null)
                                        scope.navigation.book = result
                                        scope.navigation.chapter = chapter
                                    } catch (cancelled: CancellationException) { throw cancelled }
                                    catch (failure: Exception) { message = failure.message ?: "Could not open that chapter. Choose another match." }
                                    finally { busy = false }
                                }
                            }
                        })
                    }
                    item { ReadTextButton(mangaText("Choose another match"), { preview = null; selected = null; message = null }, enabled = !busy) }
                }
            }
        }
    }
}
