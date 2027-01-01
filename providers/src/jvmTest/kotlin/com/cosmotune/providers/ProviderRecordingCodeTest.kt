package com.cosmotune.providers

import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

/** A catalogue whose search a region refuses can still be asked for one recording by its ISRC. */
class ProviderRecordingCodeTest {
    @Test fun aKnownCatalogueRowCanFillInOnlyAnUnambiguousMissingRecordingCode() {
        val target = com.cosmotune.music.data.sources.TrackMatcher.Target("Studio Song", "One Artist", 125, "One Album", true)
        val row = ProviderTrack("deezer", "777", target.title, target.artist, emptyList(), target.album, "123",
            null, 124000, null, kotlinx.serialization.json.JsonObject(emptyMap())).song()
            .copy(recordingIsrc = "USABC2312345", isExplicit = true)
        fun find(vararg songs: com.cosmotune.music.data.model.Song) =
            RecordingCodes.fromCatalogue("deezer", target, songs.asList())
        assertEquals(row.recordingIsrc, find(row, row))
        assertNull(find(row, row.copy(recordingIsrc = "USABC2312346")))
        assertNull(find(row.copy(videoId = "src:sflx-tidal-web::777")))
        assertNull(find(row.copy(albumName = "One Album (Live)")))
        assertNull(find(row.copy(artist = "Somebody else")))
        assertNull(find(row.copy(title = "Studio Song Remix")))
        assertNull(find(row.copy(durationText = "2:32")))
        assertNull(find(row.copy(isExplicit = false)))
        assertNull(RecordingCodes.fromCatalogue("deezer", target.copy(isVideo = true), listOf(row)))
        assertNull(RecordingCodes.fromCatalogue("deezer", target.copy(album = null), listOf(row)))
    }

