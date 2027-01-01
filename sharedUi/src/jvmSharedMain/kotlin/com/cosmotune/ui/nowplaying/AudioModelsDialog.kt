package com.cosmotune.ui.nowplaying

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cosmotune.music.playback.smart.AudioModel
import com.cosmotune.ui.orbit.*
import com.cosmotune.ui.sheets.CosmoAlertDialog
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.*

@Composable
fun AudioModelsDialog(home: File, wifiConnected: (() -> Boolean)? = null,
                      bundled: (String) -> InputStream?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var wifiOnly by remember { mutableStateOf(true) }
    var task by remember { mutableStateOf<Job?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var packaged by remember { mutableStateOf(emptySet<AudioModel>()) }
    var installed by remember { mutableStateOf<Set<AudioModel>?>(null) }
    val models = if (wifiConnected != null) AudioModel.entries.toList() else listOf(AudioModel.BEATS)
    LaunchedEffect(home) {
        packaged = withContext(Dispatchers.IO) {
            models.filter { runCatching { bundled(it.asset)?.use { true } }.getOrNull() == true }.toSet()
        }
        installed = withContext(Dispatchers.IO) {
            models.filter { model -> runCatching { model.path(home) { bundled(model.asset) } }.isSuccess }.toSet()
        }
    }
    CosmoAlertDialog(onDismissRequest = onDismiss, overline = "Automix", title = "Audio models",
        message = "Ordinary playback and basic fades work offline. Choose which models to keep on this device for future analysis. Closing this window cancels a download.",
        dismissLabel = "Done", onDismiss = onDismiss, maxWidth = 520.dp) {
        val fonts = orbitFonts()
        val look = orbitLook()
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (wifiConnected != null && packaged.size < models.size) OrbitSheetButton(if (wifiOnly) "Wi-Fi only · On" else "Wi-Fi only · Off",
                { wifiOnly = !wifiOnly }, Modifier.fillMaxWidth(), enabled = task == null)
            models.forEach { model ->
                val kept = installed?.contains(model) == true
                Text("${model.label} · ${model.bytes} bytes", style = fonts.title, color = look.ink)
                val restoring = !kept && model in packaged
                val action = when {
                    kept -> "Remove from device"
                    restoring -> "Restore from this app"
                    else -> "Download and keep offline"
                }
                OrbitSheetButton(action, {
                    downloading = !kept && !restoring
                    task = scope.launch(start = CoroutineStart.LAZY) {
                        try {
                            status = when { kept -> "Removing…"; restoring -> "Restoring…"; else -> "Connecting…" }
                            withContext(Dispatchers.IO) {
                                if (kept) model.remove(home)
                                else if (restoring) model.restore(home) { bundled(model.asset) }
                                else model.download(home,
                                    allowed = { !wifiOnly || wifiConnected == null || wifiConnected() },
                                    progress = { status = "${model.label} · ${it * 100 / model.bytes}%" })
                            }
                            installed = if (kept) installed.orEmpty() - model else installed.orEmpty() + model
                            status = if (kept) "Removed" else "Verified and saved"
                        } catch (cancelled: CancellationException) {
                            status = "Download cancelled"
                            throw cancelled
                        } catch (failure: Exception) {
                            status = (failure as? IllegalStateException)?.message ?: "Download failed. Check the connection and available storage, then retry."
                        } finally { task = null; downloading = false }
                    }
                    task?.start()
                }, Modifier.fillMaxWidth(), enabled = installed != null && task == null)
            }
            if (status.isNotEmpty()) Text(status, style = fonts.body, color = look.dim)
            if (task != null && downloading) OrbitSheetButton("Cancel", { task?.cancel() }, Modifier.fillMaxWidth())
        }
    }
}
