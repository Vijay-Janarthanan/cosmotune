package com.cosmotune.ui.search

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cosmotune.design.AppMode
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitSearchPill
import com.cosmotune.ui.theme.LocalCosmoShell

/**
 * An open search's field, held for the dock to draw: on a phone the field stands at the foot of the window, where a thumb reaches, in
 * the place of the tabs. The page ([CosmoSearchPage]) keeps it up to date; the dock draws it ([DockSearchField]).
 */
@Stable
class DockField internal constructor(internal val focus: CosmoSearchFocus) {
    internal var query by mutableStateOf("")
    internal var placeholder by mutableStateOf("")
    internal var onQueryChange: (String) -> Unit = {}
    internal var onSubmit: () -> Unit = {}
    internal var trailing by mutableStateOf<(@Composable RowScope.() -> Unit)?>(null)
}

/** Hands this page's field to the dock of [mode] while one with tabs is on screen. Returns whether the dock has it. */
@Composable
internal fun rememberFieldInDock(
    mode: AppMode?, wanted: Boolean, focus: CosmoSearchFocus, query: String, onQueryChange: (String) -> Unit, onSubmit: () -> Unit,
    placeholder: String, trailing: (@Composable RowScope.() -> Unit)?,
): Boolean {
    val shell = LocalCosmoShell.current
    val inDock = wanted && mode != null && shell != null && shell.dockTabs
    if (!inDock) return false
    val field = remember(focus) { DockField(focus) }
    val change by rememberUpdatedState(onQueryChange)
    val submit by rememberUpdatedState(onSubmit)
    androidx.compose.runtime.SideEffect {
        field.query = query
        field.placeholder = placeholder
        field.trailing = trailing
    }
    DisposableEffect(field, mode) {
        field.onQueryChange = { change(it) }
        field.onSubmit = { submit() }
        shell!!.dockFields[mode!!] = field
        onDispose { if (shell.dockFields[mode] === field) shell.dockFields.remove(mode) }
    }
    return true
}

/**
 * The words in a field whose owner answers a moment later: what is typed shows at once, and an answer that only repeats something
 * typed before never puts it back over newer words (a fast typist lost letters that way), nor does one that is heard twice: the
 * effect that brings the answers can run again with the same one.
 */
internal class EchoText(first: String) {
    var text by mutableStateOf(first)
        private set
    private val sent = ArrayDeque<String>()
    private var heard = first

    fun type(value: String) {
        text = value
        sent.addLast(value)
        if (sent.size > 64) sent.removeFirst()
    }

    fun answer(value: String) {
        if (value == heard) return
        heard = value
        val at = sent.indexOf(value)
        if (at >= 0) repeat(at + 1) { sent.removeFirst() } else { sent.clear(); text = value }
    }
}

/** [field] as the dock's wide pill, [height] tall. */
@Composable
internal fun DockSearchField(field: DockField, fonts: OrbitFonts, look: OrbitLook, height: Dp, modifier: Modifier = Modifier) {
    val keyboard = LocalSoftwareKeyboardController.current
    val words = remember(field) { EchoText(field.query) }
    LaunchedEffect(field, field.query) { words.answer(field.query) }
    LaunchedEffect(field, field.focus.requests) {
        if (field.focus.take()) {
            runCatching { field.focus.requester.requestFocus() }
            keyboard?.show()
        }
    }
    OrbitSearchPill(
        query = words.text, onQueryChange = { words.type(it); field.onQueryChange(it) }, onSubmit = { field.onSubmit() }, placeholder = field.placeholder,
        fonts = fonts, look = look, focusRequester = field.focus.requester, height = height, trailing = field.trailing,
        modifier = modifier.testTag("search:field"),
    )
}

/** How far the keyboard stands over what the dock already keeps clear at the foot of the window (0 while it is down). */
@Composable
internal fun keyboardLift(): Dp {
    val density = LocalDensity.current
    val over = WindowInsets.ime.getBottom(density) - WindowInsets.navigationBars.getBottom(density)
    return with(density) { over.coerceAtLeast(0).toDp() }.let { if (it > 0.dp) it else 0.dp }
}
