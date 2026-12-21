package com.cosmotune.music.playback

/** Main-thread guard for delayed recovery. A queue can return to the same recording and URI. */
internal class PlaybackRecovery {
    private var generation = 0L

    fun invalidate() {
        generation++
    }

    fun <P : Any, I : Any> begin(player: P, item: I): (P?, I?) -> Boolean {
        val attempt = ++generation
        return { active, current -> attempt == generation && active === player && current == item }
    }
}
