package com.cosmotune.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The music round's four features are wired on both platforms, read from the source: "Remove these lyrics" in the lyrics menu (the
 * phone's drawer and the desktop's song menu), the Radio builder in Music's Radio section, the scroll-long-titles switch, Home's
 * three mixes from the listener's own plays, and the synced lyric line in the desktop's mini player.
 */
class MusicBuilderWiringContractTest {
    private val sheet = SourceContract.code(SourceContract.read("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/music/ui/player/LyricsProviderSheet.kt"))
    private val nowPlaying = SourceContract.code(SourceContract.read("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/nowplaying/CosmoNowPlaying.kt"))
    private val desktopApp = SourceContract.code(SourceContract.read("desktopApp/src/main/kotlin/com/cosmotune/music/desktop/DesktopApp.kt"))
    private val desktopMenu = SourceContract.code(SourceContract.read("desktopApp/src/main/kotlin/com/cosmotune/music/desktop/DesktopSongMenuUi.kt"))
    private val phone = SourceContract.code(SourceContract.read("app/src/main/java/com/cosmotune/music/MainActivity.kt"))

    @Test fun removeTheseLyricsIsInThePhoneDrawerAndTheDesktopMenuWithUndo() {
        assertTrue("\"Remove these lyrics\"" in sheet, "the drawer's row")
        assertFalse("\"Remove your lyrics\"" in sheet, "the old own-lyrics row is replaced, not repeated")
        assertTrue("LyricsBlocks.removeShown(" in nowPlaying && "undo?.show(" in nowPlaying, "the phone removes and offers Undo")
        assertTrue("\"Remove these lyrics\"" in desktopMenu && "onRemoveLyrics" in desktopApp && "LyricsBlocks.removeShown(" in desktopApp, "the desktop menu")
        assertTrue("LyricsBlocks.version" in phone && "LyricsBlocks.version" in desktopApp, "both look the song up again after a removal")
    }

    @Test fun theRadioBuilderIsOneTapFromRadioOnBothPlatforms() {
        val radio = SourceContract.code(SourceContract.read("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/browse/MusicRadio.kt"))
        assertTrue("\"Make a radio\"" in radio && "onMake" in radio, "the entry in Radio's section")
        assertTrue("MakeRadioPage(" in phone && "MakeRadioPage(" in desktopApp)
        assertTrue("SavedRadios.configure(" in SourceContract.read("app/src/main/java/com/cosmotune/music/CosmotuneApplication.kt"))
        assertTrue("SavedRadios.configure(" in SourceContract.read("desktopApp/src/main/kotlin/com/cosmotune/music/desktop/Main.kt"))
    }

    @Test fun scrollingTitlesHaveASwitchInLookAndColours() {
        assertTrue("ScrollTitlesRow()" in SourceContract.code(SourceContract.read("app/src/main/java/com/cosmotune/ui/CosmoLookSettingsRows.kt")))
        assertTrue("ScrollTitlesRow()" in SourceContract.code(SourceContract.read("desktopApp/src/main/kotlin/com/cosmotune/desktop/CosmoLookDesktopToggles.kt")))
        val marquee = SourceContract.functionBody(SourceContract.read("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/music/ui/player/PlayerControls.kt"), "MarqueeText")
        assertTrue("scrollTitles" in marquee && "!enabled || !scrollTitles" in marquee, "off, a title keeps to one line with an ellipsis")
    }

    @Test fun homeMixesComeFromTheListenersOwnPlaysOnBothPlatforms() {
        assertTrue("HomeMixes.shelves(" in SourceContract.code(SourceContract.read("shared/src/jvmSharedMain/kotlin/com/cosmotune/music/data/recommendations/DiscoveryFeed.kt")))
        assertTrue("HomeMixTallies.install()" in SourceContract.read("app/src/main/java/com/cosmotune/music/CosmotuneApplication.kt"))
        assertTrue("HomeMixes.tallies" in SourceContract.read("desktopApp/src/main/kotlin/com/cosmotune/music/desktop/Main.kt"))
        assertTrue("onPlayShelf" in phone && "onPlayShelf" in desktopApp, "Quick Play's one tap plays its songs as the queue")
    }

    @Test fun theDesktopMiniPlayerShowsTheLineBeingSung() {
        val mini = SourceContract.code(SourceContract.read("desktopApp/src/main/kotlin/com/cosmotune/music/desktop/DesktopMiniPlayer.kt"))
        assertTrue("lyricLine = sung" in mini && "DesktopFloatingLyrics.linesAt(" in mini)
        assertTrue("lyricLine" in SourceContract.code(SourceContract.read("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/player/MiniPlayerPanel.kt")))
    }
}
