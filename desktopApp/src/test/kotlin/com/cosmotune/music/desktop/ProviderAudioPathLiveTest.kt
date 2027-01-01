package com.cosmotune.music.desktop

import com.cosmotune.providers.*
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Explicit Windows playback check. Only the CC0 recordings identified below.
 * https://freemusicarchive.org/music/Kimiko_Ishizaka/The_Open_Goldberg_Variations
 * https://kimikoishizaka.bandcamp.com/album/bach-well-tempered-clavier-book-1
 * https://freemusicarchive.org/music/play-house/single/play-techno/
 * No alternate artists, arbitrary URLs, user queue, downloads to the library or system volume changes.
 */
class ProviderAudioPathLiveTest {
    private val query = "Kimiko Ishizaka Goldberg Aria"
    private val trackTitle = "Goldberg Variations, BWV 988: Aria"
    private val album = "Bach: Goldberg Variations, BWV 988 (The Open Goldberg Variations)"
    private val performer = "Kimiko Ishizaka"
    private fun openElectronic(track: ProviderTrack): Boolean =
        track.provider in setOf("beatport", "qobuz-web", "deezer") && track.artist.equals("Play House", true) &&
            track.title.removeSuffix(" (Original Mix)").equals("Play Techno", true) &&
            track.album.orEmpty().equals("Play Techno", true) && track.durationMs?.let { it in 213_000..215_000 } == true

    private fun openVariation(track: ProviderTrack): Boolean {
        val title = track.title.lowercase(Locale.ROOT)
        return track.artist.contains(performer, true) &&
            track.album.orEmpty().contains("open goldberg variations", true) &&
            !track.album.orEmpty().contains("remaster", true) && "remaster" !in title &&
            Regex("""\bvariatio(?:n)?\s+(?:1|i)\b""").containsMatchIn(title) &&
            track.durationMs?.let { it in 113_000..117_000 } == true
    }
    private fun openPrelude(track: ProviderTrack): Boolean {
        val release = track.album.orEmpty().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ")
        val title = track.title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ")
        return track.provider in setOf("tidal-web", "deezer", "qobuz-web") && track.artist.contains(performer, true) &&
            "well tempered clavier" in release && ("book 1" in release || "book i" in release) &&
            "remaster" !in release && "remaster" !in title && "prelude" in title &&
            (("846" in title || "no 1 in c major" in title) &&
                track.durationMs?.let { it in 160_000..164_000 } == true ||
                "858" in title && "13" in title &&
                track.durationMs?.let { it in 98_000..102_000 } == true)
    }
    private suspend fun originalOnTidal(
        manager: ProviderManager, candidates: List<ProviderTrack>, code: String?, note: (String) -> Unit,
    ): ProviderTrack? {
        val key = candidates.asSequence().flatMap { it.artists.asSequence() }
            .filter { it.name.equals(performer, true) }
            .mapNotNull { it.browseId?.let(ProviderBrowseKey::parse) }
            .firstOrNull { it.kind == "artist" && it.provider == "tidal-web" } ?: return null
        val artist = manager.catalogue(key)
        if (!artist.title.equals(performer, true)) return null
        val albums = artist.collections.filter {
            val title = it.title.lowercase(Locale.ROOT)
            it.key.kind == "album" && "remaster" !in title &&
                ("open goldberg variations" in title || "tempered clavier" in title)
        }
        note("ARTIST releases=${artist.collections.size} originalAlbums=${albums.size}")
        for (album in albums.take(3)) {
            val page = manager.catalogue(album.key)
            val name = page.title.filter { it.isLetterOrDigit() || it in " -():," }.take(92)
            note("ALBUM release=$name tracks=${page.tracks.size}")
            for (t in page.tracks.take(2)) {
                val title = t.title.filter { it.isLetterOrDigit() || it in " -():," }.take(93)
                note("INDEX title=$title duration=${t.durationMs} byArtist=${t.artist.contains(performer, true)} album=${t.album == page.title} source=${t.provider.safeLabel()} approved=${openPrelude(t)}")
            }
            val track = page.tracks.firstOrNull { eligible(it, code) || openPrelude(it) }
            if (track != null) return track
        }
        return null
    }
    private fun eligible(track: ProviderTrack, approvedCode: String? = null): Boolean {
        val title = track.title.trim().lowercase(Locale.ROOT)
        val original = track.album.orEmpty().contains("open goldberg variations", true)
        val official = track.provider == "ytmusic-spotiflac" && track.id.substringAfterLast(':') == "Rsm98TqDpHw"
        val exact = approvedCode != null && approvedCode == track.song().recordingIsrc
        if ("remaster" in title || track.album.orEmpty().contains("remaster", true)) return false
        return (original || official || exact) && track.artist.contains(performer, true) &&
            Regex("""\baria\b""").containsMatchIn(title) && "da capo" !in title &&
            (track.durationMs?.let { it in 297_000..301_000 } ?: official)
    }

