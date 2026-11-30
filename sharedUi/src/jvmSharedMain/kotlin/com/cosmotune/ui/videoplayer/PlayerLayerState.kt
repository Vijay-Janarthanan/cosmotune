package com.cosmotune.ui.videoplayer

/*
 * The one player layer's own pure state and keys (sharedUi names nothing of Video mode, so these are the layer's, not Video's
 * chrome rules): when the controls show and hide, and what a key does.
 */

/** How long the controls stay after the last input while playing, and how long they take to fade. */
const val CONTROLS_HIDE_MS = 3_000L
const val CONTROLS_FADE_MS = 150

/**
 * Whether the controls show: [shown], and [hiddenAt] (the caller's clock, ms) when they hide by themselves, or null. They are
 * always up while paused, while the seek bar is picked ([scrubbing]) and while a menu is open ([menuOpen]).
 */
data class LayerVisibility(
    val shown: Boolean = true,
    val hiddenAt: Long? = null,
    val playing: Boolean = false,
    val scrubbing: Boolean = false,
    val menuOpen: Boolean = false,
) {
    val pinned: Boolean get() = !playing || scrubbing || menuOpen
}

/** What happens to the controls: a touch [TAP], any other [INPUT], play and pause, a scrub, a menu, the clock, the mouse leaving. */
enum class LayerEvent { TAP, INPUT, PLAY, PAUSE, SCRUB_START, SCRUB_END, MENU_OPEN, MENU_CLOSE, TICK, LEAVE }

/** The board's hiding rules (pure): 3 s after the last input while playing; a tap toggles, paused too; leaving with the mouse hides while playing. */
object LayerVisibilityRules {
    fun next(state: LayerVisibility, event: LayerEvent, nowMs: Long): LayerVisibility = when (event) {
        // A tap hides them even while paused (the board: a tap shows or hides); only a pick on the bar or an open menu keeps them.
        LayerEvent.TAP -> if (state.shown && !state.scrubbing && !state.menuOpen) state.copy(shown = false, hiddenAt = null) else state.showFrom(nowMs)
        LayerEvent.INPUT -> state.showFrom(nowMs)
        LayerEvent.PLAY -> state.copy(playing = true).let { if (it.shown) it.copy(hiddenAt = it.deadline(nowMs)) else it.copy(hiddenAt = null) }
        LayerEvent.PAUSE -> state.copy(playing = false, shown = true, hiddenAt = null)
        LayerEvent.SCRUB_START -> state.copy(scrubbing = true, shown = true, hiddenAt = null)
        LayerEvent.SCRUB_END -> state.copy(scrubbing = false).showFrom(nowMs)
        LayerEvent.MENU_OPEN -> state.copy(menuOpen = true, shown = true, hiddenAt = null)
        LayerEvent.MENU_CLOSE -> state.copy(menuOpen = false).showFrom(nowMs)
        LayerEvent.TICK -> {
            val at = state.hiddenAt
            if (at != null && nowMs >= at && !state.pinned) state.copy(shown = false, hiddenAt = null) else state
        }
        LayerEvent.LEAVE -> if (state.pinned) state else state.copy(shown = false, hiddenAt = null)
    }

    private fun LayerVisibility.showFrom(nowMs: Long) = copy(shown = true, hiddenAt = deadline(nowMs))
    private fun LayerVisibility.deadline(nowMs: Long): Long? = if (pinned) null else nowMs + CONTROLS_HIDE_MS
}

/** What a key does to what plays. */
sealed interface LayerKey {
    data object TogglePlay : LayerKey
    data class SeekBy(val deltaMs: Long) : LayerKey
    data class SeekToFraction(val fraction: Float) : LayerKey
    data class Volume(val delta: Float) : LayerKey
    data object ToggleMute : LayerKey
    data object FullWindow : LayerKey
    data object Theatre : LayerKey
    data object Captions : LayerKey
    data object Next : LayerKey
    data object Previous : LayerKey
    data class Speed(val delta: Float) : LayerKey
    data object ExitFullWindow : LayerKey
    data object PictureInPicture : LayerKey
    data object NextChapter : LayerKey
    data object PreviousChapter : LayerKey
}

/**
 * The player's keys (YouTube's): Space or K play and pause; J and L 10 s; Left and Right 5 s (with Shift the chapters); Up and Down
 * the volume; M mute; F full screen; T theatre; C captions; Shift+N and Shift+P next and previous; `<` and `>` the speed; 0 to 9
 * the tenths; P picture in picture; Esc leaves full screen. A key held with Ctrl or Cmd is the app's (null). [key] is named as
 * [playerKeyName] names it.
 */
fun layerKey(key: String, shift: Boolean, ctrlOrCmd: Boolean): LayerKey? {
    if (ctrlOrCmd) return null
    return when (key) {
        "Space" -> LayerKey.TogglePlay
        "Left" -> if (shift) LayerKey.PreviousChapter else LayerKey.SeekBy(-5_000)
        "Right" -> if (shift) LayerKey.NextChapter else LayerKey.SeekBy(5_000)
        "Up" -> LayerKey.Volume(0.05f)
        "Down" -> LayerKey.Volume(-0.05f)
        "Escape" -> LayerKey.ExitFullWindow
        "Comma" -> if (shift) LayerKey.Speed(-0.25f) else null
        "Period" -> if (shift) LayerKey.Speed(0.25f) else null
        else -> {
            if (key.length != 1) return null
            val c = key[0]
            if (c in '0'..'9') return if (shift) null else LayerKey.SeekToFraction((c - '0') / 10f)
            when (c.uppercaseChar()) {
                'K' -> LayerKey.TogglePlay
                'J' -> LayerKey.SeekBy(-10_000)
                'L' -> LayerKey.SeekBy(10_000)
                'M' -> LayerKey.ToggleMute
                'F' -> LayerKey.FullWindow
                'T' -> LayerKey.Theatre
                'C' -> LayerKey.Captions
                'N' -> if (shift) LayerKey.Next else null
                'P' -> if (shift) LayerKey.Previous else LayerKey.PictureInPicture
                else -> null
            }
        }
    }
}
