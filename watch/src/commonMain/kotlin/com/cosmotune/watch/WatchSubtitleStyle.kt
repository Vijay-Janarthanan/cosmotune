package com.cosmotune.watch

import kotlinx.serialization.Serializable

/** The text colours subtitles can take, as ARGB. */
enum class SubtitleColour(val label: String, val argb: Long) {
    WHITE("White", 0xFFFFFFFF), YELLOW("Yellow", 0xFFFFE14D), CYAN("Cyan", 0xFF7FE7FF), GREEN("Green", 0xFF9BF59B), PINK("Pink", 0xFFFFB3D9),
}

/** What sits behind the words: nothing (a soft shadow keeps them readable), a box, or a band the width of the picture. */
enum class SubtitleBackground(val label: String) { NONE("None"), BOX("Box"), BAND("Band") }

enum class SubtitleAlignment(val label: String) { LEFT("Left"), CENTRE("Centre"), RIGHT("Right") }
enum class SubtitleMotion(val label: String) { NONE("Off"), FADE("Fade"), RISE("Slide up") }

/** The face subtitles are set in: the app's own, a serif, or a fixed-width one. */
/** The face subtitles are set in: the app's own, a serif, a fixed-width one, or a font file the viewer imported. */
enum class SubtitleFont(val label: String) { APP("App font"), SERIF("Serif"), MONO("Typewriter"), YOURS("Your font") }

/**
 * How Watch draws subtitles (the player draws them from the engine's cues, in every layout and on the TV): size as a percentage of
 * the normal size, colour, what is behind them and how strong, an outline, bold, the face, and how high above the foot of the picture
 * they sit, as a percentage of its height (the viewer can drag them anywhere between [LIFT_MIN] and [LIFT_MAX]), and the language of
 * a second, smaller line above the first. Kept per viewer with the other Watch preferences.
 */
@Serializable
data class WatchSubtitleStyle(
    val sizePercent: Int = 100,
    val colour: SubtitleColour = SubtitleColour.WHITE,
    val background: SubtitleBackground = SubtitleBackground.BOX,
    val backgroundPercent: Int = 60,
    val outline: Boolean = false,
    val bold: Boolean = false,
    val font: SubtitleFont = SubtitleFont.APP,
    val liftPercent: Int = 8,
    /** The imported font file (TrueType or OpenType) kept on this device, and its name, when [font] is [SubtitleFont.YOURS]. */
    val fontPath: String? = null,
    val fontName: String? = null,
    /** The language (as the subtitle lists give it) of a second line drawn smaller above the first; null for none. */
    val secondLanguage: String? = null,
    val alignment: SubtitleAlignment = SubtitleAlignment.CENTRE,
    val motion: SubtitleMotion = SubtitleMotion.NONE,
) {
    /** The same style with every number inside its range, for a file written by an older or edited copy. */
    fun coerced(): WatchSubtitleStyle = copy(
        sizePercent = sizePercent.coerceIn(SIZES.first(), SIZES.last()),
        backgroundPercent = backgroundPercent.coerceIn(BACKGROUNDS.first(), BACKGROUNDS.last()),
        liftPercent = liftPercent.coerceIn(LIFT_MIN, LIFT_MAX),
        secondLanguage = secondLanguage?.takeIf { it.isNotBlank() },
        font = if (font == SubtitleFont.YOURS && fontPath == null) SubtitleFont.APP else font,
    )

    /** The same style with the subtitles back at their usual height. */
    fun withUsualHeight(): WatchSubtitleStyle = copy(liftPercent = LIFT_DEFAULT)

    /** Whether the subtitles were dragged away from their usual height. */
    val moved: Boolean get() = liftPercent != LIFT_DEFAULT

    /** The text size for a picture [pictureHeightDp] high: 4.6 % of the height at 100 % (between 14 and 34), times the size. */
    fun textSize(pictureHeightDp: Float): Float = (pictureHeightDp * 0.046f).coerceIn(14f, 34f) * coerced().sizePercent / 100f

    companion object {
        val SIZES = listOf(75, 100, 125, 150, 200)
        val BACKGROUNDS = listOf(20, 40, 60, 80, 100)
        val LIFTS = listOf(2, 8, 15, 25, 40, 75)
        /** How low and how high a dragged subtitle may sit, as a percentage of the picture's height above its foot. */
        const val LIFT_MIN = 0
        const val LIFT_MAX = 85
        const val LIFT_DEFAULT = 8

        /** The height after the finger moved [dyPx] down (negative: up) over a picture [boxPx] high, from [liftPercent]. */
        fun draggedLift(liftPercent: Float, dyPx: Float, boxPx: Float): Float =
            if (boxPx <= 0f) liftPercent.coerceIn(LIFT_MIN.toFloat(), LIFT_MAX.toFloat())
            else (liftPercent - dyPx / boxPx * 100f).coerceIn(LIFT_MIN.toFloat(), LIFT_MAX.toFloat())

        /** The step after [value] in [steps], wrapping round: the editor's buttons. */
        fun next(steps: List<Int>, value: Int, by: Int): Int {
            val index = steps.indexOfFirst { it >= value }.let { if (it < 0) steps.lastIndex else it }
            return steps[(index + by).coerceIn(0, steps.lastIndex)]
        }
    }
}

/** Which subtitle file the second line is read from. Only a file with an address can be read, so an embedded track is not offered. */
object WatchSecondLine {
    /** The files of [subtitles] that can be a second line next to the one with id [selectedId]: another language, with an address. */
    fun candidates(subtitles: List<com.cosmotune.watch.model.Subtitle>, selectedId: String?): List<com.cosmotune.watch.model.Subtitle> {
        val main = subtitles.firstOrNull { it.id == selectedId }
        return subtitles.filter { it.url != null && (main == null || !LanguageCodes.same(it.language, main.language)) }
    }

    /** The file for [language]: ordinary lines before hearing-impaired or forced ones; null when there is none or no language is chosen. */
    fun pick(subtitles: List<com.cosmotune.watch.model.Subtitle>, selectedId: String?, language: String?): com.cosmotune.watch.model.Subtitle? {
        if (language.isNullOrBlank() || selectedId == null) return null
        return candidates(subtitles, selectedId).filter { LanguageCodes.same(it.language, language) }
            .minByOrNull { (if (it.hearingImpaired) 1 else 0) + (if (it.forced) 2 else 0) }
    }
}
