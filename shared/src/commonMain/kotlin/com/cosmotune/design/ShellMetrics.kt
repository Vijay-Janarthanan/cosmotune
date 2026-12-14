package com.cosmotune.design

import kotlin.math.max

/** The floating chrome's measurements (design formulas section 2), in dp. */
object ShellMetrics {
    const val SIDE_MARGIN_DP = 16f
    const val TAB_BAR_HEIGHT_DP = 64f
    const val CAPSULE_HEIGHT_DP = 64f
    const val CAPSULE_RADIUS_DP = 22f
    const val TAB_BAR_RADIUS_DP = 32f        // the tab bar is a full pill
    const val SHEET_INSET_DP = 8f            // bottom sheets and dialogs are detached: inset 8 dp, radius 36 on every corner
    const val SHEET_RADIUS_DP = 36f
    const val CAPSULE_GAP_DP = 10f
    const val MIN_BOTTOM_DP = 16f
    const val INSET_GAP_DP = 8f
    const val DESKTOP_BAR_HEIGHT_DP = 68f
    const val DESKTOP_BAR_MARGIN_DP = 14f
    /** The floating sidebar with the 10 dp it stands off the window's edge: the page starts here. */
    const val DESKTOP_SIDEBAR_DP = 242f
    const val DESKTOP_SIDE_PANEL_DP = 360f   // DesktopSidePanel.kt:120
    const val DESKTOP_COMPACT_DP = 980f      // DesktopFrame's compact threshold, DesktopApp.kt:4842

    /** How far the tab capsule floats above the bottom of the window: 16 dp, or 8 dp clear of a taller navigation bar. */
    fun bottomOffsetDp(navigationInsetDp: Float) = max(MIN_BOTTOM_DP, navigationInsetDp + INSET_GAP_DP)

    /** The height the phone's floating chrome takes from the bottom of the window. */
    fun phoneChromeHeightDp(navigationInsetDp: Float, withMiniPlayer: Boolean) =
        bottomOffsetDp(navigationInsetDp) + TAB_BAR_HEIGHT_DP + if (withMiniPlayer) CAPSULE_GAP_DP + CAPSULE_HEIGHT_DP else 0f

    /**
     * The height the phone's dock takes from the bottom of the window (the revamp: the mini player docked on top of the tab bar in
     * one surface, no gap between them). Never more than [phoneChromeHeightDp], so every page padded for the two floating capsules
     * still clears the dock.
     */
    fun dockHeightDp(navigationInsetDp: Float, withMiniPlayer: Boolean) =
        bottomOffsetDp(navigationInsetDp) + TAB_BAR_HEIGHT_DP + if (withMiniPlayer) CAPSULE_HEIGHT_DP else 0f

    /** `.d2-main { padding: 16px 28px 110px }` and the margin of `.dh-bento`: every desktop page starts this far from the sidebar. */
    const val DESKTOP_PAGE_MARGIN_DP = 28f

    /** The margin the phone's blocks keep themselves (`--margin`, `CosmoSpacing.margin`). */
    const val PHONE_PAGE_MARGIN_DP = 16f

    /**
     * How far in the box that holds a desktop page moves it at each side: a page of the phone's blocks ([pageKeepsPhoneMargin]) keeps
     * its 16 dp and needs the 12 that the desktop's margin has more; Home, the album and playlist page and the artist page keep the
     * desktop's 28 dp themselves and need none.
     */
    fun desktopPageInsetDp(pageKeepsPhoneMargin: Boolean): Float =
        if (pageKeepsPhoneMargin) DESKTOP_PAGE_MARGIN_DP - PHONE_PAGE_MARGIN_DP else 0f

    fun desktopBarFootprintDp() = DESKTOP_BAR_HEIGHT_DP + 2 * DESKTOP_BAR_MARGIN_DP

    /**
     * What the desktop page keeps under its scrolling content, as the content padding of its list (not as padding that shortens the
     * list: the content then scrolls behind the floating chrome, to the window's own bottom edge). A wide window floats the player
     * bar, but only while a song is selected: [songShown] false reserves nothing. A compact window floats the tab capsule always
     * and the mini player over it with a song.
     */
    fun desktopPageBottomDp(compact: Boolean, songShown: Boolean): Float = when {
        compact -> phoneChromeHeightDp(0f, withMiniPlayer = songShown)
        songShown -> desktopBarFootprintDp()
        else -> 0f
    }
}
