package com.cosmotune.video.ui

import com.cosmotune.video.model.Kiosk
import com.cosmotune.video.model.ListItem
import com.cosmotune.video.model.Page
import com.cosmotune.video.model.PageToken
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.source.VideoSource
import com.cosmotune.video.source.VideoSourceError
import com.cosmotune.video.ui.home.HomeCache
import com.cosmotune.video.ui.home.HomeModel
import com.cosmotune.video.ui.home.KioskPhase
import com.cosmotune.video.ui.home.KioskPages
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.cosmotune.video.design.VideoMetrics

/**
 * Home of plan task Y-17: what the screen is made of, read from the source (there is no window and no Compose test harness here),
 * and what its data holder does, run against the fakes. The planner has its own test in `:shared`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeStructureTest {
    private val dir = "video/src/jvmSharedMain/kotlin/com/cosmotune/video/ui/home"
    private val names = listOf("VideoHome", "HomeShelves", "HomeKiosk", "HomeAccountFeed", "HomeDiscoveryControls")
    private fun code(name: String) = VideoSourceContract.code(VideoSourceContract.read("$dir/$name.kt"))
    private val all get() = names.associateWith { code(it) }
    private val screen get() = code("VideoHome")
    private val shelves get() = code("HomeShelves")
    private val navHost get() = VideoSourceContract.read("video/src/jvmSharedMain/kotlin/com/cosmotune/video/ui/shell/VideoNavHost.kt")

    // ---- The seams --------------------------------------------------------------------------------------------------------

    @Test fun theNavHostBranchIsTheOneLineOfThisTask() {
        val lines = navHost.lines()
        val branch = "                is VideoRoute.Home -> com.cosmotune.video.ui.home.VideoHome(contentPadding, wide)"
        assertEquals(1, lines.count { it == branch }, "the Home branch calls VideoHome with the host's padding and width")
        assertFalse("import com.cosmotune.video.ui.home" in navHost, "a fully qualified name, no new import line")
        assertFalse(lines.any { "VideoRoute.Home" in it && "VideoPlaceholder" in it }, "Home is no placeholder any more")
        // the other branches stay on their own lines with a blank line between (their owners replace them, not this task)
        val branches = lines.indices.filter { lines[it].trim().startsWith("is VideoRoute.") }
        assertEquals(22, branches.size)
        for (i in branches.dropLast(1)) assertTrue(lines[i + 1].isBlank(), "a blank line follows ${lines[i].trim()}")
        assertTrue("com.cosmotune.video.ui.actions.VideoActionsHost(contentPadding)" in navHost, "Y-16's action host stays")
    }

    @Test fun theScreenHasThePlansSignature() {
        val params = VideoSourceContract.parameters(VideoSourceContract.read("$dir/VideoHome.kt"), "VideoHome")
        assertEquals(listOf("contentPadding: PaddingValues", "wide: Boolean"), params)
        assertTrue(Regex("""(?m)^@Composable\s*\nfun VideoHome\(""").containsMatchIn(screen), "a public composable")
    }

    @Test fun thePlannerHasThePlansSignatures() {
        val src = VideoSourceContract.read("shared/src/commonMain/kotlin/com/cosmotune/video/home/HomePlanner.kt")
        assertEquals(listOf("history: List<HistoryEntry>"), VideoSourceContract.parameters(src, "continueWatching"))
        assertEquals(
            listOf("lastWatched: List<HistoryEntry>", "related: Map<String, List<ListItem>>", "history: List<HistoryEntry>"),   // Y-34: Shorts always left out, no switch
            VideoSourceContract.parameters(src, "forYou"),
        )
        assertEquals(
            listOf("feedShorts: List<VideoItem>", "relatedShorts: List<VideoItem>", "kioskShorts: List<VideoItem>"),
            VideoSourceContract.parameters(src, "shorts"),
        )
    }

    // ---- The screen -------------------------------------------------------------------------------------------------------

    @Test fun theTrendingKioskIsNeverNamedOrRequestedById() {
        for ((name, text) in all) assertFalse("trending" in text.lowercase(), "$name names a kiosk: the source offers the kiosks, by its own ids")
        assertTrue("source.kiosks()" in code("HomeKiosk") && "source.kiosk(candidate, null)" in code("HomeKiosk") && "source.kiosk(id, token)" in code("HomeKiosk"))
        assertTrue("graph.settings.update { it.copy(homeKiosk = kiosk.id) }" in screen, "the choice is remembered in the settings")
    }

    @Test fun everyListAndEveryRowOfTheListHasAKey() {
        var seen = 0
        for ((name, text) in all) {
            for (match in Regex("""\b(items|itemsIndexed|item)\(""").findAll(text)) {
                if (match.range.first > 0 && (text[match.range.first - 1].isLetterOrDigit() || text[match.range.first - 1] == '_')) continue
                seen++
                assertTrue("key =" in argumentsOf(text, match.range.last), "$name: ${match.value} has no key")
            }
        }
        assertTrue(seen >= 9, "found the lazy items (found $seen)")
        assertTrue("uniqueKeys(feed.items)" in screen && "uniqueKeys(items)" in shelves, "a repeat of a video in a list cannot crash it")
    }

    @Test fun homeIsOneFeedWithTheContinueShelfAndTheShortsShelfStandingInIt() {
        assertTrue("HomePlanner.stream(accountItems, subscriptionsShelf, forYou, kioskVideos)" in screen, "All is the planner's mixed feed")
        assertTrue("private fun HomeFeedPhone(" in screen && "private fun HomeFeedWide(" in screen, "a lazy column on a phone, a lazy grid on a wide page")
        assertTrue("LazyColumn(" in screen && "LazyVerticalGrid(" in screen && "GridCells.Fixed(columns)" in screen)
        assertTrue("stickyHeader(key = \"chips\"" in screen, "the chip row sticks to the top of the phone's list")
        assertTrue("Res.string.video_shelf_continue" in screen && "Res.string.video_shorts" in screen)
        assertTrue("HomePlanner.continueWatching(history)" in screen && "HomePlanner.subscriptionsShelf(feedItems)" in screen)
        assertTrue("HomePlanner.forYou(recent, related, history)" in screen && "HomePlanner.shorts(feedItems, fromRelated + accountItems.filter(ShortsFilter::isShort), model.items)" in screen)
        assertTrue("source.related(id)" in code("HomeKiosk"), "the feed's related videos are the related lists of the videos watched (with the source's second way to them)")
        assertTrue("watchedFraction(entry.positionMs, entry.durationMs)" in screen && "watched = continueWatched" in screen, "Continue watching has the watched bars")
        // Orbit board B: the colour card, Continue watching, From your subscriptions and the Shorts stand over the feed
        assertTrue("val hero = stream.firstOrNull { !it.isPlaylistCard }" in screen && "VideoLeadCard(" in screen, "the one large card is the feed's first video")
        assertTrue("Res.string.video_home_from_subscriptions" in screen && "Res.string.video_home_more_for_you" in screen)
        assertTrue("stream.filter { it.id !in shown }" in screen, "the feed under them leaves the card's and the row's videos out")
        assertTrue("hasContinue = all && continueItems.isNotEmpty()" in screen, "Continue watching only while some video is part-watched")
        // Moonlight: the large card first, the next few videos as small rows, then Continue watching, on the phone and on a wide page
        val phone = screen.substringAfter("private fun HomeFeedPhone(").substringBefore("private fun HomeFeedWide(")
        assertTrue(phone.indexOf("blocks.hero(") in 0 until phone.indexOf("blocks.continueShelf("), "the phone: the card before Continue watching")
        assertTrue("HomeRow(" in phone && "VideoCard(" !in phone, "the phone's feed is small rows, not a wall of cards")
        val wideFeed = screen.substringAfter("private fun HomeFeedWide(")
        assertTrue(wideFeed.indexOf("VideoLeadWide(blocks.hero") in 0 until wideFeed.indexOf("blocks.continueShelf("), "the wide page: the card, with rows beside it, before Continue watching")
        // every video on Home shows how far it was watched
        assertTrue("val feedWatched by rememberWatchedFractions(stream)" in screen && "watchedFraction = feed.watched[item.id]" in screen, "the feed's rows have the watched moon")
        assertTrue("watchedFraction = watched," in screen, "and the wide grid's cells")
        assertTrue("watched = subscriptionWatched" in screen, "and the shelf of the channels you follow")
        assertFalse("HomeChannelsShelf" in screen || "video_home_channels" in screen, "the channels you follow as discs are the Subscriptions page's")
    }

    @Test fun accountAndLocalPagingAreIndependentAndAccountFailureCanBeRetried() {
        assertTrue("val signedIn = accountState is AccountState.SignedIn" in screen)
        assertTrue("AccountHomeFeed(graph.account, scope)" in screen)
        val feed = VideoSourceContract.code(VideoSourceContract.read("$dir/HomeAccountFeed.kt"))
        assertTrue("account.home(null).getOrThrow()" in feed && "account.home(token).getOrThrow()" in feed)
        assertTrue("firstError" in feed && "moreError" in feed && "repeatedPage" in feed && "ensureActive()" in feed)
        assertTrue("val loadMore: () -> Unit = { if (all) accountFeed?.loadMore(); model.loadMore() }" in screen)
        assertTrue("DisposableEffect(accountFeed)" in screen && "accountFeed?.close()" in screen)
    }

    @Test fun theShelvesNeverWaitForTheKiosk() {
        val phase = screen.substringAfter("val phase = when {").substringBefore("val loadingMore")
        assertTrue("stream.isNotEmpty() -> KioskPhase.READY" in phase, "videos from the device or the account are shown while the kiosk is still coming")
        assertTrue("HomeModel(graph.source, scope).also { it.restore(regionKey, settings.homeKiosk, recentIds) }" in screen, "the first frame holds what the cache has")
        assertTrue("LaunchedEffect(graph, followsChannels) { if (followsChannels) refreshFeed(graph.feed) }" in screen)
        assertTrue("force: Boolean = false" in screen && "feed.refresh(force = force)" in screen, "Automatic refresh respects the cache; explicit Refresh can fetch again")
    }

    @Test fun theShortsShelfOpensThePagerAndHidesWithTheSwitchAndThereIsNoShortsChip() {
        assertTrue("val openShorts = { navigator.push(VideoRoute.ShortsHome) }" in screen)
        assertTrue("onSeeAll = openShorts" in screen, "the shelf's See all opens the pager")
        assertTrue("navigator.openShort(it, ShortsOrigin.Home, shorts)" in screen, "a card opens the pager at it with the shelf's Shorts")
        assertTrue("if (hideShorts) {\n            emptyList()" in screen, "the shelf goes with Hide Shorts")
        assertTrue("model.items.filterNot(ShortsFilter::isShort)" in screen, "the feed holds no Shorts: they stand in their shelf")
        // board frame 1: Shorts has its tab and its shelf; the chip row is All and the kiosks
        assertFalse("onShorts" in screen || "showShorts" in screen, "Home passes no Shorts chip")
        assertFalse("Res.string.video_shorts" in shelves || "showShorts" in shelves, "the chip row has no Shorts chip")
    }

    @Test fun theChipRowIsAllShortsAndTheKiosksInPillChips() {
        val chips = shelves.substringAfter("internal fun HomeChips(").substringBefore("/** Lays the content out")
        assertTrue("Res.string.video_home_label" in chips && "VideoChips(" in chips, "For you first, in the kit's chips (48 dp target, inverse neutral when chosen)")
        assertTrue("index == 0 -> onAll()" in chips && "else -> kiosks?.getOrNull(index - lead)?.let(onSelect)" in chips, "All is not a kiosk; the rest are")
        assertTrue("if (kiosks == null) repeat(CHIP_PLACEHOLDERS)" in chips && "CosmoShimmer(" in chips, "placeholders while the kiosks are on the way")
        val row = VideoSourceContract.code(VideoSourceContract.read("video/src/jvmSharedMain/kotlin/com/cosmotune/video/ui/blocks/VideoChips.kt"))
        assertTrue("OrbitSelectChip(label, selected = index == selected" in row && "OrbitChipRow(" in row, "one sideways row of Orbit's chips")
    }

    @Test fun theKioskStatesAreSkeletonsTheEmptyStateAndTheFeed() {
        assertTrue("private const val SKELETON_ROWS = 5" in screen)
        assertTrue("KioskPhase.LOADING ->" in screen && "KioskPhase.FAILED ->" in screen && "KioskPhase.READY ->" in screen)
        assertTrue("CosmoEmptyState(message = errorText, actionLabel = retryText, onAction = onRetry)" in screen)
        assertTrue("Res.string.video_list_error" in screen && "Res.string.video_retry" in screen)
        assertTrue("titleError, titleRetry, retryHome" in screen && "val retryHome: () -> Unit = { model.retry(fallback = all) }" in screen, "Try again asks the model again")
        assertTrue("if (feed.empty) item(key = \"empty\"" in screen && "CosmoEmptyState(message = feed.emptyText, actionLabel = retryText, onAction = onRetry)" in screen,
            "a page with nothing on it is the empty state with Try again")
        assertTrue("exhausted = phase == KioskPhase.READY && stream.isNotEmpty()" in screen, "the end-of-list note only follows cards")
    }

    @Test fun theKioskLoadsMoreBeforeTheEnd() {
        assertTrue("private const val LOAD_AHEAD_CARDS = 8" in screen)
        assertTrue("lastVisible >= total - LOAD_AHEAD_CARDS" in screen && "rememberUpdatedState(onLoadMore)" in screen)
        assertTrue("lastVisible >= total - columns * 2" in screen, "a wide page counts rows: two rows ahead")
        assertTrue("model.loadMore()" in screen)
    }

    @Test fun theWidePageIsAGridThatFillsItsWidth() {
        assertTrue("homeColumns(maxWidth)" in screen && "GridCells.Fixed(columns)" in screen)
        assertTrue("private const val CARD_MIN_DP = 320f" in screen && "private const val MIN_COLUMNS = 2" in screen && "private const val MAX_COLUMNS = 5" in screen)
        assertTrue("VideoMetrics.DESKTOP_MARGIN_DP" in screen && "VideoMetrics.GRID_COL_GAP_DP" in screen)
        assertTrue("VideoCardBody(" in screen, "the cards of the grid: the phone's anatomy, without its margin")
        assertTrue("cardWidth: Dp = VideoMetrics.SHELF_CARD_W_DP.dp" in shelves && VideoMetrics.SHELF_CARD_W_DP == 200f, "the small cards of the shelves")
    }

    @Test fun thereIsNoGreetingAndNoHeadingAboveTheChips() {
        for ((name, text) in all) {
            assertFalse("cosmo_home_" in text && "SharedRes.string" in text, "$name draws no greeting")
            assertFalse("CosmoPageHeader" in text || "HomeHeader" in text || "video_home_overline" in text, "$name draws no heading")
        }
    }

    @Test fun homeColumnsFillTheWidthFromTwoToFive() {
        fun columns(width: Float) = com.cosmotune.video.ui.home.homeColumns(androidx.compose.ui.unit.Dp(width))
        assertEquals(2, columns(840f))
        assertEquals(3, columns(1060f))
        assertEquals(4, columns(1420f))
        assertEquals(5, columns(1800f))
        assertEquals(5, columns(3000f), "never more than five")
    }

    @Test fun theGroundIsThePagesOwnGround() {
        val ground = VideoSourceContract.code(VideoSourceContract.read("video/src/jvmSharedMain/kotlin/com/cosmotune/video/ui/blocks/VideoGround.kt"))
        assertTrue("cosmoGroundUnder()" in ground && "Color(0x" !in ground, "the app's ground where the row stands, in every theme, no ground of Video's own")
        assertTrue("videoSolidGround()" in screen, "the chip row that sticks has the ground under it")
    }

    @Test fun titlesAndPicturesGoThroughDeArrowInsideEveryCard() {
        assertTrue("rememberVideoTitle(item)" in shelves && "rememberVideoThumbnail(item)" in shelves)
        assertEquals(1, Regex("""item = rememberBranded\(item\)""").findAll(shelves).count(), "the shelf's cards")
        assertEquals(1, Regex("""item = rememberBranded\(item\)""").findAll(screen).count(), "the phone's cards")
        assertEquals(2, Regex("""val shown = rememberBranded\(item\)""").findAll(screen).count(), "the wide page's cells and the colour card")
        for ((name, text) in all) assertFalse("graph.branding" in text || "DeArrow" in text.replace("DeArrow's", ""), "$name: the screens never call the DeArrow client")
    }

    @Test fun aTapPlaysThroughTheHandlerAndMoreOpensTheSheet() {
        assertTrue("actions.play(" in screen && "actions.handle(held.item, action, VideoSheetContext.DEFAULT, list = held.list)" in screen)
        assertTrue("VideoActionsSheet(" in screen && "sheet = HomeSheet(" in screen)
        assertFalse("playback.play(" in screen, "no page plays a video by itself")
        assertTrue("downloaded = held.item.id in downloaded" in screen && "rememberDownloadedIds()" in screen)
    }

    @Test fun theLivePaletteIsReadOnlyInDrawLambdas() {
        var seen = 0
        for ((name, text) in all) {
            var from = 0
            while (true) {
                val at = text.indexOf("live(", from)
                if (at < 0) break
                from = at + 1
                if (at > 0 && (text[at - 1].isLetterOrDigit() || text[at - 1] == '_')) continue
                seen++
                val inDraw = enclosingHeads(text, at).any { drawHead.containsMatchIn(it) }
                assertTrue(inDraw, "$name: live( at line ${text.take(at).count { it == '\n' } + 1} is not in a draw lambda")
            }
        }
        assertTrue(seen >= 0)
    }

    @Test fun nothingAllocatesInADrawLambdaAndNothingRemembersABrush() {
        val remembering = Regex("""remember\s*(\([^)]*\))?\s*\{[^}]*(Brush|SolidColor|\.live\()""")
        for ((name, text) in all) {
            assertNull(remembering.find(text), "$name remembers a brush or a live colour")
            var from = 0
            while (true) {
                val at = text.indexOf("onDrawBehind {", from)
                if (at < 0) break
                from = at + 1
                var depth = 0
                var end = at
                for (i in at until text.length) {
                    if (text[i] == '{') depth++
                    if (text[i] == '}' && --depth == 0) { end = i; break }
                }
                val body = text.substring(at, end)
                assertFalse(Regex("""Brush\.|Path\(|Stroke\(|listOf\(|mutableListOf|\.toList\(\)|\.map \{""").containsMatchIn(body), "$name: a draw lambda builds something per frame:\n$body")
            }
        }
    }

    @Test fun noColourIsPickedByHandNoPositionIsReadAndNoSourceNameAppears() {
        for ((name, text) in all) {
            assertFalse(Regex("""Color\(0x|Color\.(White|Black|Red|Green|Blue|Gray|Transparent|Yellow)|Color\([0-9]""").containsMatchIn(text), "$name picks a colour by hand")
            assertFalse("positionMs()" in text, "$name reads the player's position")
            assertFalse(Regex("""(?i)youtube|\bYT\b|schabi|newpipe|cookie""").containsMatchIn(text), "$name names the source, the extractor or a cookie")
            assertFalse("LocalVideoGraph.current.playback" in text || "graph.playback" in text, "$name has no business with the player")
        }
    }

    @Test fun noTextIsALiteralAndEveryImportFromMusicIsAllowed() {
        for ((name, text) in all) {
            for (match in Regex("""\bText\(""").findAll(text)) {
                val args = argumentsOf(text, match.range.last)
                assertTrue(args.trimStart().startsWith("text = ") || Regex("""^\s*\w""").containsMatchIn(args), "$name: Text( takes a value")
                assertFalse(Regex("""text\s*=\s*"""").containsMatchIn(args), "$name: a literal text")
            }
            assertFalse(Regex("""contentDescription\s*=\s*"""").containsMatchIn(text), "$name: a literal description")
            for (import in Regex("""import com\.cosmotune\.music\.[\w.]+""").findAll(text).map { it.value }) {
                assertTrue(
                    import in listOf(
                        "import com.cosmotune.music.ui.components.LocalShelfRowChrome",
                        "import com.cosmotune.music.ui.components.PullToRefresh",
                        "import com.cosmotune.music.sharedui.resources.Res",
                        "import com.cosmotune.music.sharedui.resources.show_all",
                        "import com.cosmotune.music.ui.haptics.Haptic",
                        "import com.cosmotune.music.ui.haptics.rememberHaptics",
                    ),
                    "$name imports $import from Music",
                )
            }
        }
        val strings = VideoSourceContract.read("video/src/commonMain/composeResources/values/strings.xml")
        for ((name, text) in all) {
            for (key in Regex("""Res\.string\.(video_\w+)""").findAll(text).map { it.groupValues[1] }.toSet()) {
                assertTrue("<string name=\"$key\">" in strings, "$name uses $key, which strings.xml declares")
            }
        }
    }

    // ---- HomeModel, run against the fakes ---------------------------------------------------------------------------------

    /** The fake source with the kiosk and the details calls under the test's hand. */
    private class ScriptedSource(val inner: FakeVideoSource = FakeVideoSource()) : VideoSource by inner {
        var kioskScript: (suspend (String, PageToken?) -> Page<VideoItem>)? = null
        val kioskCalls = mutableListOf<String>()

        override suspend fun kiosk(id: String, page: PageToken?): Page<VideoItem> {
            kioskCalls += "$id@${page?.value}"
            return kioskScript?.invoke(id, page) ?: inner.kiosk(id, page)
        }
    }

    private fun clockOf(now: LongArray): () -> Long = { now[0] }

    @Test fun startOffersTheSourcesKiosksAndShowsThePreferredOne() = runTest {
        val source = FakeVideoSource()
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        assertEquals(KioskPhase.LOADING, model.phase)
        assertNull(model.kiosks)
        model.start("|", "gaming")
        runCurrent()
        assertEquals(FakeVideoSource.KIOSKS, model.kiosks)
        assertEquals("gaming", model.selectedId)
        assertEquals(KioskPhase.READY, model.phase)
        assertEquals(FakeVideoSource.KIOSK_PAGE_SIZE, model.items.size)
        assertEquals(listOf("kiosks()", "kiosk(gaming)"), source.calls)
    }

    @Test fun anUnknownChoiceFallsBackToTheFirstKioskNeverToTrending() = runTest {
        val source = FakeVideoSource()
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        model.start("|", "trending")
        runCurrent()
        assertEquals("music", model.selectedId)
        assertEquals(listOf("kiosks()", "kiosk(music)"), source.calls)
        for (kiosk in FakeVideoSource.KIOSKS) {
            model.select(kiosk.id)
            runCurrent()
        }
        model.loadMore()
        runCurrent()
        assertTrue(source.calls.filter { it.startsWith("kiosk(") }.none { "trending" in it.lowercase() }, "a kiosk is only ever requested by an id the source offered")
        assertTrue(source.calls.filter { it.startsWith("kiosk(") }.all { call -> FakeVideoSource.KIOSKS.any { call == "kiosk(${it.id})" } })
    }

    @Test fun loadMoreAppendsThePagesWithoutRepeatsAndStopsAtTheEnd() = runTest {
        val source = ScriptedSource()
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        val video = FakeVideoSource.videos
        source.kioskScript = { _, page ->
            when (page?.value) {
                null -> Page(video.subList(0, 3), PageToken("p2"))
                "p2" -> Page(video.subList(2, 6), PageToken("p3"))   // video 3 comes again
                else -> Page(video.subList(6, 8), null)
            }
        }
        model.start("|", "music")
        runCurrent()
        assertEquals(video.subList(0, 3).map { it.id }, model.items.map { it.id })
        model.loadMore()
        assertTrue(model.loadingMore, "a card skeleton stands at the end while the page is on its way")
        model.loadMore()   // asked again while loading: no second request
        runCurrent()
        assertFalse(model.loadingMore)
        assertEquals(video.subList(0, 6).map { it.id }, model.items.map { it.id }, "the repeated video is shown once, in place")
        model.loadMore()
        runCurrent()
        assertEquals(video.subList(0, 8).map { it.id }, model.items.map { it.id })
        model.loadMore()
        runCurrent()
        assertEquals(listOf("music@null", "music@p2", "music@p3"), source.kioskCalls, "nothing is asked for after the last page")
    }

    @Test fun aFailedPageKeepsTheTokenForTheNextTry() = runTest {
        val source = ScriptedSource()
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        var fail = false
        source.kioskScript = { _, page ->
            if (page != null && fail) throw VideoSourceError.Network("down", null)
            if (page == null) Page(FakeVideoSource.videos.take(3), PageToken("p2")) else Page(FakeVideoSource.videos.drop(3).take(2), null)
        }
        model.start("|", "music")
        runCurrent()
        fail = true
        model.loadMore()
        runCurrent()
        assertEquals(3, model.items.size, "the cards stay")
        assertEquals(KioskPhase.READY, model.phase)
        assertFalse(model.loadingMore)
        fail = false
        assertTrue(model.moreError)
        model.loadMore()
        runCurrent()
        assertEquals(3, model.items.size, "automatic scrolling does not hammer a failed page")
        model.retryMore()
        runCurrent()
        assertEquals(5, model.items.size, "explicit retry resumes the same continuation without clearing useful cards")
    }

    @Test fun anAnswerForAKioskTheUserLeftIsDropped() = runTest {
        val source = ScriptedSource()
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        val gate = CompletableDeferred<Unit>()
        source.kioskScript = { id, page ->
            if (id == "music" && page == null && !gate.isCompleted) gate.await()
            Page(listOf(FakeVideoSource.videos[if (id == "music") 0 else 1]), null)
        }
        model.start("|", "music")
        runCurrent()
        assertEquals(KioskPhase.LOADING, model.phase)
        model.select("gaming")
        runCurrent()
        assertEquals(listOf("fakevideo02"), model.items.map { it.id })
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("gaming", model.selectedId)
        assertEquals(listOf("fakevideo02"), model.items.map { it.id }, "the late answer of the first kiosk does not replace the cards")
    }

    @Test fun aFailureShowsTheErrorStateAndTryAgainRecovers() = runTest {
        val source = FakeVideoSource()
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        source.failNext(VideoSourceError.Network("down", null))
        model.start("|", "music")
        runCurrent()
        assertEquals(KioskPhase.FAILED, model.phase, "the kiosks did not come")
        assertNull(model.kiosks)
        model.retry()
        runCurrent()
        assertEquals(KioskPhase.READY, model.phase)
        assertEquals("music", model.selectedId)
        // a kiosk page that fails: the chips are there, the cards are not
        val scripted = ScriptedSource()
        val second = HomeModel(scripted, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        var failures = 1
        scripted.kioskScript = { id, page -> if (failures-- > 0) throw VideoSourceError.Parsing("changed", null) else scripted.inner.kiosk(id, page) }
        second.start("|", "movies")
        runCurrent()
        assertEquals(KioskPhase.FAILED, second.phase)
        assertEquals(FakeVideoSource.KIOSKS, second.kiosks, "the chips stay")
        second.retry()
        runCurrent()
        assertEquals(KioskPhase.READY, second.phase)
        assertEquals("movies", second.selectedId)
    }

    @Test fun anEmptyFirstPageIsTheEmptyStateToo() = runTest {
        val source = ScriptedSource()
        source.kioskScript = { _, _ -> Page(emptyList(), null) }
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        model.start("|", "live")
        runCurrent()
        assertEquals(KioskPhase.READY, model.phase)
        assertTrue(model.empty, "nothing came: the empty state")
        assertFalse(model.exhausted, "never the end-of-list note on an empty page")
        assertEquals("live", model.selectedId, "when every chart is empty the one asked for stays")
    }

    @Test fun anEmptyChartGivesWayToTheNextOneWithVideos() = runTest {
        val source = ScriptedSource()
        // The site's Music and Movies charts come back with nothing and no next page.
        source.kioskScript = { id, page -> if (id == "music" || id == "movies") Page(emptyList(), null) else source.inner.kiosk(id, page) }
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        model.start("|", "music")
        runCurrent()
        assertEquals(KioskPhase.READY, model.phase)
        assertEquals("gaming", model.selectedId, "Home opens on the next chart that has videos")
        assertTrue(model.items.isNotEmpty())
        assertFalse(model.empty)
        assertEquals(listOf("music@null", "gaming@null"), source.kioskCalls)
        // A chip asks for its own chart only: Music stays empty and says so.
        model.select("music")
        runCurrent()
        assertEquals("music", model.selectedId)
        assertTrue(model.empty)
        // Back to All: it draws on the chart that has videos again, from what is already loaded.
        model.showAll()
        runCurrent()
        assertEquals("gaming", model.selectedId)
        assertFalse(model.empty)
        assertEquals(listOf("music@null", "gaming@null"), source.kioskCalls, "both answers were kept: nothing is asked again")
        // Coming back to Home shows the chart that has videos at once.
        val cache = HomeCache().apply {
            reset("|"); kiosks = FakeVideoSource.KIOSKS
            pages["music"] = KioskPages(emptyList(), null, 1_000)
            pages["gaming"] = KioskPages(FakeVideoSource.videos.take(3), null, 1_000)
        }
        val again = HomeModel(source, backgroundScope, cache, clockOf(longArrayOf(2_000)))
        again.restore("|", "music", emptyList())
        assertEquals("gaming", again.selectedId)
        assertEquals(3, again.items.size)
    }

    @Test fun aFailedChartIsAnErrorNotAFallback() = runTest {
        val source = ScriptedSource()
        source.kioskScript = { _, _ -> throw VideoSourceError.Network("offline", null) }
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        model.start("|", "music")
        runCurrent()
        assertEquals(KioskPhase.FAILED, model.phase)
        assertEquals(listOf("music@null"), source.kioskCalls, "a failure does not walk every chart")
        assertFalse(model.empty)
    }

    @Test fun repeatedKioskTokenStopsAndARefreshFailureKeepsLoadedCards() = runTest {
        val source = ScriptedSource()
        var fail = false
        source.kioskScript = { _, _ ->
            if (fail) throw VideoSourceError.Network("offline", null)
            Page(FakeVideoSource.videos.take(2), PageToken("repeat"))
        }
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        model.start("IN|ta", "music"); runCurrent()
        model.loadMore(); runCurrent()
        assertTrue(model.repeatedPage); assertTrue(model.exhausted)
        repeat(4) { model.loadMore() }; runCurrent()
        assertEquals(listOf("music@null", "music@repeat"), source.kioskCalls)
        fail = true; model.retry(); runCurrent()
        assertEquals(2, model.items.size); assertEquals(KioskPhase.READY, model.phase); assertTrue(model.initialError)
    }

    @Test fun theCacheShowsAKioskAtOnceAndForgetsItAfterTenMinutesOrARegionChange() = runTest {
        val now = longArrayOf(1_000)
        val cache = HomeCache()
        val source = FakeVideoSource()
        val first = HomeModel(source, backgroundScope, cache, clockOf(now))
        first.start("IN|ta", "music")
        runCurrent()
        first.loadMore()
        runCurrent()
        val calls = source.calls.size
        assertEquals(12, first.items.size)

        // coming back from a video: a new model over the same cache shows the list at once, without a call
        val back = HomeModel(source, backgroundScope, cache, clockOf(now))
        back.start("IN|ta", "music")
        assertEquals(KioskPhase.READY, back.phase)
        assertEquals(12, back.items.size, "every page that was loaded")
        assertEquals(FakeVideoSource.KIOSKS, back.kiosks)
        assertEquals(calls, source.calls.size)

        // the other kiosk, and back: the first one is still there
        back.select("gaming")
        runCurrent()
        val afterGaming = source.calls.size
        back.select("music")
        assertEquals(12, back.items.size)
        assertEquals(afterGaming, source.calls.size)

        // ten minutes on, the list stays on screen while its first page is asked for again
        now[0] += HomeCache.PAGES_TTL_MS
        back.select("gaming")
        assertEquals(KioskPhase.READY, back.phase)
        assertTrue(back.items.isNotEmpty(), "the cards of before stay while they refresh")
        runCurrent()
        assertEquals(afterGaming + 1, source.calls.size)
        assertEquals(KioskPhase.READY, back.phase)

        // another region: everything is forgotten, the kiosks too
        back.start("DE|de", "music")
        assertEquals(KioskPhase.LOADING, back.phase)
        assertNull(back.kiosks)
        runCurrent()
        assertEquals(KioskPhase.READY, back.phase)
        assertEquals(2, source.calls.count { it == "kiosks()" }, "once for the launch, once more for the other region")
    }

    @Test fun restoreFillsTheStateFromTheCacheInTheFirstFrameWithoutStartingAnything() = runTest {
        val now = longArrayOf(1_000)
        val cache = HomeCache()
        val source = FakeVideoSource()
        val ids = listOf("fakevideo01", "fakevideo02")
        val first = HomeModel(source, backgroundScope, cache, clockOf(now))
        first.start("IN|ta", "gaming")
        first.loadRelated(ids)
        runCurrent()
        val calls = source.calls.size

        val back = HomeModel(source, backgroundScope, cache, clockOf(now))
        back.restore("IN|ta", "gaming", ids)
        assertEquals(KioskPhase.READY, back.phase)
        assertEquals("gaming", back.selectedId)
        assertEquals(first.items, back.items)
        assertEquals(FakeVideoSource.KIOSKS, back.kiosks)
        assertEquals(ids, back.related.keys.toList())
        runCurrent()
        assertEquals(calls, source.calls.size, "restoring asks for nothing")

        // nothing cached, or another region: restore leaves the placeholders
        val empty = HomeModel(source, backgroundScope, HomeCache(), clockOf(now))
        empty.restore("IN|ta", "gaming", ids)
        assertEquals(KioskPhase.LOADING, empty.phase)
        assertNull(empty.kiosks)
        assertTrue(empty.related.isEmpty())
        val later = longArrayOf(1_000 + HomeCache.PAGES_TTL_MS)
        // pages older than ten minutes are shown too, and start asks for the first page again behind them
        val stale = HomeModel(source, backgroundScope, cache, clockOf(later))
        stale.restore("IN|ta", "gaming", ids)
        assertEquals(KioskPhase.READY, stale.phase, "a return is never blank")
        assertEquals(first.items, stale.items)
        val before = source.calls.size
        stale.start("IN|ta", "gaming")
        assertEquals(KioskPhase.READY, stale.phase)
        runCurrent()
        assertEquals(before + 1, source.calls.size, "the stale first page is fetched again")
        val region = HomeModel(source, backgroundScope, cache, clockOf(now))
        region.restore("DE|de", "gaming", ids)
        assertEquals(KioskPhase.LOADING, region.phase, "another region has other charts")
        assertTrue(region.related.isEmpty())
    }

    @Test fun relatedListsAreFetchedOncePerLaunchAndAFailureWaitsTenMinutes() = runTest {
        val now = longArrayOf(1_000)
        val cache = HomeCache()
        val source = FakeVideoSource()
        val model = HomeModel(source, backgroundScope, cache, clockOf(now))
        val ids = listOf("fakevideo01", "fakevideo02", "fakevideo03")
        model.loadRelated(ids)
        assertTrue(model.related.isEmpty(), "nothing is known before the answers")
        runCurrent()
        assertEquals(ids, model.related.keys.toList())
        assertTrue(model.related.values.all { list -> list.isNotEmpty() && list.all { it is ListItem.Video } })
        assertEquals(ids.map { "details($it)" }, source.calls, "one call for each video, details only")

        // again, in a new model over the same cache: known at once, no call
        val again = HomeModel(source, backgroundScope, cache, clockOf(now))
        again.loadRelated(ids)
        assertEquals(ids, again.related.keys.toList())
        runCurrent()
        assertEquals(3, source.calls.size)

        // a failure: that video has no list, and is not asked for again at once
        val fresh = HomeModel(source, backgroundScope, HomeCache(), clockOf(now))
        source.failNext(VideoSourceError.Network("down", null))
        fresh.loadRelated(listOf("fakevideo04", "fakevideo05"))
        runCurrent()
        assertEquals(listOf("fakevideo05"), fresh.related.keys.toList())
        val before = source.calls.size
        fresh.loadRelated(listOf("fakevideo04", "fakevideo05"))
        runCurrent()
        assertEquals(before, source.calls.size, "the failed video waits")
        now[0] += HomeCache.RELATED_RETRY_MS
        fresh.loadRelated(listOf("fakevideo04", "fakevideo05"))
        runCurrent()
        assertEquals(listOf("fakevideo04", "fakevideo05"), fresh.related.keys.toList())
        assertEquals(before + 1, source.calls.size, "only the failed one was asked for")
    }

    @Test fun theKioskIsTheOnlyThingTheSourceIsAskedForAtStart() = runTest {
        val source = FakeVideoSource()
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        model.start("|", "podcasts")
        runCurrent()
        assertEquals(setOf("kiosks", "kiosk"), source.calls.map { it.substringBefore("(") }.toSet())
        assertEquals(Kiosk("podcasts", "Podcasts"), model.kiosks?.first { it.id == model.selectedId })
    }

    // ---- Reading the source -----------------------------------------------------------------------------------------------

    /** The text before the `{` of every block that encloses [index], innermost first. */
    private fun enclosingHeads(code: String, index: Int): List<String> {
        val heads = ArrayList<String>()
        var depth = 0
        var i = index - 1
        while (i >= 0) {
            when (code[i]) {
                '}' -> depth++
                '{' -> if (depth > 0) depth-- else heads += code.substring(maxOf(0, i - 120), i)
            }
            i--
        }
        return heads
    }

    private val drawHead = Regex("""(drawBehind|drawWithCache|drawWithContent|onDrawBehind|onDrawWithContent|graphicsLayer|Canvas)\s*(\([^)]*\))?\s*$""")

    /** The text inside the parentheses that open at [open] in [code]. */
    private fun argumentsOf(code: String, open: Int): String {
        var depth = 0
        for (i in open until code.length) {
            when (code[i]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return code.substring(open + 1, i)
            }
        }
        error("the parenthesis at $open is never closed")
    }
}
