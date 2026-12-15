package com.cosmotune.providers

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

/**
 * The packages' own host app asks `checkAvailability(isrc, title, artist, options)` with the song's length and details in
 * `options`, and hands the `prepared_context` it answers to `download` as `options.preparedContext`, so the package does not
 * look the recording up a second time. Cosmotune follows the same contract.
 */
class ProviderAvailabilityContextTest {
    @get:Rule val temporary = TemporaryFolder()

    private val audio = ByteArray(60_000) { (it % 251).toByte() }.also { "fLaC".toByteArray().copyInto(it) }

    private fun packageBytes(): ByteArray = ByteArrayOutputStream().use { output ->
        val manifest = """{"name":"catalogue","version":"1.0.0","type":["metadata_provider","download_provider"],
            "permissions":{"network":[],"file":true},"qualityOptions":[{"id":"LOSSLESS","label":"FLAC","kind":"lossless"}]}"""
        val encoded = Base64.getEncoder().encodeToString(audio)
        val script = """
            registerExtension({
              searchTracks:function(){return [];},
              checkAvailability:function(isrc,title,artist,options){
                if(!options || options.duration_ms!==200000 || !options.track || options.track.name!=='Song' ||
                   options.track.isrc!=='USUG11904206')return {available:false,reason:'no details'};
                return {available:true,track_id:'track',prepared_context:{web_metadata:{marker:'from-availability'}}};
              },
              getTrack:function(id){return {id:id,name:'Song',artists:'Singer',duration_ms:200000,isrc:'USUG11904206'};},
              download:function(trackId,quality,outputPath,onProgress,options){
                var prepared=options && options.preparedContext;
                if(!prepared || !prepared.web_metadata || !prepared.host_track || prepared.host_track.id!=='track')
                  return {success:false,error_message:'no prepared context',error_type:'api_error'};
                var path=outputPath.replace(/\.[^.]+$/,'.flac');
                file.writeBytes(path,'$encoded');
                return {success:true,file_path:path};
              }
            });
        """.trimIndent()
        ZipOutputStream(output).use { zip -> listOf("manifest.json" to manifest, "index.js" to script).forEach { (name, value) ->
            zip.putNextEntry(ZipEntry(name)); zip.write(value.toByteArray()); zip.closeEntry()
        } }
        output.toByteArray()
    }

    @Test fun theLookupSendsTheSongsDetailsAndTheDownloadGetsItsPreparedAnswer() = runBlocking<Unit> {
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
            manager.trust(manager.inspect { packageBytes().inputStream() })
            val found = assertNotNull(manager.byIsrc("catalogue", "USUG11904206", "Song", "Singer", durationMs = 200_000L))
            assertEquals("track", found.id)
            assertEquals("flac", manager.stream("catalogue", "track", lossless = true).codec)
        }
    }
}
