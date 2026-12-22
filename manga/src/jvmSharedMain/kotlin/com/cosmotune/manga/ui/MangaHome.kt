package com.cosmotune.manga.ui

import com.cosmotune.ui.orbit.WatchPicture
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.cache.CacheCodec
import com.cosmotune.cache.PageCache
import com.cosmotune.cache.SLOW_FRESH_MS
import com.cosmotune.manga.data.*
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.components.directionalFocus
import com.cosmotune.ui.kit.KitSheet
import com.cosmotune.ui.orbit.OrbitCoverTitleCard
import com.cosmotune.ui.orbit.OrbitPlayButton
import com.cosmotune.ui.orbit.OrbitCardChip
import com.cosmotune.ui.orbit.OrbitMoon
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.OrbitShelfRow
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import kotlinx.serialization.builtins.ListSerializer

/** New chapters shown on Home before "Show all" opens Updates. */
private const val HOME_CHAPTERS = 5

/**
 * Manga's Home (the Moonlight board): the series being read as tall covers, each with its chapter, page, edition and moon;
 * the newest chapters as rows; then the first catalogue's popular series. An empty library opens on its welcome and that shelf.
 */
@Composable
internal fun MangaHome(scope: MangaScope) {
    val state by scope.repository.store.state.collectAsState()
    val series = remember(state) { mangaHomeSeries(state) }
    val fresh = remember(state) { mangaUpdates(state) }
    val discovery = state.sources.firstOrNull { it.enabled && MangaSourcePolicy.allowed(it) }
    LazyColumn(Modifier.fillMaxSize().directionalFocus().testTag("manga:home"), contentPadding = PaddingValues(bottom = scope.bottom)) {
        item(key = "heading") {
            ReadPageHead(mangaText("Manga"), when {
                state.books.isEmpty() -> mangaText("Your series")
                fresh.size == 1 -> mangaText("1 new chapter")
                fresh.isNotEmpty() -> "${fresh.size} " + mangaText("new chapters")
                else -> "${state.books.size} " + mangaText("series")
            })
        }
        if (state.showMangaPreview()) item(key = "preview") { MangaPreview(scope) }
        if (state.books.isEmpty()) item(key = "empty") {
            ReadWelcome("Your library is empty", "Import a comic from your device or find a series in Sources.",
                "Browse sources", { scope.navigation.select(MangaTabs.SOURCES) }, "Import comic", scope.importComic, CosmoIcons.Plus)
        } else if (series.isEmpty()) item(key = "caught-up") {
            ReadEmpty("All caught up", "Open your library to revisit a series.", actionLabel = "Open library",
                onAction = { scope.navigation.select(MangaTabs.LIBRARY) }, label = "Your series")
        } else {
            item(key = "reading") { MangaPoster(scope, series.first(), featured = true) }
            if (series.size > 1) item(key = "shelf") {
                ReadSection("Your series", onSeeAll = { scope.navigation.select(MangaTabs.LIBRARY) })
                OrbitShelfRow(ReadMargin, 12.dp) { items(series.drop(1), key = { "home:${it.id}" }) { MangaPoster(scope, it) } }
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
        if (discovery != null) item(key = "discover") { MangaDiscoverShelf(scope, discovery, firstVisit = state.books.isEmpty()) }
    }
}

/** Only a fresh profile gets an independent preview. A disabled or removed catalogue stays off. */
internal fun MangaLibraryState.showMangaPreview() = books.isEmpty() && sources.isEmpty() && !sourceSetupConsidered

/** AniList titles are metadata, never saved books or chapters. A source must be chosen before looking for pages. */
@Composable
private fun MangaPreview(scope: MangaScope) {
    val repository = scope.repository
    val pages = LocalMangaPages.current ?: remember(repository) { PageCache.of(repository, persistent = false) }
    val entry = remember(pages, repository) {
        pages.entry("manga:explore:anilist", SLOW_FRESH_MS, CacheCodec.json(ListSerializer(MangaTrackerMatch.serializer()))) {
            repository.tracking.lists.explore()
        }
    }
    LaunchedEffect(entry) { entry.load() }
    val result by entry.state.collectAsState()
    val listings = result.data
    var selected by remember { mutableStateOf<MangaTrackerMatch?>(null) }
    Column(Modifier.fillMaxWidth().testTag("manga:preview")) {
        ReadSection("Explore series", subtitle = "AniList")
        when {
            !listings.isNullOrEmpty() -> {
                val first = listings.first()
                OrbitCoverTitleCard(first.cover, first.cover, first.remoteId, "AniList", first.title, first.detail, null,
                    modifier = Modifier.padding(horizontal = ReadMargin).padding(bottom = 16.dp),
                    cardModifier = Modifier.testTag("manga:listing:${first.remoteId}"), onClick = { selected = first },
                    chips = { OrbitCardChip(mangaText("View series"), it, { selected = first }, solid = true) })
                if (listings.size > 1) OrbitShelfRow(ReadMargin, ReadGutter) {
                    items(listings.drop(1), key = { it.remoteId }) { listing ->
                        ReadCoverCard(listing.title, listing.detail, listing.cover, onClick = { selected = listing },
                            key = listing.remoteId, width = 112.dp, modifier = Modifier.testTag("manga:listing:${listing.remoteId}"))
                    }
                }
            }
            result.refreshing || (listings == null && result.error == null) -> ReadLoadingShelf()
            else -> ReadInlineBanner(mangaText("Catalogue listings are unavailable right now."), actionLabel = mangaText("Try again"), onAction = { entry.refresh() })
        }
    }
    selected?.let { listing ->
        KitSheet(onDismiss = { selected = null }, expanded = true) {
            ReadSheetHeader(mangaText("Catalogue listing"), onDone = { selected = null }, doneLabel = mangaText("Close"))
            Row(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ReadCover(listing.cover, listing.title, Modifier.width(84.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(listing.title, style = ReadType.titleMedium(), color = orbitLook().ink)
                    Text("AniList · ${listing.detail}", style = ReadType.meta(), color = orbitLook().dim)
                    Text(mangaText("Choose a source to look for available chapters."), style = ReadType.body(), color = orbitLook().dim)
                }
            }
            ReadButton(mangaText("Choose a source"), {
                selected = null
                scope.navigation.query = listing.title
                scope.navigation.select(MangaTabs.MANAGE)
            }, Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        }
    }
}

/** A series on Home: its tall cover, Continue, progress moon and the saved edition's place and count. */
@Composable
private fun MangaPoster(scope: MangaScope, book: MangaBook, featured: Boolean = false) {
    val state by scope.repository.store.state.collectAsState()
    val cover = rememberMangaCover(scope.repository, book)
    val look = orbitLook()
    val fonts = orbitFonts()
    val small = fonts.body.copy(fontSize = 12.sp, lineHeight = 16.sp)
    val next = remember(book, state) { mangaContinue(book, state) }
    val (chapter, edition) = remember(book, state) { mangaPosterLines(book, state, next) }
    val press = remember { MutableInteractionSource() }
    val poster = remember { FocusRequester() }
    val play = remember { FocusRequester() }
    val canContinue = next.chapter != null && book.unlinkedSourceName() == null
    if (featured) {
        val progress = if (next.resumes) mangaChapterFraction(book, state) else 0f
        val remaining = next.chapter?.takeIf { next.resumes && !it.text }
            ?.let { mangaSavedPage(book, it, state) }?.let(::mangaPagesLeft)
        OrbitCoverTitleCard(
            cover, book.colourUrl(), book.id, mangaText(if (next.resumes) "Continue reading" else "Your series"),
            book.title, chapter, onContinue = null,
            modifier = Modifier.padding(horizontal = ReadMargin, vertical = 6.dp),
            cardModifier = scope.navigation.returnFocus.card("poster:${book.id}", poster)
                .focusProperties { if (canContinue) down = play }.testTag("manga:home:${book.id}"),
            onClick = {
                scope.navigation.returnFocus.pending = "poster:${book.id}"
                scope.openBook(book)
            },
            corner = if (!canContinue) null else (@Composable {
                OrbitPlayButton(false, { scope.continueReading(book, state) }, look,
                    Modifier.focusRequester(play).focusProperties { up = poster }, actionLabel = "Continue ${book.title}")
            }),
            below = { colors ->
                if (edition.isNotBlank()) Text(edition, style = fonts.body, color = colors.ink.copy(alpha = .82f),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            },
            scrollChips = false,
            chips = { colors ->
                if (progress > 0f) OrbitMoon(progress, look, size = 22.dp, color = colors.ink)
                Text(remaining ?: mangaText(when {
                    !canContinue -> "Open series"
                    next.resumes -> "Continue"
                    else -> "Read chapter"
                }), style = fonts.chip, color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            },
        )
        return
    }
    Column(scope.navigation.returnFocus.card("poster:${book.id}", poster).width(152.dp).focusProperties { if (canContinue) down = play }
        .cosmoFocusRing(press, 20.dp).clip(RoundedCornerShape(20.dp))
        .clickable(press, androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClickLabel = "Open series") {
            scope.navigation.returnFocus.pending = "poster:${book.id}"; scope.openBook(book)
        }
        .testTag("manga:home:${book.id}")) {
        Box {
            WatchPicture(cover, book.id, Modifier.fillMaxWidth().aspectRatio(148f / 208f), radius = 20.dp)
            if (canContinue) Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape)) {
                OrbitRoundButton(CosmoIcons.Play, "Continue ${book.title}", Color.White, { scope.continueReading(book, state) },
                    Modifier.focusRequester(play).focusProperties { up = poster }, size = 40.dp, bare = true)
            }
        }
        Row(Modifier.padding(top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OrbitMoon(mangaChapterFraction(book, state), look, size = 24.dp)
            Column(Modifier.weight(1f)) {
                Text(book.title, style = fonts.title.copy(fontSize = 13.5.sp, lineHeight = 17.sp), color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(chapter, style = small, color = look.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (edition.isNotBlank()) Text(edition, style = small, color = look.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
