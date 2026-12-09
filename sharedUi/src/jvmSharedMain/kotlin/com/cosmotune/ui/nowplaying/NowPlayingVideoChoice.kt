package com.cosmotune.ui.nowplaying

import androidx.compose.runtime.mutableStateOf
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * Whether the person turned Now Playing's video off (More > Video > Off), kept outside the screen: closing Now Playing takes the
 * screen out of composition, and a saveable kept there came back as "on" when it was opened again. The choice made in this run
 * comes first, then the one kept in the look settings from an earlier run ([kept], written through [keep]); until either
 * exists, the video follows reduced motion (off when animations are reduced).
 */
internal object NowPlayingVideoChoice {
    private val hidden = mutableStateOf<Boolean?>(null)

    fun state(reduced: Boolean, kept: Boolean? = null, keep: (Boolean) -> Unit = {}): ReadWriteProperty<Any?, Boolean> =
        object : ReadWriteProperty<Any?, Boolean> {
            override fun getValue(thisRef: Any?, property: KProperty<*>): Boolean = hidden.value ?: kept ?: reduced
            override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) { hidden.value = value; keep(value) }
        }

    /** Back to following reduced motion (tests). */
    fun reset() { hidden.value = null }
}
