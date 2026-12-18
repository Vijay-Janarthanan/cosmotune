package com.cosmotune.music.ui.tv

import com.cosmotune.ui.watch.WatchTab
import org.junit.Assert.assertEquals
import org.junit.Test

class TvWatchTabsTest {
    @Test
    fun browseCombinesFilmsAndSeriesInOneRemoteRow() {
        assertEquals(listOf("Home", "Browse", "Live TV", "My list"), tvWatchTabs.map(::tvWatchTabLabel))
        assertEquals(WatchTab.FILMS, tvWatchSelectedTab(WatchTab.SERIES))
    }

    @Test
    fun everyRouteHasATargetForBackFocus() {
        val targets = tvWatchTabs + listOf(WatchTab.SEARCH, WatchTab.DOWNLOADS, WatchTab.SETTINGS)
        assertEquals(targets.toSet(), WatchTab.entries.map(::tvWatchSelectedTab).toSet())
        assertEquals(WatchTab.SETTINGS, tvWatchSelectedTab(WatchTab.PLUGINS))
        assertEquals("Search films & TV", tvWatchTabLabel(WatchTab.SEARCH))
    }
}
