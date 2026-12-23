package com.cosmotune.ui.search

import androidx.compose.runtime.Composable

/**
 * While [hold], this window stays where it is when the keyboard opens: the caller makes room for the keyboard itself, from its insets
 * (the dock with an open search's field, the room's chat, Watch's search). Without it Android also pushes the whole window up, and the
 * box ends in the middle of the screen, over what is being read. Every other page keeps Android's push, which brings a box low on the
 * page into view. Nothing on the desktop.
 */
@Composable
expect fun HoldWindowForKeyboard(hold: Boolean = true)
