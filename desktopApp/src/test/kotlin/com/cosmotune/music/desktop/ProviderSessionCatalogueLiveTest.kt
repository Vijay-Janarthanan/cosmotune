package com.cosmotune.music.desktop

import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.durationMillis
import com.cosmotune.music.data.sources.TrackMatcher
import com.cosmotune.providers.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Explicit, Windows-only catalogue diagnosis. The provider host uses its normal credential storage
 * on a disposable copy. No player, media URL, interactive verification, library sync or downloads.
 * Only package IDs, public test case labels, result counts, status codes and match flags are logged.
 */
class ProviderSessionCatalogueLiveTest {
    private fun target(title: String, artist: String, album: String, length: String) =
        Song("catalogue-probe", title, artist, null, durationText = length, albumName = album, fromAutoplay = false)

    private val recordings = listOf(
        target("Ayyo Ayyo", "Srikanth Deva, Udit Narayan & Pop Shalini", "M. Kumaran S/O Mahalakshmi", "5:47"),
        target("Dekho Na", "Sonu Nigam & Sunidhi Chauhan", "Fanaa", "5:22"),
        target("Dekho Na", "Alka Yagnik & Udit Narayan", "Swades", "5:47"),
        target("Ilaya Nila", "Ilaiyaraaja & S.P. Balasubrahmanyam", "Payanangal Mudivathillai", "4:40"),
        target("Mazhai Nindra", "Vidyasagar & Kalyani Pradeep", "Raman Thediya Seethai", "4:48"),
        target("One More Time", "Daft Punk", "Discovery", "5:20"),
    )

