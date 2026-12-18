package com.cosmotune.music

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.sources.*
import com.cosmotune.providers.ProviderHub
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise QuickJS rejections in the Android playback resolver without making network requests. */
@RunWith(AndroidJUnit4::class)
class ProviderPlaybackFailureTest {
    private val target = TrackMatcher.Target("Blinding Lights", "The Weeknd", durationSec = 200, recordingIsrc = "USUG11904206")

    @Test fun rejectedRecordingLookupLeavesOtherPlaybackOffersAvailable() = withRejectingPackage { broken ->
        val result = SourceResolver.bestAcross(listOf(broken, healthy), target, StreamRequest.Lossless, waitForAll = true)
        assertSame(healthy, result?.first)
        assertEquals("https://example.org/healthy.flac", result?.second?.url)
        val offers = AudioSourceComparisons.state.value.getValue(AudioSourceComparisons.key(target)).offers.associateBy { it.id }
        assertEquals(AudioSourceComparisons.Status.SERVICE_UNAVAILABLE, offers.getValue(broken.configId).status)
        assertEquals(AudioSourceComparisons.Status.AVAILABLE, offers.getValue(healthy.configId).status)
    }

    @Test fun rejectedRecordingLookupAloneReturnsNoOffer() = withRejectingPackage { broken ->
        assertNull(SourceResolver.bestAcross(listOf(broken), target, StreamRequest.Lossless))
    }

    @Test fun rejectedPinnedStreamReturnsUnavailable() = withRejectingPackage { broken ->
        assertNull(SourceResolver.resolve(broken.configId, "fixture-track", target))
    }

    @Test fun workingPinnedStreamKeepsItsSourceAndFormat() = withRejectingPackage { source ->
        val result = SourceResolver.resolve(source.configId, "available", target)
        assertEquals(source.configId, result?.sourceConfigId)
        assertEquals("aac", result?.format?.codec)
        assertEquals(200, result?.durationSec)
    }

    private val healthy = object : MusicSource {
        override val configId = "fixture-healthy"
        override val displayName = "Healthy"
        override val kind = SourceKind.ADDON
        override suspend fun health() = SourceHealth.Ok()
        override suspend fun search(query: String, limit: Int, waitForAll: Boolean, request: StreamRequest?) =
            listOf(Song(videoId = "fixture-track", title = "Blinding Lights", artist = "The Weeknd",
                thumbnailUrl = null, durationText = "3:20"))
        override suspend fun stream(trackId: String, request: StreamRequest) =
            SourceStream(url = "https://example.org/healthy.flac", format = StreamFormat("flac", kbps = 945))
    }

    private fun withRejectingPackage(test: suspend (PackageMusicSource) -> Unit) = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "provider-playback-${UUID.randomUUID()}")
        try {
            ProviderHub.configure(root, force = true)
            val manager = withTimeout(15_000) { ProviderHub.state.first { !it.loading }.manager!! }
            val install = manager.trust(manager.inspect { rejectingPackage().inputStream() })
            withTimeout(15_000) { test(PackageMusicSource(install)) }
        } finally {
            ProviderHub.configure(File(context.filesDir, "providers"), force = true, cache = File(context.cacheDir, "provider-artwork"))
            withTimeout(15_000) { ProviderHub.state.first { !it.loading } }
            root.deleteRecursively()
        }
    }

    private fun rejectingPackage(): ByteArray {
        val manifest = """{"name":"rejected","version":"1.0.0","type":["metadata_provider","download_provider"],"permissions":{"network":["example.org"],"storage":true}}"""
        val script = """
            registerExtension({
                searchTracks: function() { return []; },
                checkAvailability: function() { return Promise.reject(new Error('HTTP 503 fixture unavailable')); },
                getDownloadUrl: function(id) {
                    if (id === 'available') return {url:'https://example.org/fixture.m4a', audio_codec:'aac',
                        quality:'64kbps', track:{duration_ms:200000}};
                    return Promise.reject(new Error('HTTP 503 stream unavailable'));
                }
            });
        """.trimIndent()
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((name, body) in listOf("manifest.json" to manifest, "index.js" to script)) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