    private fun String?.safeLabel() = this?.takeIf { it.matches(Regex("[A-Za-z0-9_+ .()-]{1,42}")) }
        ?.replace(' ', '_') ?: "unknown"

    private suspend fun authorize(manager: ProviderManager, pkg: ProviderInstall, note: (String) -> Unit): Boolean {
        val name = pkg.manifest.name
        fun state() = providerAccessState(pkg, manager.store.state.value.auth[name])
        if (state() == ProviderAccessState.CONNECTED || manager.verifyProviderAccess(name)) {
            note("SESSION verified=true existing=true")
            return true
        }
        val target = manager.verificationTarget(name)
        val uri = URI(target.url)
        check(target.signed && target.packageHash == pkg.sha256 && uri.scheme == "https" &&
            uri.rawAuthority == "api.zarz.moe" && uri.rawPath == "/v2/challenge" && uri.fragment == null)
        val callback = URI(target.callback)
        check(callback.scheme == "http" && callback.host == "127.0.0.1" && callback.port in 1024..65535)
        manager.prepareBrowserAuthentication(name).use { lease ->
            check(lease.automaticCallback && lease.url == target.url)
            val failure = java.util.concurrent.atomic.AtomicBoolean()
            val host = requireNotNull(DesktopProviderSignInPage.open(manager, name, target, { failure.set(true) }))
            host.use {
                note("BROWSER opened=true callback=true operatorWindow=true")
                while (System.currentTimeMillis() < target.expiresAt + 15_000L) {
                    if (state() == ProviderAccessState.CONNECTED) {
                        note("SESSION verified=true existing=false")
                        delay(1400)
                        return true
                    }
                    if (failure.get()) break
                    delay(250)
                }
                note("SESSION verified=false exchangeFailed=${failure.get()}")
                return false
            }
        }
    }

