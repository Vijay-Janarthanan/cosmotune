package com.cosmotune.watch

import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.Subtitle

/**
 * The subtitle a media server asks for by default (Jellyfin's `DefaultSubtitleStreamIndex`, which follows the signed-in user's own
 * language setting): the side-loaded file it names, else the track inside the video in the language it names.
 */
object ServerDefaultSubtitle {
    /** The one of [subtitles] to show when [stream] opens, or null when the server named none (or it is not among them). */
    fun pick(stream: Stream?, subtitles: List<Subtitle>): Subtitle? {
        stream ?: return null
        stream.defaultSubtitleId?.let { id -> subtitles.firstOrNull { it.id == id }?.let { return it } }
        val language = stream.defaultSubtitleLanguage ?: return null
        val inside = subtitles.filter { it.trackId != null && LanguageCodes.same(it.language, language) }
        return inside.firstOrNull { !it.hearingImpaired } ?: inside.firstOrNull()
    }
}
