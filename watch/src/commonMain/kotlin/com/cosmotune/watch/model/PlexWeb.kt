package com.cosmotune.watch.model

import com.cosmotune.watch.plugin.BuiltInPlugins

/** Only Plex's own free catalogue can supply an in-app web player. Other add-on links remain external. */
object PlexWeb {
    private const val SITE = "https://watch.plex.tv"
    private const val SLUG = "[a-zA-Z0-9_-]{1,200}"
    private val title = Regex("/(movie|show)/$SLUG")
    private val channel = Regex("/live-tv/channel/$SLUG")
    private val player = Regex("/watch/(movie/$SLUG|show/$SLUG(/season/[0-9]{1,5}/episode/[1-9][0-9]{0,5})?)")
    private val source = StreamSource(BuiltInPlugins.PLEX, "Plex", "PLEX")

    fun isPlayer(url: String): Boolean {
        if (!url.startsWith(SITE)) return false
        val path = url.removePrefix(SITE)
        return player.matches(path) || channel.matches(path)
    }

    fun offer(page: String, episode: PlayTarget.EpisodeOf? = null): Stream? {
        if (!page.startsWith(SITE)) return null
        val path = page.removePrefix(SITE)
        val live = channel.matches(path)
        val url = when {
            live && episode == null -> page
            !title.matches(path) -> return null
            episode == null -> "$SITE/watch$path"
            path.startsWith("/show/") -> "$SITE/watch$path/season/${episode.season}/episode/${episode.episode}"
            else -> return null
        }
        if (!isPlayer(url)) return null
        return Stream(source, if (live) "Plex Live TV" else "Plex Free", "In-app player · Free with ads", url,
            StreamProtocol.PLEX_WEB, hasAds = true, isLive = live)
    }

    fun accepts(stream: Stream): Boolean = stream.protocol == StreamProtocol.PLEX_WEB &&
        stream.source.pluginId == BuiltInPlugins.PLEX && stream.headers.isEmpty() && isPlayer(stream.url)
}
