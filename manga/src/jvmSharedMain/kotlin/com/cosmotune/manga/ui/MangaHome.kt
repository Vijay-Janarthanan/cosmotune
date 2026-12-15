package com.cosmotune.manga.ui

import com.cosmotune.ui.orbit.WatchPicture
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.manga.data.*
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitMoon
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.OrbitShelfRow
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook

/** New chapters shown on Home before "Show all" opens Updates. */
private const val HOME_CHAPTERS = 5

/**
 * Manga's Home (the Moonlight board): the series being read as tall covers, each with its chapter, the pages left and their moon;
 * the newest chapters as rows; then the first catalogue's popular series. An empty library opens on its welcome and that shelf.
 */
@Composable
internal fun MangaHome(scope: MangaScope) {
    val state by scope.repository.store.state.collectAsState()
    val series = remember(state) { mangaHomeSeries(state) }
    val fresh = remember(state) { mangaUpdates(state) }
    val discovery = state.sources.firstOrNull { it.enabled && MangaSourcePolicy.allowed(it) }
    LazyColumn(Modifier.fillMaxSize().testTag("manga:home"), contentPadding = PaddingValues(bottom = scope.bottom)) {
        item(key = "heading") {
            ReadPageHead(mangaText("Manga"), when {
                state.books.isEmpty() -> mangaText("Your series")
                fresh.size == 1 -> mangaText("1 new chapter")
                fresh.isNotEmpty() -> "${fresh.size} " + mangaText("new chapters")
                else -> "${state.books.size} " + mangaText("series")
            })
        }
        if (series.isEmpty()) item(key = "empty") {
            ReadEmpty("Your library is empty", "Your next story starts here. Import a comic from Library, or add a series from Sources.",
                actionLabel = "Browse sources", onAction = { scope.navigation.select(MangaTabs.SOURCES) })
        } else item(key = "reading") {
            Box(Modifier.padding(top = 8.dp)) {
                OrbitShelfRow(ReadMargin, 12.dp) { items(series, key = { "home:${it.id}" }) { MangaPoster(scope, it) } }
            }
        }
        if (fresh.isNotEmpty()) {
            item(key = "new") { ReadSection("New chapters", onSeeAll = { scope.navigation.select(MangaTabs.UPDATES) }) }
            items(fresh.take(HOME_CHAPTERS), key = { "new:${it.chapter.id}" }) { MangaUpdateRow(scope, it) }
        }
        // The yearly recap, through December and the first week of January.
        com.cosmotune.recap.YearRecaps.season()?.let { year -> mangaYearRecap(state, year).takeIf { !it.isEmpty } }?.let { recap ->
            item(key = "recap") {
                com.cosmotune.ui.recap.OrbitYearRecapCard("Your year in manga", recap, ::mangaDuration,
                    Modifier.padding(horizontal = ReadMargin, vertical = 12.dp), topLabel = "Read most")
            }
        }
        if (discovery != null) item(key = "discover") { MangaDiscoverShelf(scope, discovery) }
    }
}

/** A series on Home: its tall cover with Continue in the corner, then the moon, the name, the chapter and what is left of it. */
@Composable
private fun MangaPoster(scope: MangaScope, book: MangaBook) {
    val state by scope.repository.store.state.collectAsState()
    val cover = rememberMangaCover(scope.repository, book)
    val look = orbitLook()
    val fonts = orbitFonts()
    val small = fonts.body.copy(fontSize = 12.sp, lineHeight = 16.sp)
    val (chapter, left) = mangaPosterLines(book, state)
    Column(Modifier.width(152.dp).clip(RoundedCornerShape(20.dp)).clickable(role = Role.Button) { scope.openBook(book) }.testTag("manga:home:${book.id}")) {
        Box {
            WatchPicture(cover, book.id, Modifier.fillMaxWidth().aspectRatio(148f / 208f), radius = 20.dp)
            if (book.chapters.isNotEmpty()) Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))) {
                OrbitRoundButton(CosmoIcons.Play, "Continue ${book.title}", Color.White, { scope.continueReading(book, state) }, size = 40.dp, bare = true)
            }
        }
        Row(Modifier.padding(top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OrbitMoon(mangaChapterFraction(book, state), look, size = 24.dp)
            Column(Modifier.weight(1f)) {
                Text(book.title, style = fonts.title.copy(fontSize = 13.5.sp, lineHeight = 17.sp), color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(chapter, style = small, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (left.isNotEmpty()) Text(mangaText(left), style = small, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