    @Test(timeout = 540_000) fun deployedCatalogues() = runBlocking {
        assumeTrue(System.getenv("COSMOTUNE_SESSION_CATALOGUE") == "1" && DesktopPlatform.isWindows)
        val source = File(requireNotNull(System.getenv("APPDATA")), "Cosmotune/providers").canonicalFile
        val archives = File(requireNotNull(System.getenv("COSMOTUNE_REVIEWED_PACKAGES")))
        val log = File("../build/session-catalogue/results.txt").canonicalFile
        log.parentFile.mkdirs()
        log.writeText("")
        val temp = Files.createTempDirectory("cosmotune-catalogue-").toFile().canonicalFile
        check(temp != source && temp.name.startsWith("cosmotune-catalogue-"))
        val statuses = CopyOnWriteArrayList<Int>()
        val events = CopyOnWriteArrayList<String>()
        val codes = RecordingCodes()
        val seeded = mutableSetOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val path = req.url.encodedPath.lowercase()
            if (!req.url.isHttps || req.method !in setOf("GET", "POST", "HEAD") ||
                Regex("""/(?:stream|downloads?|playback|manifest|audio|videoplayback|playurl|media)(?:/|$)|\.(?:mp3|flac|m4a|m3u8|mpd|ogg|opus|webm)$""").containsMatchIn(path)) {
                statuses.add(-1)
                throw IOException("Outside catalogue scope")
            }
            val response = chain.proceed(req)
            statuses.add(response.code)
            val endpoint = when {
                req.url.host == "api.deezer.com" -> "deezer"
                req.url.host.endsWith("spotify.com") -> req.url.host.substringBefore(".")
                req.url.host == "api.zarz.moe" -> "operator"
                path.endsWith("showsearch") -> "amazon-search"
                else -> "catalogue"
            }
            val body = if (endpoint in setOf("amazon-search", "deezer") || response.code >= 400)
                response.peekBody(12_288).string().lowercase() else ""
            val shape = when {
                "verification_required" in body -> "verify"
                "serviceerror" in body || "service error" in body -> "service"
                "country" in body && "error" in body -> "region"
                "geolocation" in body -> "region"
                "invalid_client" in body -> "client"
                "invalid_grant" in body -> "grant"
                "invalid_request" in body -> "request"
                "captcha" in body -> "challenge"
                "error" in body -> "error"
                "\"data\"" in body -> "data"
                "\"methods\"" in body -> "methods"
                else -> "other"
            }
            events += "$endpoint-${response.code}-$shape"
            if (response.body.contentType()?.type in setOf("audio", "video")) {
                response.close()
                throw IOException("Unexpected response type")
            }
            response
        }.build()
        try {
            val existing = File(temp, "profile").apply { mkdirs() }
            File(source, "providers.json").copyTo(File(existing, "providers.json"))
            val store = ProviderStore(existing)
            check(store.recoveryMessage == null) { "Profile could not be opened" }
            val isolated = ProviderStore(File(temp, "fresh"))
            val live = ProviderManager(store, httpClient = client)
            val unsigned = ProviderManager(isolated, httpClient = client)
            live.use { unsigned.use {
                for ((name, pin) in MornyeCatalogue.reviewed.entries.sortedBy { it.key !in setOf("apple-music", "tidal-web") }) {
                    val current = store.state.value.installed.find { it.manifest.name == name }
                    val manager = if (current == null) unsigned else live
                    val install = if (current == null) {
                        val review = unsigned.inspect { File(archives, pin.downloadUrl.substringAfterLast('/')).inputStream() }
                        check(review.sha256 == pin.sha256 && review.manifest.name == name)
                        unsigned.trust(review, MornyeCatalogue.address)
                    } else {
                        check(current.sha256 == pin.sha256 && current.manifest.version == pin.version) { "Unreviewed package: $name" }
                        val relative = "packages/${pin.sha256}.sflx"
                        File(source, relative).copyTo(File(existing, relative))
                        current
                    }
                    val before = providerAccessState(install, manager.store.state.value.auth[name])
                    log.appendText("PROFILE $name ${install.manifest.version} ${if (current == null) "TEMP" else "EXISTING"} $before\n")
                    val snapshot = manager.store.state.value
                    log.appendText("STATE $name auth=${!snapshot.auth[name].isNullOrEmpty()} credentials=${!snapshot.credentials[name].isNullOrEmpty()} cookies=${!snapshot.cookies[name].isNullOrEmpty()}\n")
                    if (!install.enabled) continue
                    for ((index, song) in recordings.withIndex()) {
                        statuses.clear()
                        events.clear()
                        val matches = arrayListOf<Song>()
                        var result = "SEARCH"
                        var confirmed: Song? = null
                        var deltaMs: Long? = null
                        var verifiedIsrc = false
                        val wanted = TrackMatcher.targetOf(song)
                        val key = RecordingCodes.key(wanted.title, wanted.artist, wanted.durationSec, wanted.album)
                        fun desktopChoice() = confirmed?.takeIf { DesktopTrackMatcher.withinSeconds(it, song, 2) }
                            ?: DesktopTrackMatcher.ranked(matches, song).firstOrNull {
                            DesktopTrackMatcher.withinSeconds(it, song, 2)
                        }
                        fun sharedChoice() = confirmed?.takeIf { TrackMatcher.withinSeconds(it, wanted, 2) }
                            ?: TrackMatcher.ranked(matches, wanted).firstOrNull {
                            TrackMatcher.withinSeconds(it, wanted, 2)
                        }
                        try {
                            withTimeout(24_000L) {
                                val code = if (key in seeded) codes.isrcFor(key) { null } else null
                                if (code != null && name in setOf("amazon", "deezer")) {
                                    val byCode = manager.byIsrc(name, code, song.title, song.artist, song.durationMillis(), song.albumName)
                                    if (byCode != null) {
                                        result = if (byCode.raw.keys == setOf("isrc")) "ISRC_ID_ONLY" else "ISRC_DETAILS"
                                        if (result == "ISRC_DETAILS") {
                                            val metadata = byCode.song()
                                            deltaMs = byCode.durationMs?.minus(song.durationMillis())
                                            verifiedIsrc = metadata.recordingIsrc == code
                                            // An exact code goes through the real resolvers' duration gate,
                                            // without a second fuzzy title or artist search.
                                            if (verifiedIsrc) confirmed = metadata
                                            matches += metadata
                                        }
                                        if (desktopChoice() != null && sharedChoice() != null) return@withTimeout
                                    }
                                }
                                for (query in DesktopTrackMatcher.queries(song)) {
                                    matches += manager.search(name, query, 25).map { it.song() }
                                    if (desktopChoice() != null && sharedChoice() != null || 429 in statuses) break
                                }
                            }
                        } catch (_: TimeoutCancellationException) {
                            result = "TIMEOUT"
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            result = e.javaClass.simpleName
                        }
                        val desktop = desktopChoice()
                        val shared = sharedChoice()
                        val code = shared?.recordingIsrc ?: desktop?.recordingIsrc
                        if (code != null && name in setOf("apple-music", "tidal-web") && seeded.add(key)) {
                            codes.remember(key, code)
                        }
                        val sessionRejected = manager.errors.value[name]?.contains("session (HTTP 400)") == true
                        log.appendText("META $name $index code=${code != null} rejected=$sessionRejected verified=$verifiedIsrc deltaMs=$deltaMs ${events.distinct().joinToString(",")}\n")
                        val sameTitle = matches.count { it.title.contains(song.title, true) }
                        val after = providerAccessState(install, manager.store.state.value.auth[name])
                        fun summary(winner: Song?): String {
                            if (winner == null) return "none"
                            val album = winner.albumName?.contains(requireNotNull(song.albumName), true) == true
                            val length = DesktopTrackMatcher.withinSeconds(winner, song, 2)
                            return "match-${if (album) "album" else "other"}-${if (length) "time" else "check"}"
                        }
                        log.appendText("RESULT $name $index $result ${matches.size} $sameTitle ${summary(desktop)} ${summary(shared)} $after ${statuses.distinct().joinToString(",")}\n")
                        if (429 in statuses || result !in setOf("SEARCH", "ISRC_ID_ONLY", "ISRC_DETAILS") && matches.isEmpty()) break
                        delay(300)
                    }
                }
            } }
            check(log.readLines().count { it.startsWith("PROFILE ") } == 8)
            check(log.readLines().any { it.startsWith("RESULT ") && it.contains("match-") })
        } finally {
            // Only the directory allocated above, including the transient encrypted profile.
            check(temp.canonicalFile == temp && temp.parentFile == File(System.getProperty("java.io.tmpdir")).canonicalFile)
            temp.walkTopDown().filter { it.isFile }.forEach { it.setWritable(true, true) }
            check(temp.deleteRecursively())
        }
    }
}
