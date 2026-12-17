package com.cosmotune.music.ui.components

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cosmotune.music.playback.audio.usb.UsbBuffering
import com.cosmotune.music.playback.audio.usb.UsbDacControl
import com.cosmotune.music.playback.audio.usb.UsbVolume
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun UsbDacControls() {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(UsbManager::class.java) } ?: return
    val scope = rememberCoroutineScope()
    var deviceId by remember { mutableStateOf<Int?>(null) }
    var volume by remember { mutableStateOf<UsbVolume?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun readOrStep(direction: Int) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                val device = withContext(Dispatchers.IO) { UsbDacControl.device(manager) }
                if (device == null || (direction != 0 && device.deviceId != deviceId)) {
                    volume = null
                    message = "Connect a single USB DAC and try again."
                } else if (!manager.hasPermission(device) && (direction != 0 || !askForAccess(context, manager, device))) {
                    volume = null
                    message = "USB access was declined. Playback stays on Android."
                } else {
                    volume = withContext(Dispatchers.IO) { UsbDacControl.access(manager, device, direction) }
                    deviceId = device.deviceId
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                volume = null
                message = "Hardware volume unavailable. Use the system volume controls."
            } finally {
                busy = false
            }
        }
    }

    val bufferMs by UsbBuffering.targetMs.collectAsStateWithLifecycle()
    val label = when (bufferMs) {
        100 -> "Short · 100 ms"
        500 -> "Long · 500 ms"
        else -> "Automatic"
    }
    TextButton(onClick = {
        UsbBuffering.targetMs.value = when (bufferMs) {
            0 -> 100
            100 -> 500
            else -> 0
        }
    }) { Text("USB buffer · $label") }
    if (bufferMs != 0) {
        Text(
            "Applies when Android next opens the audio output, for this session. Use Long if you hear dropouts.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    val state = volume
    if (state == null) {
        TextButton(onClick = { readOrStep(0) }, enabled = !busy) {
            Text(if (busy) "Checking USB DAC…" else "Check DAC volume")
        }
    } else {
        Text("DAC volume · %.2f dB".format(Locale.ROOT, state.current / 256.0), style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { readOrStep(-1) }, enabled = !busy && state.next(-1) != state.current) { Text("Lower") }
            TextButton(onClick = { readOrStep(1) }, enabled = !busy && state.next(1) != state.current) { Text("Raise") }
        }
    }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

private suspend fun askForAccess(context: Context, manager: UsbManager, device: UsbDevice): Boolean {
    val action = "${context.packageName}.DAC_ACCESS.${UUID.randomUUID()}"
    val callback = PendingIntent.getBroadcast(
        context, 0, Intent(action).setPackage(context.packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
    )
    val response = CompletableDeferred<Unit>()
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == action) response.complete(Unit)
        }
    }
    ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
    return try {
        manager.requestPermission(device, callback)
        withTimeoutOrNull(60_000) { response.await() } != null && manager.hasPermission(device)
    } finally {
        context.unregisterReceiver(receiver)
        callback.cancel()
    }
}
