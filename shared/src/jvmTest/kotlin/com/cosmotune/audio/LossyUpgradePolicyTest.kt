package com.cosmotune.audio

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LossyUpgradePolicyTest {
    // The owner asked on 2026-12-09 for a catalogue's 320 kbps AAC to replace YouTube's ~160 kbps Opus.
    @Test
    fun aHighBitrateCatalogueCopyReplacesYouTubesUsualCeilingAcrossCodecs() {
        assertTrue(LossyUpgradePolicy.worthReplacing("aac", 320, "opus", 176))
        assertTrue(LossyUpgradePolicy.worthReplacing("audio/mp4", 320, "audio/webm; codecs=\"opus\"", 160))
        assertTrue(LossyUpgradePolicy.worthReplacing("mp3", 320, "aac", 128))
    }

    @Test
    fun acrossCodecsALowCandidateOrAHighPlayingCopyStays() {
        // Below the cross-codec floor a bigger number proves nothing.
        assertFalse(LossyUpgradePolicy.worthReplacing("aac", 192, "opus", 64))
        // Already above YouTube's usual ceiling: not worth the break.
        assertFalse(LossyUpgradePolicy.worthReplacing("aac", 320, "opus", 256))
        // Not enough gain.
        assertFalse(LossyUpgradePolicy.worthReplacing("mp3", 256, "opus", 192))
        // Unknown codec or bitrate on either side.
        assertFalse(LossyUpgradePolicy.worthReplacing("aac", 320, "flac-ish", 160))
        assertFalse(LossyUpgradePolicy.worthReplacing("aac", null, "opus", 160))
        assertFalse(LossyUpgradePolicy.worthReplacing("aac", 320, "opus", null))
    }

    @Test
    fun sameCodecRequiresKnownBitratesAndASignificantGain() {
        assertTrue(LossyUpgradePolicy.worthReplacing("aac", 320, "audio/mp4", 128))
        assertTrue(LossyUpgradePolicy.worthReplacing("opus", 256, "audio/webm; codecs=\"opus\"", 128))
        assertFalse(LossyUpgradePolicy.worthReplacing("aac", 192, "aac", 128))
        assertFalse(LossyUpgradePolicy.worthReplacing("aac", 320, null, 128))
        assertFalse(LossyUpgradePolicy.worthReplacing("aac", 320, "aac", null))
        assertFalse(LossyUpgradePolicy.worthReplacing("aac", 128, "aac", 320))
    }
}
