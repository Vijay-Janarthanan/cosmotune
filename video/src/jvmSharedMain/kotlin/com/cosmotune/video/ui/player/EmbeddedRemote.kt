package com.cosmotune.video.ui.player

import androidx.compose.ui.input.key.Key

/** Only while the picture has focus. Let up/down reach adjacent controls and Back leave the page. */
internal fun embeddedRemoteKey(key: Key, firstPress: Boolean, send: (String) -> Unit): Boolean {
    val command = when (key) {
        Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.MediaPlayPause -> "toggle"
        Key.MediaPlay -> "play"
        Key.MediaPause -> "pause"
        Key.DirectionLeft, Key.MediaRewind -> "back"
        Key.DirectionRight, Key.MediaFastForward -> "forward"
        else -> return false
    }
    // Consume both halves of the key pair and auto-repeats, but send exactly one action.
    if (firstPress) send(command)
    return true
}
