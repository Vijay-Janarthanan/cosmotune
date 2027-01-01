package com.cosmotune.ui.blocks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.launch

/** The visible mode owns these commands. Recomposition must never replay a previous Back or tab click. */
@Composable
fun ModeSearchNav.BindPage(canBack: Boolean, onBack: () -> Unit, onReselect: (String) -> Unit) {
    val currentBack by rememberUpdatedState(onBack)
    val currentReselect by rememberUpdatedState(onReselect)
    SideEffect { canGoBack.value = canBack }
    DisposableEffect(this) {
        onDispose {
            canGoBack.value = false
            open.value = false
        }
    }
    LaunchedEffect(this) {
        launch { back.collect { currentBack() } }
        reselects.collect { currentReselect(it) }
    }
}
