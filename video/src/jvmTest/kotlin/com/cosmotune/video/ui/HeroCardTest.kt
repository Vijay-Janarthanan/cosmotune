package com.cosmotune.video.ui

import com.cosmotune.video.ui.home.hasSideBands
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Home's "Up next for you" card: a quiet ground, its picture filling the slot, and its words never cut. */
class HeroCardTest {

    private fun picture(width: Int, height: Int, at: (Int, Int, Random) -> Int): IntArray {
        val random = Random(7)
        return IntArray(width * height) { i -> at(i % width, i / width, random) }
    }

    private fun grey(level: Int) = (0xFF shl 24) or (level shl 16) or (level shl 8) or level

    @Test fun aVerticalFrameInPlainBandsIsFound() {
        val w = 96; val h = 54
        // The site's 16:9 still of a Short: flat grey sides, the frame with detail in the middle third.
        val banded = picture(w, h) { x, _, r -> if (x < w * 0.34 || x > w * 0.66) grey(200) else grey(r.nextInt(256)) }
        assertTrue(hasSideBands(banded, w, h))
        // The site's bands are often a soft blur of the frame: some detail, far less than the middle's.
        val blurred = picture(w, h) { x, _, r -> if (x < w * 0.34 || x > w * 0.66) grey(120 + r.nextInt(40)) else grey(r.nextInt(256)) }
        assertTrue(hasSideBands(blurred, w, h))
        // A landscape still has detail right to its edges.
        val landscape = picture(w, h) { _, _, r -> grey(r.nextInt(256)) }
        assertFalse(hasSideBands(landscape, w, h))
        // A plain picture (a title card) is not a vertical frame either.
        assertFalse(hasSideBands(picture(w, h) { _, _, _ -> grey(30) }, w, h))
        assertFalse(hasSideBands(IntArray(4), 2, 2), "too small to tell")
    }

    @Test fun theLargeCardTakesThePicturesColourAndKeepsItsMenuInSight() {
        val card = VideoSourceContract.code(VideoSourceContract.read("video/src/jvmSharedMain/kotlin/com/cosmotune/video/ui/blocks/VideoLeadCard.kt"))
        assertTrue("coverFill(item.thumbnailUrl, item.id)" in card && ".background(fill)" in card, "the picture's own colour under the words")
        assertTrue("HeroArt(item," in card && "badge = false" in card && "VideoText.duration(it)" in card, "the length stands with the title, not on the picture")
        assertTrue("OrbitRoundButton(CosmoIcons.Play" in card && "OrbitRoundButton(CosmoIcons.More, more, ink, onMore" in card, "Play on the picture; the menu (Watch later, Save) behind the dots")
        val art = VideoSourceContract.code(VideoSourceContract.read("video/src/jvmSharedMain/kotlin/com/cosmotune/video/ui/home/HeroArt.kt"))
        assertTrue(".blur(18.dp)" in art && "aspectRatio(9f / 16f)" in art, "a vertical frame stands over a blurred copy of itself, no empty bands")
    }
}
