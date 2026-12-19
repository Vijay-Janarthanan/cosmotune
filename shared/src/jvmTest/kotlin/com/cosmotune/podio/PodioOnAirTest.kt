package com.cosmotune.podio

import java.time.Instant
import java.time.ZoneId
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class PodioOnAirTest {
    private val stream = "https://a.files.bbci.co.uk/ms6/live/abc/audio/simulcast/hls/nonuk/pc/cf/bbc_radio_one.m3u8?token=private"

    @Test fun stationIdComesFromTheBroadcasterPathOnly() {
        assertEquals("bbc_radio_one", BroadcastSchedules.service(stream))
        assertEquals("bbc_1xtra", BroadcastSchedules.service(
            "https://as-hls-ww-live.akamaized.net/pool/live/ww/bbc_1xtra/bbc_1xtra.isml/audio.m3u8"))
        assertNull(BroadcastSchedules.service("https://other.test/live/bbc_radio_one.m3u8"))
        assertNull(BroadcastSchedules.service(stream.replace("bbci.co.uk", "bbci.co.uk.other.test")))
        assertNull(BroadcastSchedules.service(stream.replace("bbc_radio_one", "bad")))
        assertNull(BroadcastSchedules.service(""))
    }

    @Test fun programmeTimesIncludeBoundariesGapsAndLocalTime() {
        val body = """{"data":[{"id":"schedule_items","data":[
            {"type":"broadcast_summary","start":"2026-12-18T06:00:00Z","end":"2026-12-18T07:00:00Z","titles":{"primary":"News"}},
            {"type":"broadcast_summary","start":"2026-12-18T05:00:00Z","end":"2026-12-18T06:00:00Z","titles":{"primary":"Music"}},
            {"type":"broadcast_summary","start":"bad","end":"2026-12-18T06:00:00Z","titles":{"primary":"Ignored"}},
            {"type":"advert","titles":{"primary":"Ignored"}}
        ]}]}"""
        val rows = BroadcastSchedules.parse(body)
        assertEquals(2, rows.size)
        val boundary = Instant.parse("2026-12-18T06:00:00Z").toEpochMilli()
        val india = ZoneId.of("Asia/Kolkata")
        val first = assertNotNull(PodioGuide.at(rows, boundary - 1))
        assertEquals("Music", first.now?.title)
        assertEquals("Until 11:30", first.now?.until(india))
        assertEquals("11:30 – 12:30", first.next?.timeRange(india))
        assertEquals("News", PodioGuide.at(rows, boundary)?.now?.title)
        assertNull(PodioGuide.at(rows.takeLast(1), boundary - 1)?.now)
        assertNull(PodioGuide.at(rows, rows.last().endMs))
        assertNull(PodioGuide.at(emptyList(), 0))
    }

    @Test fun switchingToRadioKeepsAnUnfollowedEpisodeButNotFinishedSessions() {
        val entry = PodioQueueEntry(PodcastEpisode("id", "Episode", "Show", "https://example.org/audio", durationSeconds = 600),
            PodcastShow("show", "Show", "Publisher", "https://example.org/rss"))
        val state = PodioQueueState(current = entry)
        val saved = PodioSaved(progress = mapOf(entry.id to 28_000L))
        assertEquals(entry, state.resumable(saved, "podio:radio:station"))
        assertNull(state.resumable(saved.copy(completedEpisodes = setOf(entry.id)), null))
        assertNull(state.resumable(saved.copy(progress = mapOf(entry.id to 598_000L)), null))
        assertNull(state.resumable(PodioSaved(), null))
        assertEquals(entry, state.resumable(PodioSaved(), entry.id))
    }

    @Test fun publicScheduleSmokeTest() {
        if (System.getenv("COSMOTUNE_TEST_LIVE_GUIDE") != "1") return
        val result = runBlocking { PodioCatalogue().stationSchedule(stream) }
        val now = assertNotNull(PodioGuide.at(result, System.currentTimeMillis())?.now)
        assertTrue(now.title.isNotBlank())
        println("Live Podio schedule returned ${result.size} programmes including ${now.title} (${now.timeRange()})")
    }
}
