package com.cosmotune.music.data.watchnext

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A card on the TV home screen's "Play next" row was opened: the Watch key to resume waits here until the app has opened Watch's
 * player on it (the TV app reads it).
 */
internal object TvWatchResume {
    val pending = MutableStateFlow<String?>(null)

    /** True when [intent] is such a card's link (and is now pending). */
    fun consume(intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_VIEW || intent.getBooleanExtra(CONSUMED, false)) return false
        val key = WatchNextPlan.resumeKey(intent.dataString) ?: return false
        intent.putExtra(CONSUMED, true)
        pending.value = key
        return true
    }

    private const val CONSUMED = "cosmotune.watchNextConsumed"
}
