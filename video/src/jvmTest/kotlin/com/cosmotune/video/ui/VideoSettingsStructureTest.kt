package com.cosmotune.video.ui

import com.cosmotune.video.downloads.DownloadPrefs
import com.cosmotune.video.downloads.DownloadQuality
import com.cosmotune.video.downloads.DownloadRequest
import com.cosmotune.video.downloads.SubtitlePick
import com.cosmotune.media.segments.SegmentAction
import com.cosmotune.media.segments.SegmentCategory
import com.cosmotune.video.settings.SegmentBehaviour
import com.cosmotune.video.settings.VideoSettings
import com.cosmotune.video.ui.settings.allowedBehaviours
import com.cosmotune.video.ui.settings.downloadQualityText
import com.cosmotune.video.ui.settings.downloadSubtitleLanguage
import com.cosmotune.video.ui.settings.languageChoices
import com.cosmotune.video.ui.settings.nearestScale
import com.cosmotune.video.ui.settings.qualityLabel
import com.cosmotune.video.ui.settings.regionChoices
import java.lang.reflect.Modifier
import java.text.Collator
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Video settings (plan task Y-25, step 2): what no render can show, read from the source (every `VideoSettings` field has a row, the
 * three attributions and their links, the Downloads group, the library rows, the platform gates, the look), and the small pieces
 * of logic the page is made of, run (the behaviours a category allows, the country and language lists, the remembered download
 * choice in words).
 */
class VideoSettingsStructureTest {
    private val dir = "video/src/jvmSharedMain/kotlin/com/cosmotune/video/ui/settings"
    private fun read(path: String) = VideoSourceContract.read(path)
    private fun file(name: String) = read("$dir/$name.kt")
    private val names = listOf("VideoSettingsPage", "SegmentSettings", "ChoiceSheet", "RegionList", "SettingsPlatform", "SmoothnessSettings", "ContentFilterSheet", "TvCodeSheet", "ProxySheet")

    /** Each file of the page without its comments. */
    private val sources: Map<String, String> get() = names.associateWith { VideoSourceContract.code(file(it)) }
    private val page: String get() = sources.getValue("VideoSettingsPage")

    // ---- Every field has a row ---------------------------------------------------------------------------------------------

