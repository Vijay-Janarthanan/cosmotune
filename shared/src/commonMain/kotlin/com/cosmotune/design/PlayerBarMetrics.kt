package com.cosmotune.design

/**
 * How much of the desktop player bar there is room for. The bar's sizes, and what each [Plan] needs, are where it is drawn
 * (`OrbitBarMetrics`); the lyrics and queue buttons are in every plan, as they are how the side column is put away again.
 */
object PlayerBarMetrics {
    /** From the whole bar to the narrowest one. */
    enum class Tier { FULL, MEDIUM, COMPACT, MINIMAL }

    /** What a [tier] draws. [textDp] is the least width its title column is given. */
    data class Plan(
        val tier: Tier,
        val textDp: Float,
        val like: Boolean,
        val shuffleRepeat: Boolean,
        val scrubber: Boolean,
        val output: Boolean,
        val volume: Boolean,
    )
}
