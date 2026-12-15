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
    @get:Rule val temporary = TemporaryFolder()

    private fun packageBytes(name: String, script: String, features: String = ""): ByteArray = ByteArrayOutputStream().use { output ->
        val manifest = """{"name":"$name","version":"1.0.0","type":["metadata_provider","download_provider"],"permissions":{"network":[],"storage":true},"requiredRuntimeFeatures":[$features]}"""
        ZipOutputStream(output).use { zip -> listOf("manifest.json" to manifest, "index.js" to script).forEach { (entry, value) ->
            zip.putNextEntry(ZipEntry(entry)); zip.write(value.toByteArray()); zip.closeEntry()
        } }
        output.toByteArray()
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
