package com.cosmotune.manga.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cosmotune.manga.data.*
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.sheets.CosmoAlertDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun IReaderSettings(repository: MangaRepository) {
    val state by repository.store.state.collectAsState()
    val count = state.sources.count { it.kind == IReaderDirectory.KIND && it.enabled }
    var open by rememberSaveable { mutableStateOf(false) }
    ReadSheetSection("Web novels") {
        Text(if (count == 0) "Choose iReader providers to browse in Read and Manga."
            else "$count added · Find them in Read → Browse → Web novels.",
            style = ReadType.body(), color = orbitLook().dim)
        ReadChipRow(inset = 0.dp) {
            ReadChip("iReader providers", false, { open = true }, Modifier.testTag("settings:ireader"), icon = CosmoIcons.Plus)
        }
    }
    if (open) IReaderProviders(repository) { open = false }
}

@Composable
internal fun IReaderShelf(scope: MangaScope, onExit: () -> Unit) {
    val state by scope.repository.store.state.collectAsState()
    val added = state.sources.filter { source -> source.enabled && IReaderDirectory.supported.any { it.id == source.id } }
    val books = state.books.filter { it.sourceId.startsWith("ireader:") }
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().testTag("books:novels")) {
        ReadBackHead("Web novels", onExit)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = scope.bottom)) {
            item {
                ReadChipRow(Modifier.padding(vertical = 8.dp)) {
                    ReadChip("iReader providers", false, { open = true }, Modifier.testTag("novels:manage"), icon = CosmoIcons.Plus)
                }
            }
            if (added.isEmpty()) item {
                ReadEmpty("Choose a provider", "Add a source to browse its public titles. Your saved chapters and progress stay here when you remove a provider.", label = "Web novels")
            }
            items(added, key = { it.id }) { provider ->
                MangaSourceRow(provider, modifier = Modifier.testTag("novels:open:" + provider.id)) {
                    scope.navigation.source = provider.id
                }
            }
            if (books.isNotEmpty()) item { ReadSection("Saved novels") }
            items(books, key = { it.id }) { book ->
                MangaBookRow(scope, book, IReaderDirectory.supported.firstOrNull { it.id == book.sourceId }?.name)
            }
        }
    }
    if (open) IReaderProviders(scope.repository) { open = false }
}

@Composable
internal fun IReaderProviders(repository: MangaRepository, dismiss: () -> Unit) {
    val state by repository.store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val look = orbitLook()
    val added = state.sources.filter { it.enabled && it.kind == IReaderDirectory.KIND }.mapTo(mutableSetOf()) { it.id }
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("Supported") }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val entries = IReaderDirectory.all.filter {
        val matches = it.name.contains(search.trim(), true) || languageName(it.language).contains(search.trim(), true) ||
            it.language.equals(search.trim(), true)
        matches && when (filter) {
            "Added" -> it.id in added
            "Directory" -> true
            else -> it.compatible
        }
    }.sortedByDescending { it.compatible }
    CosmoAlertDialog(onDismissRequest = dismiss, title = "iReader providers", scroll = false,
        dismissLabel = "Done", onDismiss = dismiss, content = {
            LazyColumn(Modifier.fillMaxWidth().testTag("ireader:directory"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text("Add a site to check its catalogue. Only public chapters are available. No extension packages are installed.",
                        style = ReadType.body(), color = look.dim)
                }
                item {
                    ReadSearchField(search, { search = it.take(100) }, "Find a provider or language", Modifier.testTag("ireader:search"))
                }
                item {
                    ReadChipRow(inset = 0.dp) {
                        listOf("Supported", "Added", "Directory").forEach { name ->
                            ReadChip(name, filter == name, { filter = name; error = null })
                        }
                    }
                }
                if (entries.isEmpty()) item {
                    Text(if (filter == "Added" && search.isEmpty()) "No providers added yet." else "No matches. Try the full directory.",
                        style = ReadType.body(), color = look.dim)
                }
                items(entries, key = { it.id }) { item ->
                    val on = item.id in added
                    val action = if (on) "Remove" else "Add"
                    Column {
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(item.name, style = ReadType.rowTitle(), color = look.ink)
                                Text(languageName(item.language) + " · " + (item.profile?.origin?.removePrefix("https://")
                                    ?: "No compatible reader"), style = ReadType.meta(), color = look.dim)
                            }
                            if (item.compatible) ReadButton(if (busy == item.id) "Checking…" else action, {
                                busy = item.id
                                error = null
                                scope.launch {
                                    try {
                                        repository.setIReaderProvider(item, !on)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (e: Exception) {
                                        error = item.id + "|" + (if (e is IllegalStateException) e.message
                                            else null).orEmpty().ifBlank { "Couldn’t reach ${item.name}. Check your connection and retry." }
                                    } finally { busy = null }
                                }
                            }, Modifier.testTag("ireader:" + item.id).semantics { contentDescription = "$action ${item.name}" },
                                kind = if (on) ReadKind.TONAL else ReadKind.FILLED, enabled = busy == null)
                        }
                        error?.takeIf { it.substringBefore('|') == item.id }?.let {
                            Text(it.substringAfter('|'), style = ReadType.body(), color = look.ink)
                        }
                    }
                }
            }
        })
}