    @Test fun aConcurrentVerifiedResultWinsOverASlowerMiss() = runBlocking<Unit> {
        val codes = RecordingCodes()
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val search = async { codes.isrcFor("key") { started.complete(Unit); release.await(); null } }
        started.await()
        val waiter = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            codes.isrcFor("key") { error("Duplicate lookup") }
        }
        codes.remember("key", "INABC0112345")
        release.complete(Unit)
        assertEquals("INABC0112345", search.await())
        assertEquals("INABC0112345", waiter.await())
        assertEquals("INABC0112345", codes.isrcFor("key") { error("Verified hit lost") })
    }

    @Test fun differentRuntimeOrFullCreditsNeverReuseARecordingId() {
        assertNotEquals(RecordingCodes.key("Song", "Composer", 200, "Film A"),
            RecordingCodes.key("Song", "Composer", 200, "Film B"))
        assertEquals(RecordingCodes.key("Song", "Composer", 200, "Film A"),
            RecordingCodes.key(" Song", "COMPOSER", 200, "film a "))
        assertNotEquals(RecordingCodes.key("Song", "Composer, Singer A", 200),
            RecordingCodes.key("Song", "Composer, Singer B", 200))
        assertNotEquals(RecordingCodes.key("Song", "Composer", 200),
            RecordingCodes.key("Song", "Composer", 204))
    }
    @get:Rule val temporary = TemporaryFolder()

    private fun packageBytes(name: String, script: String, features: String = ""): ByteArray = ByteArrayOutputStream().use { output ->
        val manifest = """{"name":"$name","version":"1.0.0","type":["metadata_provider","download_provider"],"permissions":{"network":[],"storage":true},"requiredRuntimeFeatures":[$features]}"""
        ZipOutputStream(output).use { zip -> listOf("manifest.json" to manifest, "index.js" to script).forEach { (entry, value) ->
            zip.putNextEntry(ZipEntry(entry)); zip.write(value.toByteArray()); zip.closeEntry()
        } }
        output.toByteArray()
    }

    private val releaseOnly = """
        registerExtension({
          checkAvailability:function(){return {available:false};},
          customSearch:function(q,opts){
            if(q!=='Collected Pieces (Vol. 1)' || opts.filter!=='albums')return [];
            return [
              {id:'B000000011',name:q,item_type:'track'},
              {id:'B000000012',name:'Collected Pieces (Vol. 2)',item_type:'album'},
              {id:'B000000013',name:'Collected Pieces - Vol. 1',item_type:'album'}
            ];
          },
          getAlbum:function(id){
            if(id!=='B000000013')throw Error('Wrong album');
            return {id:id,name:'Collected Pieces (Vol. 1)',tracks:[
              {id:'B000000014',name:'Overture',artists:'Sample Player',duration_ms:192000},
              {id:'B000000015',name:'Overture (Live)',artists:'Sample Player',duration_ms:192000},
              {id:'B000000016',name:'Overture da Capo',artists:'Sample Player',duration_ms:192000}
            ]};
          }
        });
    """.trimIndent()

    @Test fun exactAlbumFindsTheRightMovementWhenBothCodeAndSongSearchMiss() = runBlocking<Unit> {
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
            manager.trust(manager.inspect { packageBytes("amazon", releaseOnly).inputStream() })
            val wanted = com.cosmotune.music.data.sources.TrackMatcher.Target("Suite: Overture", "Sample Player",
                193, "Collected Pieces (Vol. 1)", recordingIsrc = "USABC2312345")
            assertTrue(manager.search("amazon", wanted.title).isEmpty())
            assertEquals("B000000014", manager.recording("amazon", wanted)?.id)
            assertEquals("B000000014", manager.recording("amazon", wanted.copy(recordingIsrc = null))?.id)
            assertNull(manager.recording("amazon", wanted.copy(durationSec = 195)))
            assertNull(manager.recording("amazon", wanted.copy(artist = "Unrelated Musician")))
            assertNull(manager.recording("amazon", wanted.copy(album = null)))
            assertNull(manager.recording("amazon", wanted.copy(isVideo = true)))
        }
    }

    @Test fun releaseMatchRejectsAmbiguityWrongEditionsAndConflictingCodes() {
        val lookup = ProviderAlbumLookup()
        val target = com.cosmotune.music.data.sources.TrackMatcher.Target("Intro", "Sample Player", 125,
            "Collected Pieces", isExplicit = true, recordingIsrc = "USABC2312345")
        val row = ProviderTrack("amazon", "B000000021", "Intro", target.artist, emptyList(), target.album,
            "B000000020", null, 125000, null, kotlinx.serialization.json.JsonObject(emptyMap()))
        fun find(vararg tracks: ProviderTrack) = lookup.match(ProviderCollection(
            ProviderBrowseKey("amazon", "album", "B000000020"), "Collected Pieces", tracks = tracks.toList()), target)
        fun raw(json: String) = kotlinx.serialization.json.Json.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject
        assertEquals(row, find(row))
        assertNull(find(row, row.copy(id = "B000000022")))
        assertNull(find(row.copy(album = "Collected Pieces (Remastered)")))
        assertNull(find(row.copy(albumId = "B000000029")))
        assertNull(find(row.copy(title = "Intro (Live)")))
        assertNull(find(row.copy(raw = raw("""{"explicit":false}"""))))
        assertNull(find(row.copy(raw = raw("""{"isrc":"USABC2312346"}"""))))
    }

    @Test fun onlyTheOriginalAlbumCanSupplyANumericLinkAndAnAmazonAlbumKey() {
        val lookup = ProviderAlbumLookup()
        val wanted = com.cosmotune.music.data.sources.TrackMatcher.Target("Suite: Intro", "Performer",
            150, "The Collection", recordingIsrc = "USABC2312345")
        val index = """{"isrc":"USABC2312345","album":{"id":314159,"title":"The Collection"}}"""
        val page = """<script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"pageData":{
            "entityUniqueId":"deezer|album|314159","sections":[{"links":[
             {"platform":"amazonMusic","uniqueId":"amazon|album|B000000020","url":"https://music.amazon.com/albums/B000000020"}
            ]}]}}}}</script>"""
        fun find(metadata: String = index, html: String = page) = lookup.linkedAlbum(wanted) { url ->
            when (url) {
                "https://api.deezer.com/track/isrc:USABC2312345" -> metadata
                "https://album.link/d/314159" -> html
                else -> fail("The index must never pick a request URL")
            }
        }
        assertEquals(ProviderBrowseKey("amazon", "album", "B000000020"), find())
        assertNull(find(index.replace("USABC2312345", "USABC2312346")))
        assertNull(find(index.replace("The Collection", "The Collection (Remastered)")))
        assertNull(find(index.replace("314159", "\"123/other\"")))
        assertNull(find(html = page.replace("deezer|album", "deezer|song")))
        assertNull(find(html = page.replace("music.amazon.com", "music.amazon.com.example.org")))
        assertNull(find(html = page.replace("albums/B000000020", "albums/B000000099")))
        assertNull(find(html = "no linked release"))
    }

    private val refusesSearch = """
        registerExtension({
          searchTracks:function(){return [];},
          checkAvailability:function(isrc,title,artist){
            if(isrc!=='USUG11904206')return {available:false};
            return {available:true,track_id:'B086Q41M9C'};
          },
          getTrack:function(id){return {id:id,name:'Blinding Lights',artists:'The Weeknd',duration_ms:200040,isrc:'USUG11904206'};}
        });
    """.trimIndent()

    @Test fun aRecordingIsFoundByItsIsrcWhenSearchFindsNothing() = runBlocking<Unit> {
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
            manager.trust(manager.inspect { packageBytes("blocked", refusesSearch).inputStream() })
            assertTrue(manager.search("blocked", "Blinding Lights The Weeknd").isEmpty())
            val found = assertNotNull(manager.byIsrc("blocked", "usug11904206", "Blinding Lights", "The Weeknd"))
            assertEquals("B086Q41M9C", found.id)
            assertEquals(200_040L, found.durationMs)
            assertEquals("src:sflx-blocked::B086Q41M9C", found.song().videoId)
            assertNull(manager.byIsrc("blocked", "GBUM71029604", "Another song", "Someone"))
        }
    }

    @Test fun aRecordingWhoseDetailsDisagreeWithItsIsrcIsNotTaken() = runBlocking<Unit> {
        val wrongRecording = refusesSearch.replace("isrc:'USUG11904206'", "isrc:'GBUM71029604'")
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
            manager.trust(manager.inspect { packageBytes("blocked", wrongRecording).inputStream() })
            assertNull(manager.byIsrc("blocked", "USUG11904206", "Blinding Lights", "The Weeknd"))
        }
    }

    @Test fun aPackageWithoutTheLookupIsNotAskedByIsrc() = runBlocking<Unit> {
        val searchOnly = "registerExtension({searchTracks:function(){return [];}});"
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
            manager.trust(manager.inspect { packageBytes("plain", searchOnly).inputStream() })
            assertFalse(manager.looksUpByIsrc("plain"))
            assertNull(manager.byIsrc("plain", "USUG11904206", "Blinding Lights", "The Weeknd"))
        }
    }

    @Test fun aBareAvailabilityIdRetainsThePackagesQualifiedTrackMetadataAndOriginalLookupId() = runBlocking<Unit> {
        val script = """
            registerExtension({
              checkAvailability:function(){return {available:true,track_id:'42'};},
              getTrack:function(){return {id:'deezer:42',deezer_id:'42',provider_id:'deezer',
                name:'Catalogue title', artists:'Singer', duration_ms:247000, isrc:'INABC0112345'};}
            });
        """.trimIndent()
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
            manager.trust(manager.inspect { packageBytes("deezer", script).inputStream() })
            val found = assertNotNull(manager.byIsrc("deezer", "INABC0112345", "Queue title", "Singer", 237_000))
            assertEquals("Catalogue title", found.title)
            assertEquals(247_000L, found.durationMs)
            assertEquals("42", found.id)
            assertEquals("deezer:42", manager.track("deezer", "deezer:42")?.id)
            assertNull(manager.byIsrc("deezer", "USUG11904206", "Queue title", "Singer"))
        }
    }

    @Test fun conflictingTrackIdsCannotBeSubstitutedByTheQueueMetadata() = runBlocking<Unit> {
        for (value in listOf("other:42", "deezer:420", "420")) {
            val script = """
                registerExtension({
                  checkAvailability:function(){return {available:true,track_id:'42'};},
                  getTrack:function(){return {id:'$value',deezer_id:'42',provider_id:'deezer',name:'Another recording'};}
                });
            """.trimIndent()
            ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
                manager.trust(manager.inspect { packageBytes("deezer", script).inputStream() })
                assertNull(manager.track("deezer", "42"))
                assertNull(manager.byIsrc("deezer", "INABC0112345", "Song", "Singer"))
            }
        }
    }

    @Test fun oneSongsCodeIsLookedForOnceHoweverManySourcesWantIt() = runBlocking<Unit> {
        val codes = RecordingCodes()
        val asked = AtomicInteger()
        val found = (1..3).map {
            async { codes.isrcFor("blinding lights|the weeknd|200") { asked.incrementAndGet(); delay(50); "USUG11904206" } }
        }.awaitAll()
        assertEquals(listOf("USUG11904206", "USUG11904206", "USUG11904206"), found)
        assertEquals(1, asked.get())
        codes.remember("blinding lights|the weeknd|200", "USUG11904206")
        assertEquals("USUG11904206", codes.isrcFor("blinding lights|the weeknd|200") { error("asked again") })
    }

    @Test fun aSongWithNoCodeIsNotLookedForAgainStraightAway() = runBlocking<Unit> {
        val codes = RecordingCodes()
        val asked = AtomicInteger()
        assertNull(codes.isrcFor("unknown|someone|180") { asked.incrementAndGet(); null })
        assertNull(codes.isrcFor("unknown|someone|180") { asked.incrementAndGet(); null })
        assertEquals(1, asked.get())
    }

    /**
     * Qobuz's package asks for deferredPreview@1: its search rows carry a placeholder sample link the host may resolve later.
     * Cosmotune never plays a row's sample (it streams the whole recording), so the feature is accepted and the package runs.
     */
    @Test fun aPackageAskingForDeferredPreviewsStillSearches() = runBlocking<Unit> {
        val script = "registerExtension({searchTracks:function(q){return [{id:'1',name:q,artists:'A',duration_ms:1000,preview_url:'mornye-preview:fixture/1'}];}});"
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
            manager.trust(manager.inspect { packageBytes("previews", script, "\"deferredPreview@1\"").inputStream() })
            assertEquals("A song", manager.search("previews", "A song").single().title)
        }
    }

    /**
     * Download-only packages (Tidal's, Amazon's) fetch a whole lossless file before it can play, which can take a minute.
     * Two of those running at once must not leave every other package's search waiting behind them.
     */
    @Test fun twoSlowPackagesDoNotHoldUpAThirdOnesSearch() = runBlocking<Unit> {
        val slow = "registerExtension({searchTracks:function(q){utils.sleep(4000);return [];}});"
        val quick = "registerExtension({searchTracks:function(q){return [{id:'1',name:q,artists:'A',duration_ms:1000}];}});"
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
            for ((name, script) in listOf("slow-one" to slow, "slow-two" to slow, "quick" to quick))
                manager.trust(manager.inspect { packageBytes(name, script).inputStream() })
            coroutineScope {
                launch { manager.search("slow-one", "x") }
                launch { manager.search("slow-two", "x") }
                delay(500)
                val started = System.nanoTime()
                assertEquals("y", manager.search("quick", "y").single().title)
                val tookMs = (System.nanoTime() - started) / 1_000_000
                assertTrue(tookMs < 2_500, "the quick search waited $tookMs ms")
            }
        }
    }
}
