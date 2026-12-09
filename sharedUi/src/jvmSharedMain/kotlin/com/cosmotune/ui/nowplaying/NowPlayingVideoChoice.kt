package com.cosmotune.ui.nowplaying

import androidx.compose.runtime.mutableStateOf
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * Whether the person turned Now Playing's video off (More > Video > Off), kept for the app's run rather than in the screen:
 * closing Now Playing takes the screen out of composition, and a saveable kept there came back as "on" when it was opened
 * again. Until a choice is made, the video follows reduced motion (off when animations are reduced).
 */
internal object NowPlayingVideoChoice {
    private val hidden = mutableStateOf<Boolean?>(null)

    fun state(reduced: Boolean): ReadWriteProperty<Any?, Boolean> = object : ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: KProperty<*>): Boolean = hidden.value ?: reduced
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) { hidden.value = value }
    }

    /** Back to following reduced motion (tests). */
    fun reset() { hidden.value = null }
}
