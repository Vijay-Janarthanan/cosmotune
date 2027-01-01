package com.cosmotune.music

/** The page the user sees. The title, system Back and toolbar Back must all refer to this page. */
internal enum class PhoneMusicRoute(val pageKey: String? = null) {
    SPOTIFY("spotify"), DISCORD("discord"), ACCOUNT("account_scrobbling"), SOURCES("sources"),
    TOGETHER("listen_together"), EQUALIZER("equalizer"), SETTINGS("settings"), REPLAY("replay"),
    HISTORY("history"), GRID("library_show_all"), SHELF, DETAIL, MOOD, TAB,
}

internal fun phoneMusicRoute(
    spotify: Boolean = false,
    discord: Boolean = false,
    overlay: String? = null,
    account: Boolean = false,
    sources: Boolean = false,
    together: Boolean = false,
    equalizer: Boolean = false,
    settings: Boolean = false,
    replay: Boolean = false,
    history: Boolean = false,
    grid: Boolean = false,
    detail: Boolean = false,
    shelf: Boolean = false,
    mood: Boolean = false,
): PhoneMusicRoute = when {
    spotify -> PhoneMusicRoute.SPOTIFY
    discord -> PhoneMusicRoute.DISCORD
    overlay == "account_scrobbling" || account -> PhoneMusicRoute.ACCOUNT
    overlay == "sources" || sources -> PhoneMusicRoute.SOURCES
    overlay == "listen_together" || together -> PhoneMusicRoute.TOGETHER
    overlay == "equalizer" || equalizer -> PhoneMusicRoute.EQUALIZER
    // Replay may be a child of Settings or a standalone page that Settings covers.
    overlay == "replay" -> PhoneMusicRoute.REPLAY
    settings -> PhoneMusicRoute.SETTINGS
    replay -> PhoneMusicRoute.REPLAY
    detail && shelf -> PhoneMusicRoute.SHELF
    detail -> PhoneMusicRoute.DETAIL
    history -> PhoneMusicRoute.HISTORY
    grid -> PhoneMusicRoute.GRID
    mood -> PhoneMusicRoute.MOOD
    else -> PhoneMusicRoute.TAB
}
