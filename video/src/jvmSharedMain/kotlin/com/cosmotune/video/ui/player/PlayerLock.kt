package com.cosmotune.video.ui.player

import com.cosmotune.video.player.ChapterSkip
import com.cosmotune.video.player.PlaybackUiState
import com.cosmotune.video.player.VideoPlayback

/** Seeks to the next chapter (or the start of this one, or the one before, going back); false when there is none to go to. */
internal fun skipChapter(playback: VideoPlayback, state: PlaybackUiState, forward: Boolean): Boolean {
    val chapters = state.details?.chapters.orEmpty()
    val at = playback.positionMs()
    val target = (if (forward) ChapterSkip.next(chapters, at) else ChapterSkip.previous(chapters, at)) ?: return false
    playback.seekTo(target)
    return true
}
