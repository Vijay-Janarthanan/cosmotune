package com.cosmotune.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.orbit.OrbitProgressLine
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The music seek line under a mouse. The player above it recomposes as the song plays and hands it a new callback each time
 * ([tick]), so a press or a drag has to outlive that.
 */
@OptIn(ExperimentalTestApi::class)
class SeekLineInteractionTest {
    @get:Rule val compose = createComposeRule()

    private var tick by mutableIntStateOf(0)
    private var played by mutableFloatStateOf(0.1f)
    private val seeks = mutableListOf<Float>()
    private val scrubs = mutableListOf<Float?>()

    private fun line() = compose.setContent {
        val now = tick
        Box(Modifier.size(400.dp, 100.dp).background(Color.Black).testTag("page").padding(top = 40.dp)) {
            OrbitProgressLine({ played }, Color.White, onSeek = { seeks += it; check(now >= 0) }, onScrub = { scrubs += it })
        }
    }

    private fun playOn() { tick++; compose.waitForIdle() }

    /** A point of the line: [at] along it, [below] dp under its middle. */
    private fun point(at: Float, below: Float = 0f): Offset = with(compose.density) { Offset(400.dp.toPx() * at, (50.dp + below.dp).toPx()) }

    @Test fun aClickLandsThoughTheSongMovesOnWhileTheButtonIsDown() {
        line()
        compose.onNodeWithTag("page").performMouseInput { moveTo(point(0.5f)); press() }
        playOn()
        compose.onNodeWithTag("page").performMouseInput { release() }
        compose.waitForIdle()
        assertEquals(1, seeks.size, "one click is one seek")
        assertEquals(0.5f, seeks.single(), 0.02f)
    }

    @Test fun aDragSurvivesTheSongMovingOnAndSeeksOnceWhereItEnds() {
        line()
        compose.onNodeWithTag("page").performMouseInput { moveTo(point(0.2f)); press(); moveTo(point(0.4f)) }
        playOn()
        compose.onNodeWithTag("page").performMouseInput { moveTo(point(0.6f)) }
        playOn()
        compose.onNodeWithTag("page").performMouseInput { moveTo(point(0.8f)); release() }
        compose.waitForIdle()
        assertEquals(1, seeks.size, "the drag seeks on letting go, once: $seeks")
        assertEquals(0.8f, seeks.single(), 0.02f)
        assertEquals(null, scrubs.last(), "and the drag is over")
    }

    @Test fun aClickALittleUnderTheLineStillCounts() {
        line()
        compose.onNodeWithTag("page").performMouseInput { moveTo(point(0.7f, below = 14f)); press(); release() }
        compose.waitForIdle()
        assertEquals(1, seeks.size, "the line answers a little below itself")
        assertEquals(0.7f, seeks.single(), 0.02f)
    }

    @Test fun theLineFollowsFromTheFirstPress() {
        line()
        compose.onNodeWithTag("page").performMouseInput { moveTo(point(0.3f)); press() }
        compose.waitForIdle()
        assertTrue(scrubs.last()?.let { it in 0.28f..0.32f } == true, "a press shows its place before the button is up: $scrubs")
        compose.onNodeWithTag("page").performMouseInput { release() }
    }

    @Test fun theHandleGoesWithTheNextSongAfterASeek() {
        line()
        compose.onNodeWithTag("page").performMouseInput { moveTo(point(0.2f)); press(); moveTo(point(0.6f)) }
        playOn()
        compose.onNodeWithTag("page").performMouseInput { release() }
        // Next is pressed: the new song plays from its start.
        played = 0.02f
        playOn()
        val line = compose.onNodeWithTag("page").captureToImage().toPixelMap()
        val at = point(0.4f)
        assertTrue(line[at.x.toInt(), at.y.toInt()].red < 0.5f, "nothing is drawn as played past the new song's place")
    }
}
