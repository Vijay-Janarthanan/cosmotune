package com.cosmotune.music.data.sources

import kotlin.test.*

class SourceDecisionTest {
    @Test fun lateDecoderFailureCannotOverwriteAnotherAttemptWithTheSameFormat() {
        val target = TrackMatcher.Target("Overlapping requests")
        val comparisons = AudioSourceComparisons
        val format = StreamFormat("flac", bitDepth = 24)
        val old = comparisons.start(target, "a", "Provider")
        comparisons.finish(old, AudioSourceComparisons.Status.AVAILABLE, listOf(format))
        val latest = comparisons.start(target, "a", "Provider https://example.invalid/?token=secret", selectedByUser = true)
        comparisons.finish(latest, AudioSourceComparisons.Status.AVAILABLE, listOf(format))
        comparisons.explain(target, "a", AudioSourceComparisons.Decision.READY, format, latest)
        comparisons.explain(target, "a", AudioSourceComparisons.Decision.DECODER, format, old)
        comparisons.playbackFailed(target, "a", old)
        val row = comparisons.state.value.getValue(latest.key).offers.single()
        assertEquals(AudioSourceComparisons.Status.AVAILABLE, row.status)
        assertEquals(AudioSourceComparisons.Decision.READY, row.decision)
        assertFalse(row.name.contains("secret"))
        assertContains(comparisons.explanation(row, row, false, 0), "selected")
        comparisons.playbackFailed(target, "a", latest)
        assertEquals(AudioSourceComparisons.Status.PLAYBACK_FAILED, comparisons.state.value.getValue(latest.key).offers.single().status)
    }

    @Test fun wrongRecordingIsDistinctFromNoResultsAndKeepsTheActualDecoderIdentity() {
        val target = TrackMatcher.Target("Conflicting release")
        val ticket = AudioSourceComparisons.start(target, "wrong", "Duplicate")
        ticket.sawCandidates = true
        AudioSourceComparisons.finish(ticket, AudioSourceComparisons.Status.NO_MATCH)
        val accepted = AudioSourceComparisons.start(target, "right", "Duplicate")
        AudioSourceComparisons.finish(accepted, AudioSourceComparisons.Status.AVAILABLE)
        val report = AudioSourceComparisons.state.value.getValue(ticket.key)
        assertEquals(AudioSourceComparisons.Status.RECORDING_MISMATCH, report.offers.first().status)
        val stats = com.cosmotune.music.data.NerdStats
        stats.recordSource("conflict", "Duplicate", "right", accepted)
        val source = assertNotNull(stats.sourceIdentity("conflict"))
        assertEquals("right", AudioSourceComparisons.playingOffer(report, source.id, source.name)?.id)
        assertNull(AudioSourceComparisons.playingOffer(report, null, source.name))
        assertSame(accepted, source.comparison)
        stats.recordSource("conflict", "YouTube")
        assertNull(stats.sourceIdentity("conflict")?.comparison)
    }

    @Test fun busyProviderReturnsImmediatelyWithoutDelayingOthers() {
        var now = 10L
        val a = AddonCooldown { now }
        val b = AddonCooldown { now }
        val limited = assertFailsWith<AddonRateLimited> { a.refused("60", false) }
        assertEquals(60_010L, limited.retryAtMs)
        b.checkReady()
        now += 59_999L
        assertFailsWith<AddonRateLimited> { a.checkReady() }
        now++
        a.checkReady()
        a.refused("0", false)
        assertFailsWith<AddonRateLimited> { a.refused("0", true) }
        a.clear()
        assertEquals(120_000L, assertFailsWith<AddonRateLimited> {
            a.refused("Thu, 1 Jan 1970 00:02:00 GMT", false)
        }.retryAtMs)
    }
    @Test fun aClaimCannotReplaceActualDecoderEvidence() {
        val target = TrackMatcher.Target("Test cooldown handling")
        val ticket = AudioSourceComparisons.start(target, "A", "A")
        fun last() = AudioSourceComparisons.state.value.getValue(ticket.key).offers.single()
        AudioSourceComparisons.failed(ticket, AddonRateLimited(60_000))
        AudioSourceComparisons.finish(ticket, AudioSourceComparisons.Status.NO_MATCH)
        assertContains(AudioSourceComparisons.explanation(last(), null, false, 1_000), "59s")
        AudioSourceComparisons.finish(ticket, AudioSourceComparisons.Status.AVAILABLE)
        AudioSourceComparisons.explain(target, "A", AudioSourceComparisons.Decision.LENGTH)
        assertContains(AudioSourceComparisons.explanation(last(), null, false, 0), "duration")
        assertContains(AudioSourceComparisons.explanation(last(), null, true, 0), "manual")
        assertContains(AudioSourceComparisons.explanation(last(), last(), false, 0), "active decoder")
    }
}
