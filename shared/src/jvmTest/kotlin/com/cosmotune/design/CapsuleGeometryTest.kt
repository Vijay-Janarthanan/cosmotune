package com.cosmotune.design

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The capsule describes itself: what the player that grows out of it starts from (the card's corners, the cover's place, size
 * and corners, where the words begin and end) is the capsule's own, so the first frame of the grow is the capsule, to the pixel,
 * whichever capsule it is (the phone's mini player or the desktop's player bar).
 */
class CapsuleGeometryTest {

    // ---- the two capsules --------------------------------------------------------------------------------------------

    @Test
    fun thePhoneCapsuleIsWhatTheOverlayAlwaysAssumed() {
        val g = CapsuleGeometry.PHONE
        assertEquals(22f, g.cornerRadiusDp, 0f)
        assertEquals(ShellMetrics.CAPSULE_RADIUS_DP, g.cornerRadiusDp, 0f)
        assertEquals(8f, g.coverInsetLeftDp, 0f)
        assertEquals(8f, g.coverInsetTopDp, 0f)
        assertEquals(48f, g.coverSizeDp, 0f)
        assertEquals(14f, g.coverRadiusDp, 0f)
        // 8 dp of padding, the 48 dp cover and a 12 dp gap; next (48 dp with its touch target), 8 dp, play (48 dp) and 8 dp of padding
        assertEquals(68f, g.textStartDp, 0f)
        assertEquals(112f, g.textEndDp, 0f)
        // the cover sits in the middle of the capsule's height
        assertEquals((ShellMetrics.CAPSULE_HEIGHT_DP - g.coverSizeDp) / 2f, g.coverInsetTopDp, 0f)
    }

    /** The desktop bar's, at a typical width; the bar's own numbers are checked where it is drawn (`OrbitBarMetricsTest`). */
    private val desktopBar = CapsuleGeometry(
        cornerRadiusDp = 34f, coverInsetLeftDp = 232f, coverInsetTopDp = 11f, coverSizeDp = 46f, coverRadiusDp = 8f, textStartDp = 290f, textEndDp = 306f,
    )

    // ---- the grow starts from the capsule --------------------------------------------------------------------------------

    private val phoneCapsuleLeft = 16f
    private val phoneCapsuleTop = 690f
    private val density = 2.625f

    @Test
    fun theCardStartsOnTheCapsulesRectangleAndCorners() {
        for (g in listOf(CapsuleGeometry.PHONE, desktopBar)) {
            val radiusPx = g.cornerRadiusDp * density
            // the card's rectangle and corners at t = 0 are exactly the capsule's own
            assertEquals(phoneCapsuleLeft, Morph.lerp(phoneCapsuleLeft, 0f, 0f), 0f)
            assertEquals(phoneCapsuleTop, Morph.lerp(phoneCapsuleTop, 0f, 0f), 0f)
            assertEquals(radiusPx, Morph.cornerRadius(0f, radiusPx), 0f)
            // and at t = 1 it is square
            assertEquals(0f, Morph.cornerRadius(1f, radiusPx), 0f)
        }
    }

    @Test
    fun theCoverStartsWhereTheCapsulesCoverIsExactly() {
        for (g in listOf(CapsuleGeometry.PHONE, desktopBar)) {
            val origin = 0f
            val fromX = Morph.insetFrom(phoneCapsuleLeft, origin, g.coverInsetLeftDp * density)
            val fromY = Morph.insetFrom(phoneCapsuleTop, origin, g.coverInsetTopDp * density)
            val toX = 120f
            val toY = 300f
            // the frame at t = 0 is the capsule's cover, to the pixel; at t = 1 it is the player's cover
            assertEquals(phoneCapsuleLeft + g.coverInsetLeftDp * density, Morph.lerp(fromX, toX, 0f), 0f)
            assertEquals(phoneCapsuleTop + g.coverInsetTopDp * density, Morph.lerp(fromY, toY, 0f), 0f)
            assertEquals(toX, Morph.lerp(fromX, toX, 1f), 1e-3f)
            assertEquals(toY, Morph.lerp(fromY, toY, 1f), 1e-3f)
        }
    }

    @Test
    fun theCoverStartsAtTheCapsulesCoverSizeAndCornerOnScreen() {
        for (g in listOf(CapsuleGeometry.PHONE, desktopBar)) {
            val startSize = g.coverSizeDp * density
            val startRadius = g.coverRadiusDp * density
            // the player's cover is laid out once at its own size (320 dp here), then scaled
            val laidOut = 320f * density
            val playerRadius = 28f * density
            val scale0 = Morph.coverScale(0f, startSize, laidOut)
            assertEquals(startSize, laidOut * scale0, 1e-3f, "the cover is the capsule's size at t = 0")
            // the radius is in the cover's unscaled space: scaled it is the capsule's cover's corner
            assertEquals(startRadius, Morph.coverRadius(0f, startRadius, startSize, laidOut, playerRadius) * scale0, 1e-3f)
            // at t = 1 the cover is the player's, whole, with the player's corner
            assertEquals(1f, Morph.coverScale(1f, startSize, laidOut), 0f)
            assertEquals(playerRadius, Morph.coverRadius(1f, startRadius, startSize, laidOut, playerRadius), 1e-3f)
        }
    }

    @Test
    fun theWordsStartWhereTheCapsulesWordsAreAndFitTheColumnItGivesThem() {
        for (g in listOf(CapsuleGeometry.PHONE, desktopBar)) {
            assertEquals(phoneCapsuleLeft + g.textStartDp * density, Morph.insetFrom(phoneCapsuleLeft, 0f, g.textStartDp * density), 0f)
        }
        val phone = CapsuleGeometry.PHONE
        // a 368 dp wide phone capsule: 368 - 68 - 112 = 188 dp for the words
        assertEquals(188f, Morph.textWidth(368f, phone.textStartDp, phone.textEndDp), 0f)
        // a capsule with no room gives the words none, not a negative width
        assertEquals(0f, Morph.textWidth(100f, phone.textStartDp, phone.textEndDp), 0f)
    }
}
