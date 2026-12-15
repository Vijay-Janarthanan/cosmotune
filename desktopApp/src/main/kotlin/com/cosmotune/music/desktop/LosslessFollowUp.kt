package com.cosmotune.music.desktop

/** The player's second looks for a lossless copy after the live race settled ([DesktopAudioEngine]). */
internal object LosslessFollowUp {
    /**
     * [first] is the race's answer; then up to [rounds] more asks. [playingNow] is what the player shows as playing, or null
     * once the song has moved on or no longer wants a lossless copy. [take] swaps a copy in and says whether it did.
     * Returns whether the question was settled.
     */
    suspend fun run(
        rounds: Int,
        first: DesktopStream?,
        playingNow: () -> DesktopStream?,
        ask: suspend (playing: DesktopStream) -> DesktopStream?,
        take: suspend (DesktopStream?) -> Boolean,
    ): Boolean {
        // The copy last swapped in. The swap is asynchronous, so [playingNow] can still show the copy it replaced; comparing
        // against that would take the same lossy copy again and stop before a slower lossless source answered.
        var taken: DesktopStream? = if (take(first)) first else null
        repeat(rounds) {
            if (taken?.settles() == true) return true
            val shown = playingNow() ?: return true
            val better = ask(taken ?: shown)
            if (take(better)) taken = better
        }
        return taken?.settles() == true
    }

    private fun DesktopStream.settles() = format.isLossless || format.isDolbyAtmos || isDolbyAtmos
}
