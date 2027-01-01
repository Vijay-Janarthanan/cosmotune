package com.cosmotune.video.ui

import com.cosmotune.ui.settings.SettingsIndex
import com.cosmotune.video.ui.settings.videoSetting
import kotlin.test.Test
import kotlin.test.assertEquals

class VideoSettingsIndexTest {
    @Test fun translatedTargetsKeepTheirVisibleControlAndSynonyms() {
        val entries = listOf(videoSetting("Hide Shorts", "hide shorts disable short videos remove reels"),
            videoSetting("Text background", "caption background captions subtitles cc contrast"),
            videoSetting("Background play", "background audio"))
        assertEquals("VIDEO|Hide Shorts", SettingsIndex.search(entries, "hide shorts").single().id)
        assertEquals("Hide Shorts", SettingsIndex.search(entries, "disable reels").single().title)
        assertEquals("Text background", SettingsIndex.search(entries, "caption background").single().title)
        assertEquals("Text background", SettingsIndex.search(entries, "cc contrast").single().title)
    }
}