    @Test(timeout = 2_400_000) fun playOpenRecording() = runBlocking<Unit> {
        assumeTrue(DesktopPlatform.isWindows && System.getenv("COSMOTUNE_PLAY_OPEN_RECORDING") == "1")
        val source = File(requireNotNull(System.getenv("APPDATA")), "Cosmotune/providers").canonicalFile
        val packages = File(requireNotNull(System.getenv("COSMOTUNE_REVIEWED_PACKAGES")))
        val log = File("../build/session-audio/results.txt").canonicalFile
        log.parentFile.mkdirs()
        log.writeText("")
        val httpEvents = CopyOnWriteArrayList<String>()
        val client = com.cosmotune.music.data.Http.client.newBuilder().addInterceptor { chain ->
            val media = chain.request().header("Accept-Encoding") == "identity"
            val sent = System.nanoTime()
            val response = try { chain.proceed(chain.request()) }
            catch (e: java.io.IOException) {
                httpEvents += (if (media) "audio" else "request") + "-${e.javaClass.simpleName.safeLabel()}"
                throw e
            }
            val headerMs = (System.nanoTime() - sent) / 1_000_000
            if (media) {
                httpEvents += "audio-${response.code}-${headerMs}ms"
            }
            val service = when (chain.request().url.host) {
                "api.zarz.moe" -> "operator"
                "clienttoken.spotify.com" -> "spotify-client"
                else -> "provider"
            }
            if (response.code >= 400 || service != "provider") {
                val kind = if (chain.request().header("X-Mornye-Device-Proof") != null) "device" else service
                httpEvents += "$kind-${response.code}"
                if (service == "operator" && chain.request().url.encodedPath.startsWith("/v2/")) {
                    val route = when {
                        chain.request().url.encodedPath == "/v2/tickets" -> "ticket"
                        chain.request().url.encodedPath.contains("/status/") -> "poll"
                        chain.request().url.encodedPath.contains("/dl/") -> "resolve"
                        else -> "metadata"
                    }
                    val hints = if (response.header("Content-Type").orEmpty().contains("json", true)) {
                        val text = response.peekBody(16384L).string().lowercase(Locale.ROOT)
                        listOf("provider_unavailable","still_preparing","ready","pending","queue","unavailable",
                            "error","busy","timeout","quality","unsupported","invalid","expired","not found","not_found",
                            "failed","retry","missing","format","subscription","requires","supporter","not available",
                            "not_allowed","track_id","track id","region","country","no access","denied","quota","limit",
                            "rate_limited","expired_stream","not supported","codec","direct_stream","alac","aac",
                            "descriptor","stream_url","manifest","invalid_url","bad request","bad_request","deprecated",
                            "same_operation","v2_busy","temporary","internal","upstream","unreachable","qobuz","deezer",
                            "not streamable","unplayable","resource","no stream","failed to","unable to",
                            "preparation","download failed","stream","account","entitlement","catalogue","track",
                            "invalid_argument","not eligible","premium","not available","preview","try again","forbidden")
                            .filter { it in text }.take(9).joinToString("+") { it.replace(" ", "_") }
                    } else "nonjson"
                    httpEvents += "$route-${response.code}-$hints-${headerMs}ms"
                }
                if (kind == "device") response.headers.getDate("Date")?.let {
                    httpEvents += "timeDeltaSec-${(response.receivedResponseAtMillis - it.time) / 1000}"
                }
            }
            response
        }.build()
        val temp = Files.createTempDirectory("cosmotune-cc0-").toFile().canonicalFile
        check(temp != source && temp.name.startsWith("cosmotune-cc0-"))
        val interactive = System.getenv("COSMOTUNE_VERIFY_PACKAGES") == "1"
        val snapshot = System.getenv("COSMOTUNE_CHECK_ID")?.let { id ->
            check(id.matches(Regex("[a-f0-9]{32}")))
            File(temp.parentFile, "cosmotune-check-$id").apply {
                check((isDirectory || mkdir()) && canonicalFile == absoluteFile && !Files.isSymbolicLink(toPath()))
            }
        }
        fun saved(label: String) = snapshot?.let { File(it, "$label.bin") }
        fun checkpoint(root: File) {
            val to = saved(root.name) ?: return
            val from = File(root, "providers.json")
            if (from.exists()) {
                val part = Files.createTempFile(to.parentFile.toPath(), "protected", ".part")
                Files.copy(from.toPath(), part, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                Files.move(part, to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
        }
        val previous = ProviderMediaTools.installed
        try {
            ProviderMediaTools.installed = DesktopProviderMediaTools
            val root = File(temp, "profile").apply { mkdirs() }
            (saved("profile")?.takeIf { it.isFile } ?: File(source, "providers.json")).copyTo(File(root, "providers.json"))
            val store = ProviderStore(root)
            check(store.recoveryMessage == null)
            val freshRoot = File(temp, "fresh").apply { mkdirs() }
            saved("fresh")?.takeIf { it.isFile }?.copyTo(File(freshRoot, "providers.json"))
            val fresh = ProviderStore(freshRoot)
            check(fresh.recoveryMessage == null)
            var isrc: String? = null
            var variationIsrc: String? = null
            val order = listOf("apple-music", "tidal-web", "amazon", "deezer", "ytmusic-spotiflac", "spotify-web", "qobuz-web", "beatport")
            val only = System.getenv("COSMOTUNE_AUDIO_CHECK_PACKAGES")?.split(',')?.toSet().orEmpty()
            require(only.all { it in order })
            val selected = order.filter { only.isEmpty() || it in only }
            var played = 0
            val missingPrompts = mutableListOf<String>()
            val errors = mutableListOf<String>()
            ProviderManager(store, httpClient = client).use { live ->
                ProviderManager(fresh, httpClient = client).use { isolated ->
                    if (interactive) {
                        for (name in listOf("qobuz-web", "apple-music", "amazon", "deezer", "tidal-web", "beatport").filter { it in selected }) {
                            val pin = MornyeCatalogue.reviewed.getValue(name)
                            val existing = store.state.value.installed.find { it.manifest.name == name }
                            val manager = if (existing == null) isolated else live
                            val archive = File(packages, pin.downloadUrl.substringAfterLast('/'))
                            val reviewed = manager.inspect { archive.inputStream() }
                            check(reviewed.sha256 == pin.sha256 && reviewed.manifest.name == name)
                            val pkg = existing ?: fresh.state.value.installed.find { it.manifest.name == name }
                            val current = if (pkg == null) manager.trust(reviewed, MornyeCatalogue.address) else {
                                manager.discard(reviewed)
                                check(pkg.sha256 == pin.sha256 && pkg.manifest.version == pin.version)
                                archive.copyTo(File(manager.store.root, "packages/${pin.sha256}.sflx"), overwrite = true)
                                pkg
                            }
                            check(current.enabled && current.manifest.signedSession != null)
                            fun record(s: String) { log.appendText("$name $s\n") }
                            httpEvents.clear()
                            record("AUTH preparing=true")
                            val verified = try { authorize(manager, current, ::record) }
                            catch (e: CancellationException) { throw e }
                            catch (e: Exception) {
                                record("AUTH error=${e.javaClass.simpleName.safeLabel()} trace=" + e.stackTrace.filter { it.className.startsWith("com.cosmotune.") }.take(3).joinToString(",") { "${it.fileName}-${it.lineNumber}" })
                                false
                            }
                            record("AUTH verified=$verified http=${httpEvents.distinct().take(10).joinToString(",")}")
                            if (verified) checkpoint(manager.store.root)
                            else if (httpEvents.isEmpty() || httpEvents.none { it.startsWith("operator-4") }) break
                        }
                    }
                    for (name in selected) {
                        httpEvents.clear()
                        val pin = MornyeCatalogue.reviewed.getValue(name)
                        val installed = store.state.value.installed.find { it.manifest.name == name }
                        val manager = if (installed == null) isolated else live
                        val pkg = if (installed == null) {
                            val reviewed = isolated.inspect { File(packages, pin.downloadUrl.substringAfterLast('/')).inputStream() }
                            check(reviewed.sha256 == pin.sha256 && reviewed.manifest.name == name)
                            fresh.state.value.installed.find { it.manifest.name == name }?.also {
                                isolated.discard(reviewed)
                                check(it.sha256 == pin.sha256)
                                File(packages, pin.downloadUrl.substringAfterLast('/')).copyTo(
                                    File(freshRoot, "packages/${pin.sha256}.sflx"), overwrite = true)
                            } ?: isolated.trust(reviewed, MornyeCatalogue.address)
                        } else {
                            check(installed.sha256 == pin.sha256 && installed.manifest.version == pin.version)
                            val path = "packages/${pin.sha256}.sflx"
                            File(source, path).copyTo(File(root, path), overwrite = true)
                            installed
                        }
                        fun note(s: String) { log.appendText("$name $s\n") }
                        fun access() = providerAccessState(pkg, manager.store.state.value.auth[name])
                        val music = "download_provider" in pkg.manifest.type
                        note("START version=${pin.version} existing=${installed != null} state=${access()} audio=$music")
                        if (!pkg.enabled) { note("END status=DISABLED"); continue }
                        if (interactive && pkg.manifest.signedSession != null && access() != ProviderAccessState.CONNECTED) {
                            note("END status=VERIFY")
                            continue
                        }
                        var stage = "SEARCH"
                        var status = "UNAVAILABLE"
                        try {
                            if (name in setOf("beatport", "qobuz-web") && System.getenv("COSMOTUNE_CHECK_DEVICE_PROMPT") == "1") {
                                stage = "ACCESS"
                                if (!manager.verifyProviderAccess(name)) {
                                    val target = manager.verificationTarget(name)
                                    check(target.signed && target.url.startsWith("https://api.zarz.moe/v2/challenge?"))
                                    note("CHECK challenge=true bound=${httpEvents.any { it == "device-200" }}")
                                    status = "VERIFY"
                                    continue
                                }
                                stage = "SEARCH"
                            }
                            val rows = mutableListOf<ProviderTrack>()
                            val row = withTimeout(52_000L) {
                                val code = isrc
                                val danceOnly = name in setOf("qobuz-web", "deezer") &&
                                    System.getenv("COSMOTUNE_ALTERNATE_OPEN_RECORDING") == "3"
                                if (name == "beatport" || danceOnly) {
                                    // Use a genre present in the dance catalogue. Never substitute a remix or namesake.
                                    val found = manager.search(name, "Play Techno Play House", 25)
                                    rows += found
                                    note("ELECTRONIC rows=${found.size} original=${found.count(::openElectronic)}")
                                    found.firstOrNull(::openElectronic)?.let { return@withTimeout it }
                                    if (danceOnly) return@withTimeout null
                                }
                                if (name in setOf("qobuz-web", "deezer") &&
                                    System.getenv("COSMOTUNE_ALTERNATE_OPEN_RECORDING") == "2") {
                                    val preludes = manager.search(name, "Kimiko Ishizaka Prelude BWV 846", 25)
                                    preludes.firstOrNull(::openPrelude)?.let {
                                        note("ALTERNATE title=" + if ("858" in it.title) "BWV858-Prelude" else "BWV846-Prelude")
                                        return@withTimeout it
                                    }
                                    note("PRELUDE rows=${preludes.size} exact=false")
                                }
                                if (name in setOf("qobuz-web", "apple-music", "deezer") &&
                                    System.getenv("COSMOTUNE_ALTERNATE_OPEN_RECORDING") == "1") {
                                    val variant = variationIsrc
                                    if (name == "deezer" && variant != null) {
                                        val detail = manager.byIsrc(name, variant,
                                            "Goldberg Variations, BWV 988: Variatio 1 a 1 Clav.", performer, 115000, album)
                                        if (detail != null && detail.song().recordingIsrc == variant && openVariation(detail)) {
                                            note("ALTERNATE variatio1=true isrc=true")
                                            return@withTimeout detail
                                        }
                                    }
                                    val alternatives = manager.search(name, "Kimiko Ishizaka Variatio 1 a 1 Clav", 25)
                                    val variation = alternatives.firstOrNull(::openVariation)
                                    note("ALTERNATE variatio1=${variation != null}")
                                    if (variation != null) return@withTimeout variation
                                }
                                if (code != null && name in setOf("amazon", "deezer")) {
                                    val exact = manager.byIsrc(name, code, trackTitle, performer, 299000, album)
                                    if (exact != null && exact.song().recordingIsrc == code && eligible(exact, code)) return@withTimeout exact
                                    note("ID found=${exact != null} complete=${exact?.raw?.size?.let { it > 1 } == true}" +
                                        " code=${exact?.song()?.recordingIsrc == code} duration=${exact?.durationMs}" +
                                        " artist=${exact?.artist?.contains(performer,true)} title=${exact?.title?.endsWith("Aria",true)}" +
                                        " album=${exact?.album?.contains("Open Goldberg",true)}")
                                }
                                if (name == "amazon") {
                                    val page = try {
                                        manager.catalogue(ProviderBrowseKey(name, "album", "B00GZKCNG8"))
                                    } catch (e: CancellationException) { throw e }
                                    catch (e: ProviderAccessRequiredException) { throw e }
                                    catch (_: Exception) { null }
                                    if (page != null && page.title.contains("Open Goldberg Variations", true)) {
                                        page.tracks.map { it.copy(album = page.title) }
                                            .firstOrNull { eligible(it, code) }?.let { return@withTimeout it }
                                    }
                                }
                                for (q in listOf(query, "Kimiko Ishizaka Aria", "Open Goldberg Variations Kimiko Ishizaka")) {
                                    rows += manager.search(name, q, 25)
                                    rows.firstOrNull { eligible(it, code) }?.let { return@withTimeout it }
                                    if (httpEvents.any { it.endsWith("-429") }) break
                                }
                                if (name == "tidal-web") {
                                    if (code != null) {
                                        val ref = manager.byIsrc(name, code, trackTitle, performer, 299000, album)
                                        val detail = ref?.let { manager.track(name, it.id) }
                                        if (detail != null && eligible(detail, code)) return@withTimeout detail
                                        note("ISRC found=${ref != null} verified=${detail != null}")
                                    }
                                    val candidates = rows.distinctBy { it.id }.filter {
                                        it.artist.contains(performer, true) && it.title.contains(Regex("""(?i)\baria\b""")) &&
                                            it.durationMs?.let { ms -> ms in 297000..301000 } == true
                                    }
                                    note("CANDIDATES count=${candidates.size}")
                                    for (t in candidates.take(3)) {
                                        val release = t.album?.filter { it.isLetterOrDigit() || it in " ():-" }?.take(98)
                                        note("RELEASE album=$release duration=${t.durationMs} hasCode=${t.song().recordingIsrc != null}")
                                        val detail = manager.track(name, t.id) ?: continue
                                        if (eligible(detail, code)) return@withTimeout detail
                                    }
                                    val alternate = manager.search(name, "Kimiko Ishizaka Prelude BWV 846", 25)
                                    val prelude = alternate.firstOrNull(::openPrelude)
                                    if (prelude != null) {
                                        note("ALTERNATE title=" + if ("858" in prelude.title) "BWV858-Prelude" else "BWV846-Prelude")
                                        return@withTimeout prelude
                                    }
                                    note("PRELUDE rows=${alternate.size} exact=false")
                                    try {
                                        originalOnTidal(manager, alternate + rows, code, ::note)?.let { return@withTimeout it }
                                    } catch (e: CancellationException) { throw e }
                                    catch (e: ProviderAccessRequiredException) { throw e }
                                    catch (e: IllegalArgumentException) { note("ARTIST unavailable=true") }
                                }
                                if (name == "ytmusic-spotiflac") {
                                    manager.track(name, "Rsm98TqDpHw")?.takeIf { eligible(it, code) }?.let { return@withTimeout it }
                                }
                                null
                            }
                            if (row == null) {
                                val artist = rows.filter { it.artist.contains(performer, true) }
                                note("MISS rows=${rows.size} artist=${artist.size} aria=${artist.count { it.title.contains("Aria", true) }} album=${artist.count { it.album.orEmpty().contains("Open Goldberg", true) }}")
                                status = "NO_MATCH"
                                if (name == "tidal-web" && System.getenv("COSMOTUNE_CHECK_DEVICE_PROMPT") == "1") {
                                    stage = "ACCESS"
                                    if (!manager.verifyProviderAccess(name)) {
                                        check(manager.verificationTarget(name).signed)
                                        note("CHECK challenge=true")
                                        status = "VERIFY"
                                    }
                                }
                                continue
                            }
                            check((eligible(row, isrc) || openPrelude(row) || openVariation(row) || openElectronic(row)) && row.provider == name)
                            if (isrc == null && eligible(row)) isrc = row.song().recordingIsrc
                            if (variationIsrc == null && openVariation(row)) variationIsrc = row.song().recordingIsrc
                            note("MATCH duration=${row.durationMs} code=${row.song().recordingIsrc != null} agrees=${isrc != null && row.song().recordingIsrc == isrc}")
                            if (!music) { status = "METADATA_ONLY"; continue }
                            stage = "RESOLVE"
                            val start = System.nanoTime()
                            val preferLossless = name != "apple-music" || System.getenv("COSMOTUNE_TRY_AAC") != "1"
                            note("REQUEST lossless=$preferLossless")
                            val stream = withTimeout(123_000L) {
                                if (name == "qobuz-web" && System.getenv("COSMOTUNE_CHECK_CD") == "1") {
                                    note("CD requested=LOSSLESS prepared=true")
                                    manager.stream(name, row.id, lossless = true, forDownload = true, providerQualityId = "LOSSLESS")
                                } else manager.stream(name, row.id, lossless = preferLossless)
                            }
                            note("OFFER codec=${stream.codec.safeLabel()} kbps=${stream.kbps} rate=${stream.sampleRateHz} depth=${stream.bitDepth} resolveMs=${(System.nanoTime()-start)/1_000_000} onDemand=${stream.onDemand}")
                            stage = "DECODE"
                            withContext(Dispatchers.IO) {
                                render(stream, ::note, start) { stage = it }
                            }
                            played++
                            status = "PLAYED"
                            if (name == "ytmusic-spotiflac") {
                                note("ARIA played=true")
                                stage = "VARIATION_SEARCH"
                                val variation = manager.search(name, "Kimiko Ishizaka Variatio 1 a 1 Clav", 25)
                                    .firstOrNull { it.id.substringAfterLast(':') == "T7J_MHLgRt4" }
                                    ?: manager.track(name, "T7J_MHLgRt4")
                                if (variation != null && variation.id.substringAfterLast(':') == "T7J_MHLgRt4" &&
                                    variation.artist.contains(performer, true) && variation.title.contains("Variatio 1", true) &&
                                    (variation.durationMs?.let { it in 113_000..117_000 } ?: true)) {
                                    note("VARIATION 1")
                                    stage = "VARIATION_RESOLVE"
                                    val next = withTimeout(123_000L) { manager.stream(name, variation.id, lossless = true) }
                                    withContext(Dispatchers.IO) { render(next, ::note) { stage = it } }
                                }
                            }
                        } catch (e: TimeoutCancellationException) {
                            status = "TIMEOUT"
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (stage == "ACCESS") missingPrompts += name
                            status = if (e is ProviderAccessRequiredException ||
                                e is ProviderVerificationException && e.httpStatus in setOf(401, 403, 428)) "VERIFY" else "FAILED"
                            val error = e as? ProviderResolutionException
                            if (e is ProviderVerificationException) {
                                val category = e.operatorCode?.takeIf { it in setOf("CLOCK_SKEW", "DEVICE_VERIFICATION_REQUIRED",
                                    "INVALID_SIGNATURE", "INVALID_DEVICE_PROOF", "DEVICE_PROOF_INVALID", "VERIFICATION_REQUIRED",
                                    "INVALID_RECEIPT", "INVALID_DEVICE", "DEVICE_NOT_ALLOWED", "ACCESS_DENIED", "FORBIDDEN") }
                                note("VERIFY status=${e.httpStatus} category=${category ?: "other"}")
                            }
                            note("PATH " + e.stackTrace.filter { it.className.startsWith("com.cosmotune.") }
                                .take(5).joinToString(",") { "${it.fileName}-${it.lineNumber}" })
                            note("ERROR type=${e.javaClass.simpleName.safeLabel()} api=${error?.hostApi.safeLabel()} failure=${error?.hostFailureKind.safeLabel()} reason=${error?.errorType.safeLabel()} http=${error?.httpStatus}")
                        } finally {
                            if (status in setOf("FAILED", "TIMEOUT", "UNAVAILABLE")) errors += name
                            val lookups = httpEvents.count { it.startsWith("resolve-") }
                            note("END status=$status stage=$stage state=${access()} lookups=$lookups http=${httpEvents.distinct().take(12).joinToString(",")}")
                        }
                    }
                }
            }
            val outcomes = log.readLines().filter { " END " in it }
            check(outcomes.size == selected.size)
            check(played > 0) { "No package delivered verified audio to the output device" }
            check(missingPrompts.isEmpty()) { "Could not initiate verification for ${missingPrompts.joinToString()}" }
            check(errors.isEmpty()) { "Provider checks failed for ${errors.joinToString()}" }
            val incomplete = outcomes.filter { "status=PLAYED " !in it && "status=METADATA_ONLY " !in it }
            check(incomplete.isEmpty()) { "Playback incomplete for ${incomplete.joinToString { it.substringBefore(' ') }}" }
        } finally {
            ProviderMediaTools.installed = previous
            check(temp.canonicalFile == temp && temp.parentFile == File(System.getProperty("java.io.tmpdir")).canonicalFile)
            temp.walkTopDown().filter { it.isFile }.forEach { it.setWritable(true, true) }
            check(temp.deleteRecursively())
        }
    }

    private fun render(stream: ProviderAudioStream, note: (String) -> Unit, resolveStart: Long = System.nanoTime(), stage: (String) -> Unit) {
        val decoder = DesktopAudioDecoder()
        val sink = DesktopAudioSink()
        try {
            decoder.open(stream.url, requested = DesktopPcmFormat(44_100, 2, 4, true)).getOrThrow()
            val input = requireNotNull(decoder.measuredFormat)
            val format = decoder.outputFormat
            note("INPUT codec=${input.codec.safeLabel()} kbps=${input.kbps} rate=${input.sampleRateHz} depth=${input.bitDepth} channels=${input.channels} durationMs=${decoder.durationUs?.div(1000)}")
            stage("OUTPUT")
            sink.gain = 0.10f
            val output = sink.open(format, systemFallback = true).getOrThrow()
            check(format.sampleRate == output.sampleRate && format.channels == output.channels)
            note("SINK api=${sink.outputApi.safeLabel()} rate=${output.sampleRate} channels=${output.channels} depth=${output.bytesPerSample * 8} float=${output.isFloat}")
            sink.resume()
            fun sample(seconds: Int, label: String) {
                val frames = format.sampleRate * seconds
                val count = frames * format.channels
                var written = 0
                var sum = 0.0
                var peak = 0f
                var clipped = 0
                var slowest = 0L
                val before = sink.framesPlayed()
                val start = System.nanoTime()
                while (written < count) {
                    val mark = System.nanoTime()
                    val block = decoder.readSamples() ?: break
                    slowest = max(slowest, (System.nanoTime() - mark) / 1_000_000)
                    val n = min(count - written, decoder.sampleCount)
                    check(n > 0)
                    for (i in 0 until n) {
                        val sample = block[i]
                        check(sample.isFinite())
                        peak = max(peak, abs(sample))
                        sum += sample.toDouble() * sample
                        if (abs(sample) >= 1f) clipped++
                        val edge = min(written + i, count - 1 - written - i) / format.channels
                        block[i] *= min(1f, edge.toFloat() / (format.sampleRate / 50))
                    }
                    check(sink.write(block, n) == n * output.bytesPerSample)
                    if (written == 0 && label == "start") note("FIRST_PCM ms=${(System.nanoTime() - resolveStart) / 1_000_000}")
                    written += n
                }
                sink.drain()
                val elapsedMs = (System.nanoTime() - start) / 1_000_000
                val rendered = sink.framesPlayed() - before
                val rmsDb = 20 * log10(sqrt(sum / max(written, 1)).coerceAtLeast(1e-10))
                note("AUDIO segment=$label decoded=${written / format.channels} rendered=$rendered peak=${"%.5f".format(Locale.ROOT, peak)} rmsDb=${"%.2f".format(Locale.ROOT, rmsDb)} fullScale=$clipped maxReadMs=$slowest wallMs=$elapsedMs")
                check(written == count && peak > 0.0001f && rendered >= frames * 0.90)
            }
            stage("PLAY")
            sample(5, "start")
            stage("SEEK")
            if (decoder.seek(30_000_000L)) {
                sink.flush()
                sink.resume()
                sample(3, "seek30")
            } else note("SEEK unavailable=true")
        } finally {
            try { sink.close() } finally { decoder.close() }
        }
    }
}
