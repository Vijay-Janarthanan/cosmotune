package com.cosmotune.ui

import com.cosmotune.ui.watch.WatchNav
import com.cosmotune.ui.watch.WatchTab
import com.cosmotune.ui.watch.asSummary
import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.WatchKey
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What Watch's pages promise a person who presses things: nothing drawn as a button does nothing. */
class WatchPagesContractTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
    private fun read(path: String) = File(root, path).readText().replace(Regex("""\s+"""), " ")

    @Test fun switchingLiveChannelsReplacesThePlayerAboveTheGuide() {
        val first = Channel(WatchKey.channel("test", "first"), "test", "First")
        val second = Channel(WatchKey.channel("test", "second"), "test", "Second")
        try {
            WatchNav.go(WatchTab.LIVE)
            WatchNav.playChannel(PlayTarget.Live(first), first.asSummary())
            WatchNav.playChannel(PlayTarget.Live(second), second.asSummary())
            assertEquals(1, WatchNav.stack.value.size)
            assertTrue(WatchNav.back())
            assertTrue(WatchNav.stack.value.isEmpty())
            assertEquals(WatchTab.LIVE, WatchNav.tab.value)
        } finally {
            WatchNav.go(WatchTab.HOME)
        }
    }

    @Test fun closingFromTheNotificationTakesThePlayerPagesAway() {
        val channel = Channel(WatchKey.channel("test", "first"), "test", "First")
        try {
            WatchNav.go(WatchTab.LIVE)
            WatchNav.openTitle(channel.asSummary())
            WatchNav.playChannel(PlayTarget.Live(channel), channel.asSummary())
            WatchNav.closePlayer()
            assertEquals(1, WatchNav.stack.value.size)
            assertTrue(WatchNav.stack.value.none { it is com.cosmotune.ui.watch.WatchRoute.Play })
            assertEquals(WatchTab.LIVE, WatchNav.tab.value)
        } finally {
            WatchNav.go(WatchTab.HOME)
        }
        val watch = read("app/src/main/java/com/cosmotune/music/watch/AndroidWatch.kt")
        assertTrue("WatchNav.closePlayer()" in watch, "the notification's Close also takes Watch's player page away")
    }

    @Test fun theCastArePicturesNotButtonsThatDoNothing() {
        val title = read("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/watch/WatchTitlePage.kt")
        assertTrue("OrbitPortrait(person.name, person.photoUrl, 96.dp, fonts, look, onClick = null)" in title, "a cast portrait has no click")
        assertFalse(Regex("""OrbitPortrait\([^)]*onClick = \{\s*\}""").containsMatchIn(title), "no portrait with an empty click")
        val portrait = read("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/orbit/OrbitBrowse.kt")
        assertTrue("onClick: (() -> Unit)?," in portrait, "the portrait's click may be left out")
        assertTrue(".then(if (onClick != null) Modifier.longPressMenuClickable(onClick = onClick, onLongClick = onLongClick)" in portrait, "and then it is not clickable")
    }

    @Test fun muteAndAudioHaveTheirOwnIcons() {
        val player = read("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/watch/WatchPlayerPage.kt")
        assertTrue("WatchRoundButton(CosmoIcons.Volume, if (state.muted) \"Unmute\" else \"Mute\"" in player, "Mute is the speaker")
        assertTrue("WatchRoundButton(CosmoIcons.Waveform, \"Audio\"" in player, "the round Audio button is the waveform")
        assertTrue("WatchCardChip(\"Audio\", ink, fonts, onClick = { audio = true }, icon = CosmoIcons.Waveform" in player, "the Audio chip is the waveform")
        assertFalse(Regex("""CosmoIcons\.Volume, "Audio"|"Audio"[^)]*icon = CosmoIcons\.Volume""").containsMatchIn(player), "Audio never borrows the speaker")
    }

    @Test fun theControlsAreOnThePictureAndKeepTheCountdownAndSkipIntroWithTheControlsHidden() {
        // The owner approved the player-controls board on 2026-11-30: play and the seek bar moved from the film card onto the picture.
        val src = File(root, "sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/watch/WatchPlayerPage.kt").readText()
        val screen = SourceContract.functionBody(src, "WatchPlayerScreen").replace(Regex("""\s+"""), " ")
        assertTrue("cinema -> com.cosmotune.ui.fullscreen.FullScreenWindow({ cinema = false }, landscape = aspect >= 1f) {" in screen, "the host's full window, a wide film held sideways")
        assertTrue("PlayerLayer( spec(full)," in screen, "the one player, on the page and in full screen")
        assertTrue("layer(m, r, false, if (wide) PlayerLayerLayout.DESK else PlayerLayerLayout.PAGE)" in screen && "FullScreenLayoutBox { layout -> layer(Modifier.fillMaxSize(), 0.dp, true, layout) }" in screen)
        val spec = SourceContract.functionBody(src, "watchSpec").replace(Regex("""\s+"""), " ")
        for (menu in listOf("\"Subtitles\"", "\"Audio\"", "\"Sources\"", "\"Picture size\"")) assertTrue(menu in spec, "$menu is in the settings")
        assertTrue("PlayerButton(com.cosmotune.ui.components.PlayerIcons.Episodes, \"Episodes\"" in spec, "Episodes at the top right (frame 5)")
        // The overlay is drawn whether the controls show or not: the countdown and Skip intro are always a tap away.
        val overlay = screen.substringAfter("{ over ->")
        assertTrue(Regex("""state\.nextEpisode != null && state\.nextEpisodeInMs != null.*NextEpisodeRow\(state, controls,""").containsMatchIn(overlay), "the countdown row with Play now and Cancel")
        assertTrue("state.skipIntervals.firstOrNull { position() in it.startMs until it.endMs }" in overlay && "controls.seekTo(skip.endMs)" in overlay, "Skip intro")
        assertTrue("bottom = over.bottomClearance" in overlay, "above the seek bar while the controls show, by the edge when hidden")
        val card = SourceContract.functionBody(src, "FilmCard")
        assertFalse("OrbitPlayButton(" in card || "OrbitProgressLine(" in card, "the card keeps no play button or seek line")
    }

    // ---- the redesign (Video and Watch board, frames 6 to 12) ---------------------------------------------------------------

    private val dir = "sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/watch/"

    @Test fun thePhoneHasFourTabsAndTheProfileMenuHoldsPluginsAndSettings() {
        assertEquals(listOf(WatchTab.HOME, WatchTab.FILMS, WatchTab.LIVE, WatchTab.MY_LIST), com.cosmotune.ui.watch.WATCH_PHONE_TABS)
        assertEquals(setOf(WatchTab.DOWNLOADS, WatchTab.PLUGINS, WatchTab.SETTINGS), com.cosmotune.ui.watch.WATCH_MENU_PAGES)
        val app = read(dir + "WatchApp.kt")
        assertFalse("WATCH_PHONE_TABS.forEach { t -> OrbitSelectChip(" in app, "the tabs are no longer chips in the head")
        assertTrue("com.cosmotune.ui.shell.CosmoNavShell(" in app && "selectedIndex = WATCH_PHONE_TABS.indexOf(lit)," in app && "onTabSelected = { WatchNav.go(WATCH_PHONE_TABS[it]) }," in app,
            "the four tabs stand in the shared bottom bar (or the rail from 600 dp)")
        assertTrue("navigation = navShown," in app && "val navShown = showNavigation && top !is WatchRoute.Play" in app, "on every page but the player")
        assertFalse("WatchTab.entries.forEach" in app, "no chip for every page any more")
        for (entry in listOf("OrbitMenuItem(\"Plugins\"", "OrbitMenuItem(\"Settings\"")) assertTrue(entry in app, "the profile menu has $entry")
        assertTrue("OrbitMenuItem(\"Downloads\"" in app, "Downloads is in the profile menu and My list, so Browse has its tab")
        assertTrue("showNavigation && tab in WATCH_MENU_PAGES -> ({ WatchBackHeader(" in app, "the menu's pages come back with a back button")
    }

    @Test fun searchIsTheRoundButtonBesideThePillAndPressedAgainClearsTheBox() {
        val app = read(dir + "WatchApp.kt")
        assertTrue("com.cosmotune.ui.shell.CosmoNavSearch(\"Search\", selected = tab == WatchTab.SEARCH, onClick = WatchNav::tapSearch)" in app)
        assertTrue("search = search," in app && "onHeightChanged = { dockPx = it }, search = search," in app, "the bar and the rail both carry it")
        assertFalse(WatchTab.SEARCH in com.cosmotune.ui.watch.WATCH_PHONE_TABS, "no tab is lit while Search is open")
        try {
            WatchNav.go(WatchTab.HOME)
            WatchNav.tapSearch()
            assertEquals(WatchTab.SEARCH, WatchNav.tab.value)
            val before = WatchNav.searchAgain.value
            WatchNav.tapSearch()
            assertEquals(before + 1, WatchNav.searchAgain.value, "pressed again on Search: the page clears and focuses its box")
        } finally {
            WatchNav.go(WatchTab.HOME)
        }
        val page = read(dir + "WatchSearchPage.kt")
        assertTrue("LaunchedEffect(again) { if (again != seenAgain) { seenAgain = again; text = \"\"; focus.request() } }" in page)
        assertTrue("CosmoSearchPage(" in page && "repository.findAsAnswered(query, year)" in page, "the shared page, asking the sources with the filters")
        assertTrue("onClick = { open(s) }" in page && "actions.open(s)" in page, "a result opens its page")
        assertTrue("if (sources.size > 1) add(CosmoSearchFilter(\"source\"" in page, "Source only with more than one source on")
    }

    @Test fun theStatusBarBandIsSolidOverTheBar() {
        val app = read(dir + "WatchApp.kt")
        assertTrue("height(with(density) { bar.toDp() }).then(Modifier.cosmoTopGround(shown = { 1f }))" in app, "solid over the bar in the app's own ground, fading only below it")
        assertFalse("OrbitStatusBarScrim(" in app, "not the see-through scrim")
    }

    @Test fun backFromPluginsReturnsToWatchSettings() {
        try {
            WatchNav.go(WatchTab.PLUGINS)
            assertTrue(WatchNav.back())
            assertEquals(WatchTab.SETTINGS, WatchNav.tab.value)
            assertTrue(WatchNav.back())
            assertEquals(WatchTab.HOME, WatchNav.tab.value)
        } finally {
            WatchNav.go(WatchTab.HOME)
        }
    }

    @Test fun homeOpensOnAStageAndEverythingUnderItIsSmall() {
        val home = read(dir + "WatchHomePage.kt")
        assertTrue(home.indexOf("item(key = STAGE_KEY)") in 0 until home.indexOf("item(key = \"watch:continue\")"), "the stage, then Continue watching")
        assertFalse("OrbitBiteCard(" in home, "no second big card under it")
        assertTrue("listOf(WatchTab.FILMS to \"Films\", WatchTab.SERIES to \"Series\")" in home, "Browse's two halves; Live TV is its own tab, not a filter")
        assertTrue("onAction = { WatchNav.go(WatchTab.LIVE) }" in home, "Live now opens Live TV")
        assertTrue("progress = watched[s.key]" in home, "posters in the rows show how far they were watched")
    }

    @Test fun theStageTurnsThroughTheFeaturedTitleAndWidePicturesOnly() {
        fun film(id: Int, art: String? = "https://example.test/$id.jpg") =
            com.cosmotune.watch.model.TitleSummary(WatchKey.tmdbFilm(id), com.cosmotune.watch.model.TitleType.FILM, "Film $id", 2020, backdropUrl = art)
        fun row(id: String, vararg items: com.cosmotune.watch.model.TitleSummary) = com.cosmotune.watch.HomeRow(id, id, items.toList())
        val rows = listOf(row("a", film(1), film(2, null), film(3), film(4)), row("b", film(3), film(5)), row("c", film(6), film(7)), row("d", film(8)))
        val home = com.cosmotune.watch.WatchHome(com.cosmotune.watch.Featured(film(1)), emptyList(), emptyList(), rows)
        val names = com.cosmotune.ui.watch.stageTitles(home).map { it.name }
        assertEquals(listOf("Film 1", "Film 3", "Film 5", "Film 6", "Film 7"), names, "the featured one once, none without a picture, five at most")
        assertTrue(com.cosmotune.ui.watch.stageTitles(home.copy(featured = null)).isEmpty(), "no stage when nothing is featured")
    }

    @Test fun aTitlePageHasOneMainActionAndASeriesAlwaysPlays() {
        val title = read(dir + "WatchTitlePage.kt")
        assertTrue("val playable = !series || nextUp != null || firstEpisode != null" in title, "a series not started plays its first episode")
        assertTrue("series && first != null && page != null -> actions.playEpisode(page, first)" in title)
        assertEquals(1, Regex("""StagePlay\(""").findAll(title).count(), "one Play")
        assertFalse("OrbitMenuItem(if (inList) \"Remove from My list\"" in title, "My list is not in the menu twice")
        for (item in listOf("Watch together", "Trailer", "Add to Watch playlist", "Play a random episode", "Anime opening and ending skips")) assertTrue("OrbitMenuItem(\"$item\"" in title, "$item is under More")
        assertTrue(title.indexOf("item(key = \"title:sources\")") in 0 until title.indexOf("item(key = \"title:tabs\")"), "Play from above the tabs")
        assertTrue("private const val PLAY_FROM_SHOWN = 3" in title, "the best three copies, then Show all")
    }

    @Test fun playSaysWhichEpisodeItWillPlay() {
        val e = com.cosmotune.watch.model.Episode(WatchKey("e:tmdb:1:2:4"), WatchKey("s:tmdb:1"), 2, 4, "Low Water")
        val next = com.cosmotune.watch.NextUp(e, null, resume = true)
        assertEquals("Resume S2 E4", com.cosmotune.ui.watch.playLabel(true, next, null, null, seasons = 3))
        assertEquals("Resume episode 4", com.cosmotune.ui.watch.playLabel(true, next, null, null, seasons = 1))
        assertEquals("Play episode 4", com.cosmotune.ui.watch.playLabel(true, null, e, null, seasons = 1))
        assertEquals("Play", com.cosmotune.ui.watch.playLabel(false, null, null, null, seasons = 0))
    }

    @Test fun aPageFadingOutNeverTakesTheNextPagesClaimOnTheStatusBar() {
        val bar = com.cosmotune.music.ui.theme.PictureUnderStatusBar
        val first = Any(); val second = Any()
        bar.claim(first); bar.claim(second); bar.release(first)
        assertTrue(bar.shown, "the page that came in still has its picture there")
        bar.release(second)
        assertFalse(bar.shown)
    }

    @Test fun whatPlayWillDoIsSaidUnderTheTitle() {
        val series = WatchKey("s:tmdb:1")
        val first = com.cosmotune.watch.model.Episode(WatchKey("e:tmdb:1:1:1"), series, 1, 1, "Pilot")
        assertEquals("Play Season 1, Episode 1, 24 episodes", com.cosmotune.ui.watch.playLine(true, null, first, null, 24))
        assertEquals(null, com.cosmotune.ui.watch.playLine(true, null, null, null, null))
    }

    @Test fun closingThePlayerKeepsTheFilmInTheSmallPlayer() {
        val page = read(dir + "WatchPlayerPage.kt")
        assertTrue("if (!keepsPlaying && (!route.attached || returned)" in page, "where Watch draws the small player the page does not stop the film")
        val app = read(dir + "WatchApp.kt")
        assertTrue("val mini = keepsPlaying && top !is WatchRoute.Play" in app && "WatchMiniPlayer(keptPlayback" in app, "the capsule shows over every other page")
        assertTrue("miniPlayer = if (mini && keptPlayback != null) ({ WatchMiniPlayer(keptPlayback, fonts, look, docked = true) }) else null," in app,
            "on the phone it stands in the dock, above the bottom bar")
        assertTrue("onDispose { if (keptPlayback != null && !pageUnderPlayer) stopWhenLeaving(keptPlayback) }" in app, "leaving Watch stops it")
        val mini = read(dir + "WatchMiniPlayer.kt")
        assertTrue("WatchNav.showPlaying(target, summary)" in mini, "a tap reopens the player on what plays")
        assertTrue("onClick = { player.stop() }" in mini, "close stops the film")
    }

    @Test fun watchSettingsAreTheSharedSettingsRowsWithPluginsInside() {
        val settings = read(dir + "WatchSettingsPage.kt")
        assertTrue("CosmoSettingsGroup(header = \"Sources and add-ons\")" in settings, "Sources and add-ons first")
        assertTrue("CosmoSettingsRow(Icons.Rounded.Extension, \"Plugins\"" in settings && "onClick = onPlugins" in settings &&
            "WatchSettingsContent(onPlugins = { plugins = true })" in settings, "The common Settings Plugins row opens its manager")
        for (group in listOf("Profiles", "Display", "Connected services")) assertTrue("header = \"$group\"" in settings, "the $group group")
        assertFalse("fun WatchSettingsPage(" in read(dir + "WatchPluginsPage.kt"), "the hand-built page is gone")
    }

    @Test fun myListHasItsTabsWithCountsSortSelectAndUndo() {
        val list = read(dir + "WatchListPages.kt")
        assertTrue("count = list.size" in list && "count = playlists.size" in list && "count = kept.size" in list)
        assertTrue("MyListSort.entries" in list && "WatchCardChip(\"Select\"" in list)
        assertTrue("LocalOrbitUndo.current" in list && "gone.forEach { actions.setInMyList(it, true) }" in list && "CosmoToast(" !in list,
            "removing says so on the window's Undo snackbar, not the old toast")
        assertTrue("progress = how" in list && "OrbitViewToggle(MyListView.grid" in list, "posters and rows show how far they were watched")
    }

    @Test fun liveTvOnThePhoneHasThreeDropdownsAndALogoColumn() {
        val live = read(dir + "WatchLivePage.kt")
        for (name in listOf("\"Country\"", "\"Language\"", "\"Category\"")) assertTrue("FacetChip($name" in live, "the $name dropdown")
        assertTrue("val channelWidth = if (wide) 220.dp else 62.dp" in live, "the phone's channel column is the logo")
        assertTrue("GuideList(window, now, fonts, look, clock, playChannel)" in live, "and the guide can be a list")
    }

    @Test fun aBackBarNeverRepeatsTheHeadingUnderIt() {
        val app = read("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/watch/WatchApp.kt")
        assertTrue("showNavigation && tab in WATCH_MENU_PAGES -> ({ WatchBackHeader(\"\", fonts, look) })" in app, "Plugins and Watch settings: the back button alone")
        assertTrue("top is WatchRoute.Playlists -> if (top.id == null) \"\" else \"Watch playlists\"" in app, "the list of playlists has its own heading")
        assertFalse("\"Watch settings\" else tab.label" in app)
        assertTrue("OrbitPageHeading(\"Watch settings\"" in read("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/watch/WatchSettingsPage.kt"), "the page itself is named in its heading")
    }
}
