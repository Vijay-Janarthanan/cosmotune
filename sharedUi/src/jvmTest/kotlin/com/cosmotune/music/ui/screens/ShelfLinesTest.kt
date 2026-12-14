package com.cosmotune.music.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals

class ShelfLinesTest {
    @Test fun aLineInCapitalsReadsAsASentence() {
        assertEquals("Music for a rainy day", sentenceCase("MUSIC FOR A RAINY DAY"))
        assertEquals("Music for a rainy day", sentenceCase("Music for a rainy day"))
        // Names and scripts without capitals are left as they are.
        assertEquals("AR RAHMAN", sentenceCase("AR RAHMAN"))
        assertEquals("இன்றைய சிறந்த பாடல்கள்", sentenceCase("இன்றைய சிறந்த பாடல்கள்"))
    }
}
