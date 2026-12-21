package com.cosmotune.podio

import java.time.Instant
import java.time.ZoneId
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class PodioOnAirTest {
    private val stream = "https://a.files.bbci.co.uk/ms6/live/abc/audio/simulcast/hls/nonuk/pc/cf/bbc_radio_one.m3u8?token=private"
    private val sveriges = "https://edge1.sr.se/p4sth-aac-320?token=private"
    private val nts = "https://stream-relay-geo.ntslive.net/stream2"

    @Test fun regionalScheduleUsesOnlyThePublicChannelId() {
        val feed = assertNotNull(BroadcastSchedules.feed(sveriges))
        assertEquals("https://api.sr.se/api/v2/scheduledepisodes?channelid=701&format=json&pagination=false", feed.url)
        assertEquals(feed.url, BroadcastSchedules.feed("https://ljud1-cdn.sr.se/lc/p4sth.m3u8")?.url)
        assertEquals(feed.url, BroadcastSchedules.feed("https://www.sverigesradio.se/topsy/direkt/srapi/701.mp3")?.url)
        assertEquals(feed.url, BroadcastSchedules.feed("https://sverigesradio.se/topsy/direkt/701-hi.mp3")?.url)
        assertNull(BroadcastSchedules.feed("https://edge1.sr.se.example/p4sth-aac-320"))
        assertNull(BroadcastSchedules.feed("https://edge1.sr.se/unknown-aac-320"))
        val rows = feed.parse("""{"schedule":[
            {"channel":{"id":701},"title":"Stockholm","starttimeutc":"/Date(1797807600000)/","endtimeutc":"/Date(1797807720000)/"},
            {"channel":{"id":132},"title":"Other channel","starttimeutc":"/Date(1797807720000)/","endtimeutc":"/Date(1797810600000)/"},
            {"channel":{"id":701},"title":"Missing end","starttimeutc":"/Date(1797807720000)/"}
        ]}""")
        assertEquals(PodioProgramme("Stockholm", 1797807600000, 1797807720000), rows.single())
        assertNull(PodioGuide.at(rows, rows.single().endMs))
    }

    @Test fun ntsKeepsChannelsSeparateAndRejectsMixTapesAndReversedTimes() {
        val feed = assertNotNull(BroadcastSchedules.feed("$nts?token=private"))
        assertEquals("https://www.nts.live/api/v2/live", feed.url)
        assertNull(BroadcastSchedules.feed("https://stream-mixtape-geo.ntslive.net/mixtape2"))
        assertNull(BroadcastSchedules.feed("$nts/other"))
        val rows = feed.parse("""{"results":[
            {"channel_name":"1","now":{"broadcast_title":"Other","start_timestamp":"2026-12-18T05:00:00Z","end_timestamp":"2026-12-18T06:00:00Z"}},
            {"channel_name":"2","now":{"broadcast_title":"Mix","start_timestamp":"2026-12-18T05:00:00Z","end_timestamp":"2026-12-18T06:00:00Z"},
             "next":{"broadcast_title":"Live","start_timestamp":"2026-12-18T06:00:00Z","end_timestamp":"2026-12-18T07:00:00Z"},
             "next2":{"broadcast_title":"Invalid","start_timestamp":"2026-12-18T07:00:00Z","end_timestamp":"2026-12-18T05:00:00Z"}}
        ]}""")
        assertEquals(listOf("Mix", "Live"), rows.map { it.title })
        val guide = assertNotNull(PodioGuide.at(rows, rows.first().startMs))
        assertEquals("Live", guide.next?.title)
    }

    @Test fun regionalDetailsShowBothPlaceAndLanguageWithoutGuessingMissingData() {
        val station = RadioStation("ch", "Music", stream, countryCode = "IN", state = "Chennai", language = "tamil")
        assertEquals("Chennai, India · Tamil", station.item().author)
        assertEquals("India · Tamil", station.copy(state = "India").localInfo())
        assertEquals("", RadioStation("ch", "Music", stream).localInfo())
    }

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
        val catalogue = PodioCatalogue()
        for ((service, url) in listOf("BBC" to stream, "P4 Stockholm" to sveriges, "NTS 2" to nts)) {
            val result = runBlocking { catalogue.stationSchedule(url) }
            val now = assertNotNull(PodioGuide.at(result, System.currentTimeMillis())?.now, "$service has no current programme")
            assertTrue(now.title.isNotBlank())
            println("$service returned ${result.size} programmes including ${now.title} (${now.timeRange()})")
        }
    }
}
