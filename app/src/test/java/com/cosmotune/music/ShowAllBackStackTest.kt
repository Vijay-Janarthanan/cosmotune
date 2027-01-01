package com.cosmotune.music

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * BC-34's shelf half, recorded rather than ported: upstream's eight "show all" back-stack commits (`7b5bff54` to `a2f13dd1`) were
 * reverted as a whole by `9fdde092`, so its final behaviour is the one this fork already has. This pins that behaviour on both
 * looks (they share these lines): opening another page from a "Show all" grid closes the grid (the bug `22fcaf8b` chased cannot
 * happen), Back closes an open grid before it leaves the page, and the grid is not kept under the page it opened.
 */
class ShowAllBackStackTest {
    private val activity = File(
        generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile },
        "app/src/main/java/com/cosmotune/music/MainActivity.kt",
    ).readText().replace("\r\n", "\n")

    @Test fun anotherPageClosesTheGridAndBackClosesItFirst() {
        assertTrue("a new page starts without a grid", "LaunchedEffect(detail?.browseId) { detailActiveShelf = null }" in activity)
        assertTrue("Back closes the grid before the page",
            phoneMusicRoute(detail = true, shelf = true) == PhoneMusicRoute.SHELF &&
                "PhoneMusicRoute.SHELF -> detailActiveShelf = null" in activity &&
                "selectedTab != TAB_HOME, onBack = popPage" in activity)
        assertTrue("both looks get the same state", "activeShelf = detailActiveShelf," in activity && "onActiveShelfChange = { detailActiveShelf = it }," in activity)
    }

    @Test fun searchLinksAndTabTapsLeaveTheArtistAndItsOverlaysBeforeShowingResults() {
        val reset = activity.substringAfter("fun leaveMusicPages(").substringBefore("fun openSearch(")
        for (step in listOf("viewModel.clearDetail()", "viewModel.closeMoodGenre()", "settingsSubScreen = null",
            "showSpotify = false", "showDiscord = false", "showHistory = false", "libraryShowAll = null", "pendingBrowseLookup?.cancel()")) {
            assertTrue("search must leave $step", step in reset)
        }
        val search = activity.substringAfter("fun openSearch(").substringBefore("LaunchedEffect(incomingJamInvite)")
        assertTrue("artist yields before Search", "leaveMusicPages()\n        selectedTab = TAB_SEARCH" in search)
        val link = activity.substringAfter("LaunchedEffect(linkRequest, controller)").substringBefore("val session = controller")
        assertTrue("search links work without waiting for playback", "openSearch(request.query)" in link)
        val tabs = activity.substringAfter("val onTabSelected:").substringBefore("val musicRail")
        assertTrue("phone and tablet use the same route", "openSearch()" in tabs)
    }
}
