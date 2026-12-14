package com.cosmotune.ui.orbit

import com.cosmotune.design.CapsuleGeometry
import com.cosmotune.design.PlayerBarMetrics.Plan
import com.cosmotune.design.PlayerBarMetrics.Tier
import com.cosmotune.design.ShellMetrics

/**
 * The desktop player bar, in dp: a pill 68 high. From the start: shuffle, previous, play, next and repeat; the cover (46, corners of
 * 8) with the song's name over its line; then like, lyrics, queue, devices and the volume.
 *
 * A narrower bar (a small window, or one with the lyrics or queue column open) drops things in this order ([Tier]): the volume, then
 * shuffle and repeat, then the time, like and devices, and last previous and next. The line and the lyrics and queue buttons stay in
 * every plan: the buttons put the column away again.
 */
internal object OrbitBarMetrics {
    const val HEIGHT_DP = ShellMetrics.DESKTOP_BAR_HEIGHT_DP
    const val RADIUS_DP = HEIGHT_DP / 2f
    const val PAD_DP = 14f
    const val GAP_DP = 12f
    const val COVER_DP = 46f
    const val COVER_RADIUS_DP = 8f
    const val BUTTON_DP = 36f
    const val BUTTON_GAP_DP = 4f
    const val PLAY_DP = 46f
    const val VOLUME_DP = 92f
    const val VOLUME_GAP_DP = 8f
    const val VOLUME_ICON_DP = 16f
    const val MINIMAL_TEXT_DP = 96f

    /** From the bar's top to the top of its one line of words. */
    const val WORDS_TOP_DP = 15f

    private val full = Plan(Tier.FULL, 220f, like = true, shuffleRepeat = true, scrubber = true, output = true, volume = true)
    private val medium = Plan(Tier.MEDIUM, 200f, like = true, shuffleRepeat = true, scrubber = true, output = true, volume = false)
    private val compact = Plan(Tier.COMPACT, 160f, like = true, shuffleRepeat = false, scrubber = true, output = true, volume = false)
    private val minimal = Plan(Tier.MINIMAL, MINIMAL_TEXT_DP, like = false, shuffleRepeat = false, scrubber = true, output = false, volume = false)

    fun planFor(tier: Tier): Plan = when (tier) {
        Tier.FULL -> full
        Tier.MEDIUM -> medium
        Tier.COMPACT -> compact
        Tier.MINIMAL -> minimal
    }

    /** The richest plan that fits in a bar [widthDp] wide; the narrowest one when none does. */
    fun plan(widthDp: Float): Plan = Tier.entries.map(::planFor).firstOrNull { requiredDp(it) <= widthDp } ?: minimal

    /** Whether previous and next stand beside play: always, but in the narrowest plan only when there is room for them. */
    fun skips(plan: Plan, widthDp: Float): Boolean = plan.tier != Tier.MINIMAL || requiredDp(plan) + 2 * (BUTTON_DP + BUTTON_GAP_DP) <= widthDp

    private fun buttons(n: Int) = n * BUTTON_DP + (n - 1).coerceAtLeast(0) * BUTTON_GAP_DP

    private fun transport(plan: Plan, skips: Boolean): Float {
        val round = if (plan.shuffleRepeat) 4 else if (skips) 2 else 0
        return PLAY_DP + round * (BUTTON_DP + BUTTON_GAP_DP)
    }

    private fun tools(plan: Plan): Float =
        buttons(2 + (if (plan.like) 1 else 0) + (if (plan.output) 1 else 0)) +
            if (plan.volume) VOLUME_GAP_DP + VOLUME_ICON_DP + VOLUME_GAP_DP + VOLUME_DP else 0f

    /** The least width [plan] fits in, its words at their least. */
    fun requiredDp(plan: Plan): Float =
        PAD_DP + transport(plan, skips = plan.tier != Tier.MINIMAL) + GAP_DP + COVER_DP + GAP_DP + plan.textDp + GAP_DP + tools(plan) + PAD_DP

    /** What the bar looks like to the player that grows out of it: its corners, where the cover is and where the words begin and end. */
    fun geometry(plan: Plan, widthDp: Float): CapsuleGeometry {
        val cover = PAD_DP + transport(plan, skips(plan, widthDp)) + GAP_DP
        return CapsuleGeometry(
            cornerRadiusDp = RADIUS_DP,
            coverInsetLeftDp = cover,
            coverInsetTopDp = (HEIGHT_DP - COVER_DP) / 2f,
            coverSizeDp = COVER_DP,
            coverRadiusDp = COVER_RADIUS_DP,
            textStartDp = cover + COVER_DP + GAP_DP,
            textEndDp = GAP_DP + tools(plan) + PAD_DP,
        )
    }
}
