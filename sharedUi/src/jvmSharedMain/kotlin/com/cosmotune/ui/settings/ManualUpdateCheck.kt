package com.cosmotune.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Share one state machine across the native About rows. Installation remains a separate user choice. */
@Composable
fun ManualUpdateCheck(checkRelease: suspend () -> String?, row: @Composable (String, () -> Unit) -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Look for a newer version of Cosmotune") }
    row(message) {
        if (!busy) {
            busy = true
            message = "Checking for updates…"
            scope.launch {
                try {
                    val available = checkRelease()
                    message = if (available != null) "Cosmotune $available is available" else "You're up to date"
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    message = "Couldn't check for updates. Try again."
                } finally {
                    busy = false
                }
            }
        }
    }
}
