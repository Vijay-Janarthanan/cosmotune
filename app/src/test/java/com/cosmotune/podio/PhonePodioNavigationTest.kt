package com.cosmotune.podio

import com.cosmotune.design.AppMode
import com.cosmotune.settings.CosmoLookSettings
import com.cosmotune.settings.KeyValueStore
import com.cosmotune.ui.blocks.ModeNav
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class PhonePodioNavigationTest {
    private val settings = CosmoLookSettings(object : KeyValueStore {
        override fun getBoolean(key: String, default: Boolean) = default
        override fun putBoolean(key: String, value: Boolean) = Unit
    })

    @After fun reset() { ModeNav.podioOpenPlayer.value = false }

    @Test fun miniPlayerRequestsThePodioPlayerBeforeItAttaches() {
        for (id in listOf("podio:episode:sample", "podio:radio:sample")) {
            settings.setMode(AppMode.READ)
            settings.openPhonePlayer(id) { fail("Opened the music player for $id") }
            assertEquals(AppMode.PODIO, settings.mode.value)
            assertTrue(ModeNav.podioOpenPlayer.compareAndSet(true, false))
        }
    }

    @Test fun ordinaryMusicStillUsesTheMusicPlayer() {
        var opened = false
        settings.openPhonePlayer("track") { opened = true }
        assertTrue(opened)
        assertFalse(ModeNav.podioOpenPlayer.value)
    }
}
