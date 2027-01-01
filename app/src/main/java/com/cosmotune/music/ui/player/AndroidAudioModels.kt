package com.cosmotune.music.ui.player

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

@Composable
fun AndroidAudioModels(onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext
    com.cosmotune.ui.nowplaying.AudioModelsDialog(app.filesDir, wifiConnected = {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        val caps = manager?.let { service -> service.activeNetwork?.let { service.getNetworkCapabilities(it) } }
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }, bundled = { runCatching { app.assets.open(it) }.getOrNull() }, onDismiss = onDismiss)
}
