package com.cosmotune.ui.orbit

import com.cosmotune.design.PlayerBarMetrics.Tier
import com.cosmotune.design.ShellMetrics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the desktop player bar gives up as its window gets narrower, and that what is left always fits. */
class OrbitBarMetricsTest {

    @Test fun eachPlanIsChosenAtExactlyTheWidthItNeeds() {
        for (tier in Tier.entries) {
            val need = OrbitBarMetrics.requiredDp(OrbitBarMetrics.planFor(tier))
            assertEquals(tier, OrbitBarMetrics.plan(need).tier, "$tier at its own width ($need dp)")
            if (tier != Tier.MINIMAL) assertTrue(OrbitBarMetrics.plan(need - 0.5f).tier > tier, "$tier is not chosen half a dp below its width")
        }
    }

    @Test fun thingsGoInOneOrderAndNeverComeBackAsTheBarNarrows() {
        val full = OrbitBarMetrics.planFor(Tier.FULL)
        val medium = OrbitBarMetrics.planFor(Tier.MEDIUM)
        val compact = OrbitBarMetrics.planFor(Tier.COMPACT)
        val minimal = OrbitBarMetrics.planFor(Tier.MINIMAL)
        assertTrue(full.volume && !medium.volume, "the volume goes first")
        assertTrue(medium.shuffleRepeat && !compact.shuffleRepeat, "then shuffle and repeat")
        assertTrue(compact.like && compact.output && !minimal.like && !minimal.output, "then like and devices")
        for (plan in listOf(full, medium, compact, minimal)) assertTrue(plan.scrubber, "the seek line stays in every plan")
    }

    @Test fun theNarrowestBarADesktopWindowCanMakeFits() {
        // A window narrower than this has the phone's dock instead. With the side column open the bar runs between the two.
        val narrowest = ShellMetrics.DESKTOP_COMPACT_DP - (ShellMetrics.DESKTOP_SIDEBAR_DP + 16f) - (ShellMetrics.DESKTOP_SIDE_PANEL_DP + 16f)
        val plan = OrbitBarMetrics.plan(narrowest)
        assertTrue(OrbitBarMetrics.requiredDp(plan) <= narrowest, "${plan.tier} needs ${OrbitBarMetrics.requiredDp(plan)} dp of $narrowest")
    }

    @Test fun theWordsAlwaysHaveTheirLeastWidthInsideTheBar() {
        val least = OrbitBarMetrics.requiredDp(OrbitBarMetrics.planFor(Tier.MINIMAL)).toInt() + 1
        for (width in least..2400) {
            val plan = OrbitBarMetrics.plan(width.toFloat())
            val g = OrbitBarMetrics.geometry(plan, width.toFloat())
            val words = width - g.textStartDp - g.textEndDp
            assertTrue(words >= plan.textDp - 0.001f, "$width dp (${plan.tier}): $words dp for the words, wanted ${plan.textDp}")
        }
    }

    @Test fun previousAndNextComeBackToTheNarrowestBarAsSoonAsThereIsRoom() {
        val minimal = OrbitBarMetrics.planFor(Tier.MINIMAL)
        val need = OrbitBarMetrics.requiredDp(minimal)
        assertFalse(OrbitBarMetrics.skips(minimal, need))
        assertTrue(OrbitBarMetrics.skips(minimal, need + 2 * (OrbitBarMetrics.BUTTON_DP + OrbitBarMetrics.BUTTON_GAP_DP)))
    }
}
