package com.cosmotune.podio

import com.cosmotune.design.AppMode
import com.cosmotune.design.AppModes
import com.cosmotune.settings.CosmoLookSettings
import com.cosmotune.ui.blocks.ModeNav

/** The page can attach to the media controller after the mode changes. Request the player first. */
internal fun CosmoLookSettings.openPodioPlayer() {
    ModeNav.podioOpenPlayer.value = true
    setMode(AppMode.PODIO)
}

/** Expanding the shared audio controls must keep the current queue and playhead. */
internal fun CosmoLookSettings.openPhonePlayer(mediaId: String?, openMusic: () -> Unit) {
    if (mediaId?.startsWith("podio:") == true && AppModes.available(AppMode.PODIO)) openPodioPlayer()
    else openMusic()
}
