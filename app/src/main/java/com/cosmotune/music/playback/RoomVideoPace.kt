package com.cosmotune.music.playback

import com.cosmotune.video.player.VideoPlayerEngine

/**
 * Drive the engine directly for temporary corrections. Calling VideoPlayback.setSpeed
 * would persist a correction as the listener's preferred speed for this video.
 */
internal class RoomVideoPace {
    private val pace = PartyFollow.Pace()
    private var owner: VideoPlayerEngine? = null

    fun ownPace(speed: Float): Boolean = pace.ownPace(speed)

    fun reset() {
        val engine = owner ?: return
        owner = null
        pace.reset(engine.snapshot.value.speed)?.let(engine::setSpeed)
    }

    fun follow(engine: VideoPlayerEngine, driftMs: Long, nowMs: Long) {
        if (owner !== engine) reset()
        owner = engine
        pace.update(engine.snapshot.value.speed, driftMs, nowMs)?.let(engine::setSpeed)
    }
}
