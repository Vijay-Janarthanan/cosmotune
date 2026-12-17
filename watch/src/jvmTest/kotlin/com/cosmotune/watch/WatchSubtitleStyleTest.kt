package com.cosmotune.watch

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class WatchSubtitleStyleTest {
    @Test fun oldPreferencesWithoutAStyleReadTheDefault() {
        val read = Json { ignoreUnknownKeys = true }.decodeFromString(WatchPreferences.serializer(), """{"density":"COMPACT"}""")
        assertEquals(WatchSubtitleStyle(), read.subtitles)
        assertEquals(WatchDensity.COMPACT, read.density)
    }

    @Test fun numbersOutsideTheirRangeAreBroughtIn() {
        val style = WatchSubtitleStyle(sizePercent = 900, backgroundPercent = -5, liftPercent = 190).coerced()
        assertEquals(200, style.sizePercent)
        assertEquals(20, style.backgroundPercent)
        assertEquals(85, style.liftPercent)
    }

    @Test fun textGrowsWithThePictureWithinLimits() {
        val style = WatchSubtitleStyle()
        assertEquals(14f, style.textSize(200f))
        assertEquals(34f, style.textSize(2000f))
        assertEquals(51f, WatchSubtitleStyle(sizePercent = 150).textSize(1000f), 0.01f)
    }

    @Test fun stepsMoveOneAtATimeAndStopAtTheEnds() {
        assertEquals(125, WatchSubtitleStyle.next(WatchSubtitleStyle.SIZES, 100, 1))
        assertEquals(200, WatchSubtitleStyle.next(WatchSubtitleStyle.SIZES, 200, 1))
        assertEquals(75, WatchSubtitleStyle.next(WatchSubtitleStyle.SIZES, 80, -1))
    }

    @Test fun draggingUpRaisesTheLineAndStaysInsideThePicture() {
        assertEquals(28f, WatchSubtitleStyle.draggedLift(8f, -100f, 500f), 0.001f)
        assertEquals(3f, WatchSubtitleStyle.draggedLift(8f, 25f, 500f), 0.001f)
        assertEquals(0f, WatchSubtitleStyle.draggedLift(8f, 900f, 500f))
        assertEquals(85f, WatchSubtitleStyle.draggedLift(80f, -900f, 500f))
        assertEquals(8f, WatchSubtitleStyle.draggedLift(8f, 50f, 0f))
    }

    @Test fun resetPutsTheLineBackAndTheSecondLanguageSurvivesAFile() {
        val dragged = WatchSubtitleStyle(liftPercent = 53, secondLanguage = "es",
            alignment = SubtitleAlignment.RIGHT, motion = SubtitleMotion.RISE)
        assertEquals(true, dragged.moved)
        assertEquals(false, dragged.withUsualHeight().moved)
        assertEquals(8, dragged.withUsualHeight().liftPercent)
        assertEquals("es", dragged.withUsualHeight().secondLanguage)
        val json = Json { ignoreUnknownKeys = true }
        val again = json.decodeFromString(WatchSubtitleStyle.serializer(), json.encodeToString(WatchSubtitleStyle.serializer(), dragged))
        assertEquals(dragged, again)
        assertEquals(null, WatchSubtitleStyle(secondLanguage = " ").coerced().secondLanguage.takeIf { it?.isNotBlank() == true })
    }

    private fun sub(id: String, language: String, url: String? = "https://example.test/$id.srt", sdh: Boolean = false, forced: Boolean = false) =
        com.cosmotune.watch.model.Subtitle(id = id, url = url, language = language, label = language, hearingImpaired = sdh, forced = forced)

    @Test fun theSecondLineIsAnotherLanguageWithAFileToRead() {
        val subs = listOf(sub("a", "eng"), sub("b", "spa", sdh = true), sub("c", "es"), sub("d", "fra", url = null), sub("e", "fr"))
        assertEquals("c", WatchSecondLine.pick(subs, "a", "spa")?.id)
        assertEquals("e", WatchSecondLine.pick(subs, "a", "fr")?.id)
        assertEquals(null, WatchSecondLine.pick(subs, "a", "en"))
        assertEquals(null, WatchSecondLine.pick(subs, null, "es"))
        assertEquals(null, WatchSecondLine.pick(subs, "a", null))
        assertEquals(listOf("b", "c", "e"), WatchSecondLine.candidates(subs, "a").map { it.id })
    }
}
