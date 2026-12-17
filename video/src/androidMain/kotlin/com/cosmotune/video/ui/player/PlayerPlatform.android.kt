package com.cosmotune.video.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.cosmotune.ui.fullscreen.rememberAndroidPlayerDevice
import com.cosmotune.video.player.VideoPlayback

@Composable
actual fun rememberPlayerPlatform(playback: VideoPlayback): PlayerPlatformControls {
    val device = rememberAndroidPlayerDevice(restorePrevious = false)
    return remember(device) {
        object : PlayerPlatformControls {
            override val brightnessSupported: Boolean get() = device.brightness != null
            override val swipeControls: Boolean get() = true
            override fun brightness(): Float = device.brightness?.get?.invoke() ?: 0.5f
            override fun setBrightness(value: Float) { device.brightness?.set?.invoke(value) }
            override fun volume(): Float = device.volume?.get?.invoke() ?: 1f
            override fun setVolume(value: Float) { device.volume?.set?.invoke(value) }
        }
    }
}
