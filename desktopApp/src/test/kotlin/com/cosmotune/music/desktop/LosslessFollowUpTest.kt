package com.cosmotune.music.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/**
 * After the live race swaps in a quick lossy copy, the player asks the slower sources again. The swap is asynchronous, so the
 * player's own state can still show the first copy then; the follow-up has to compare against the copy it just took.
 */
class LosslessFollowUpTest {
    private val youtube = DesktopStream("yt", DesktopStreamFormat(codec = "opus", kbps = 160), sourceId = "youtube")
    private val saavn = DesktopStream("js", DesktopStreamFormat(codec = "aac", kbps = 320), sourceId = "jiosaavn")
    private val amazon = DesktopStream("am", DesktopStreamFormat(codec = "flac", bitDepth = 24), sourceId = "amazon")

    @Test fun aLosslessCopyStillWinsAfterAQuickLossyOneWasTaken() = runBlocking<Unit> {
        val taken = mutableListOf<String?>()
        val asked = mutableListOf<String?>()
        LosslessFollowUp.run(
            rounds = 2,
            first = saavn,
            // The player has not caught up with the swap yet.
            playingNow = { youtube },
            ask = { playing -> asked += playing.sourceId; if (playing.sourceId == "jiosaavn") amazon else saavn },
            take = { better -> taken += better?.sourceId; better != null },
        )
        assertEquals(listOf<String?>("jiosaavn"), asked)
        assertEquals(listOf<String?>("jiosaavn", "amazon"), taken)
    }

    @Test fun aLosslessFirstCopyNeedsNoFollowUp() = runBlocking<Unit> {
        val asked = mutableListOf<String?>()
        LosslessFollowUp.run(2, amazon, { youtube }, { asked += it.sourceId; null }, { it != null })
        assertEquals(emptyList<String?>(), asked)
    }

    @Test fun theFollowUpsStopWhenTheSongMovesOn() = runBlocking<Unit> {
        val asked = mutableListOf<String?>()
        LosslessFollowUp.run(2, null, { null }, { asked += it.sourceId; amazon }, { it != null })
        assertEquals(emptyList<String?>(), asked)
    }

    @Test fun aSourceThatFailedFirstIsAskedOnceMore() = runBlocking<Unit> {
        var round = 0
        val taken = mutableListOf<String?>()
        LosslessFollowUp.run(2, null, { youtube }, { round++; if (round == 2) amazon else null },
            { better -> taken += better?.sourceId; better != null })
        assertEquals(2, round)
        assertEquals(listOf<String?>(null, null, "amazon"), taken)
    }
}
