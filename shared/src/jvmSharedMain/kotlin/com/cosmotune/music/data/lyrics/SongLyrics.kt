package com.cosmotune.music.data.lyrics

/**
 * The lyric lines a player keeps for the notification, lock screen and widget, held with the song they are for, so a lookup
 * that finishes after the song has changed can never put one song's line under another.
 */
class SongLyrics {
    @Volatile private var held: Pair<String, List<LyricLine>?>? = null

    fun set(videoId: String, lines: List<LyricLine>?) { held = videoId to lines }

    /** The lines kept for [videoId], or null when what is kept belongs to another song (or nothing is). */
    fun forSong(videoId: String): List<LyricLine>? = held?.takeIf { it.first == videoId }?.second

    fun clear() { held = null }
}
