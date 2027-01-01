package com.cosmotune.music.playback.recovery

/** Called after a playlist edit has settled. Pause, buffering and teardown alone never invoke it. */
fun confirmedQueueRemoval(
    samePlayer: Boolean, count: Int, currentId: String?, replacingSource: Boolean, hadSnapshot: Boolean,
): Boolean = samePlayer && count == 0 && currentId == null && !replacingSource && hadSnapshot