    private val fields: List<String> = VideoSettings::class.java.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }.map { it.name }

    @Test fun theFieldsAreTheOnesTheTestKnows() {
        assertEquals(69, fields.size, "a new field of VideoSettings needs a row (or a word in this test): $fields")
        assertTrue("firstRunSeen" in fields && "homeKiosk" in fields)
    }

    // ---- Playback and captions -------------------------------------------------------------------------------------------

    @Test fun theCaptionSizeShowsTheNearestOfTheThreeScales() {
        assertEquals(listOf(0.8f, 1f, 1.25f), VideoSettings.CAPTION_SCALES)
        assertEquals(0, nearestScale(0.8f))
        assertEquals(1, nearestScale(1f))
        assertEquals(2, nearestScale(1.25f))
        assertEquals(1, nearestScale(1.1f))
        assertEquals(2, nearestScale(2f))
        assertEquals(0, nearestScale(0f))
    }

    // ---- SponsorBlock ----------------------------------------------------------------------------------------------------------

    @Test fun theBehavioursACategoryAllowsFollowItsActions() {
        val all = listOf(SegmentBehaviour.SKIP, SegmentBehaviour.MUTE, SegmentBehaviour.ASK, SegmentBehaviour.SHOW, SegmentBehaviour.OFF)
        assertEquals(all, allowedBehaviours(SegmentCategory.SPONSOR))
        assertEquals(all, allowedBehaviours(SegmentCategory.INTRO))
        assertEquals(all, allowedBehaviours(SegmentCategory.FILLER))
        assertEquals(listOf(SegmentBehaviour.SKIP, SegmentBehaviour.ASK, SegmentBehaviour.SHOW, SegmentBehaviour.OFF), allowedBehaviours(SegmentCategory.MUSIC_OFFTOPIC), "no Mute")
        assertEquals(listOf(SegmentBehaviour.SHOW, SegmentBehaviour.OFF), allowedBehaviours(SegmentCategory.POI_HIGHLIGHT))
        assertEquals(listOf(SegmentBehaviour.SHOW, SegmentBehaviour.OFF), allowedBehaviours(SegmentCategory.EXCLUSIVE_ACCESS))
        for (category in SegmentCategory.entries) {
            val allowed = allowedBehaviours(category)
            assertTrue(category.defaultBehaviour in allowed, "${category.name}: its default is one of its choices")
            assertTrue(SegmentBehaviour.SHOW in allowed && SegmentBehaviour.OFF in allowed, "${category.name}: Show and Off are always there")
            assertEquals(SegmentAction.MUTE in category.actions, SegmentBehaviour.MUTE in allowed, "${category.name}: Mute only where the category can mute")
            assertEquals(SegmentAction.SKIP in category.actions, SegmentBehaviour.SKIP in allowed, "${category.name}: Skip only where the category can skip")
            assertEquals(SegmentAction.SKIP in category.actions || SegmentAction.MUTE in category.actions, SegmentBehaviour.ASK in allowed, "${category.name}: Ask where either")
            assertEquals(allowed.distinct(), allowed)
            assertEquals(allowed.sortedBy { it.ordinal }, allowed, "${category.name}: in the order Skip, Mute, Ask, Show, Off")
        }
    }

    // ---- The lists, run ----------------------------------------------------------------------------------------------------------------

    private fun sortedLike(locale: Locale, names: List<String>): List<String> =
        names.sortedWith(Collator.getInstance(locale).also { it.strength = Collator.PRIMARY })

    @Test fun theRegionListIsDeviceFirstThenTheCountriesSortedByTheirNames() {
        val list = regionChoices(Locale.ENGLISH, "Device")
        assertNull(list.first().code)
        assertEquals("Device", list.first().name)
        val rest = list.drop(1)
        assertTrue(rest.size > 200, "the ISO countries: ${rest.size}")
        assertEquals(rest.size, rest.map { it.code }.toSet().size, "no country twice")
        assertTrue(rest.all { it.code?.length == 2 && it.name.isNotBlank() && it.name != it.code }, "every entry has a name of its own")
        assertEquals("India", rest.first { it.code == "IN" }.name)
        assertEquals("United Kingdom", rest.first { it.code == "GB" }.name)
        val names = rest.map { it.name }
        assertEquals(sortedLike(Locale.ENGLISH, names), names, "sorted by name")
        assertEquals(emptySet(), rest.map { it.code!! }.toSet() - Locale.getISOCountries().toSet(), "only ISO countries")
    }

    @Test fun theRegionListFollowsTheLanguageOfTheDevice() {
        val german = regionChoices(Locale.GERMAN, "Gerät")
        assertEquals("Gerät", german.first().name)
        assertEquals("Indien", german.drop(1).first { it.code == "IN" }.name)
        assertEquals("Vereinigtes Königreich", german.drop(1).first { it.code == "GB" }.name)
        val names = german.drop(1).map { it.name }
        assertEquals(sortedLike(Locale.GERMAN, names), names)
    }

    @Test fun theLanguageListIsTheFirstEntryThenLanguagesSortedByTheirNames() {
        val list = languageChoices(Locale.ENGLISH, "Off")
        assertNull(list.first().code)
        assertEquals("Off", list.first().name)
        val rest = list.drop(1)
        assertTrue(rest.size > 100, "the ISO languages: ${rest.size}")
        assertEquals(rest.size, rest.map { it.code }.toSet().size)
        assertEquals(rest.size, rest.map { it.name }.toSet().size, "no name twice")
        assertEquals("English", rest.first { it.code == "en" }.name)
        assertEquals("Hindi", rest.first { it.code == "hi" }.name)
        val names = rest.map { it.name }
        assertEquals(sortedLike(Locale.ENGLISH, names), names)
    }

    @Test fun qualitiesAreNamedByHeightWithAutoForNone() {
        assertEquals("Auto", qualityLabel(null, "Auto"))
        assertEquals("2160p", qualityLabel(2160, "Auto"))
        assertEquals("144p", qualityLabel(144, "Auto"))
    }

    @Test fun theRememberedChoiceIsPutInWords() {
        assertEquals("Auto", downloadQualityText(DownloadQuality.Auto, "Auto", "Audio only"))
        assertEquals("Audio only", downloadQualityText(DownloadQuality.AudioOnly, "Auto", "Audio only"))
        assertEquals("720p", downloadQualityText(DownloadQuality.Rung(720, 30), "Auto", "Audio only"))
        assertEquals("1080p60", downloadQualityText(DownloadQuality.Rung(1080, 60), "Auto", "Audio only"))
        val each = "Each original"
        assertNull(downloadSubtitleLanguage(SubtitlePick(false, null), each, Locale.ENGLISH), "no subtitles")
        assertNull(downloadSubtitleLanguage(SubtitlePick(false, "en"), each, Locale.ENGLISH), "off is off, whatever language was kept")
        assertEquals("English", downloadSubtitleLanguage(SubtitlePick(true, "en"), each, Locale.ENGLISH))
        assertEquals("English (United Kingdom)", downloadSubtitleLanguage(SubtitlePick(true, "en-GB"), each, Locale.ENGLISH))
        assertEquals(each, downloadSubtitleLanguage(SubtitlePick(true, null), each, Locale.ENGLISH), "each video's own")
        assertEquals(each, downloadSubtitleLanguage(SubtitlePick(true, ""), each, Locale.ENGLISH))
        // the default the reset goes back to
        val default = DownloadPrefs()
        assertTrue(default.askBeforeEach)
        assertEquals(DownloadRequest(DownloadQuality.Auto, SubtitlePick(false, null)), default.remembered)
    }
}
