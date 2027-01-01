package com.cosmotune.music.playback.smart

import com.cosmotune.settings.Extras
import com.cosmotune.settings.SongPlaybackMemory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A local, one-join edit. It never edits the queue, the files, or the global Automix preferences. */
object TransitionAudition {
    data class Join(val from: String, val to: String) {
        val valid get() = from != to && SongPlaybackMemory.isMusic(from) && SongPlaybackMemory.isMusic(to)
    }
    enum class Choice(val label: String, val fadeMs: Long) {
        EARLIER("Earlier · 6 s", 6_000), STANDARD("Standard · 4 s", 4_000),
        LATER("Later · 2 s", 2_000), CUT("No blend", 0)
    }
    data class Edit(val join: Join, val choice: Choice) {
        fun plan(positionMs: Long, durationMs: Long): TransitionPlan {
            val fade = choice.fadeMs
            if (fade == 0L || fade > durationMs / 3) return TransitionPlan()
            return TransitionPlan(shouldStart = positionMs >= durationMs - fade, markerVisible = true,
                transitionStart = (durationMs - fade) / 1000.0, transitionEnd = durationMs / 1000.0,
                fadeSeconds = fade / 1000.0)
        }
        fun incomingGain(elapsedMs: Long): Float {
            if (elapsedMs < LEAD_MS) return 0f
            if (choice.fadeMs == 0L) return 1f
            return sin((elapsedMs - LEAD_MS).coerceAtMost(choice.fadeMs) * PI / (2 * choice.fadeMs)).toFloat()
        }
        fun outgoingGain(elapsedMs: Long): Float {
            if (elapsedMs < LEAD_MS) return 1f
            if (choice.fadeMs == 0L) return 0f
            return cos((elapsedMs - LEAD_MS).coerceAtMost(choice.fadeMs) * PI / (2 * choice.fadeMs)).toFloat()
        }
    }
    const val LEAD_MS = 1_500L
    interface Host {
        fun canPrepare(join: Join): Boolean
        suspend fun preview(edit: Edit): Boolean
        fun edited(join: Join) {}
    }

    @Volatile var host: Host? = null
    private val chosen = MutableStateFlow<Edit?>(null)
    val selection = chosen.asStateFlow()
    fun choose(join: Join, choice: Choice?) {
        if (!join.valid || Extras.settings.pureAudio.value) return
        chosen.value = choice?.let { Edit(join, it) }
        host?.edited(join)
    }
    fun forPair(from: String?, to: String?) = chosen.value?.takeIf { it.join.from == from && it.join.to == to }
    fun movedTo(from: String?, to: String?) {
        val edit = chosen.value ?: return
        if (from != edit.join.from || to != edit.join.to) chosen.compareAndSet(edit, null)
    }
}
