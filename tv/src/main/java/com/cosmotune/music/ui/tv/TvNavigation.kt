package com.cosmotune.music.ui.tv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The view model owns the page stack. Only keep the remote's return anchors here. */
internal class TvNavigation<F> {
    var destination by mutableStateOf(TvDestination.HOME)
        private set
    var searchRequest by mutableIntStateOf(0)
        private set
    private val openers = mutableListOf<F?>()
    private var revision = 0L

    /** Use for delayed focus and incoming Play next links, even when a tab is reselected. */
    fun current(): () -> Boolean {
        val requested = revision
        return { revision == requested }
    }

    fun changed() { revision++ }

    fun select(next: TvDestination, clearDetails: () -> Unit) {
        changed()
        openers.clear()
        clearDetails()
        destination = next
        if (next == TvDestination.SEARCH) searchRequest++
    }

    fun pushed(from: F?) {
        changed()
        openers.add(from)
    }

    fun popped(): F? {
        changed()
        return openers.removeLastOrNull()
    }
}
