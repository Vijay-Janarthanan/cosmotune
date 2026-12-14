package com.cosmotune.music.data.recommendations

import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.sources.TrackMatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** Optional local discovery; playback always receives provider-verified Song IDs. */
object LocalRecommendations {
    @Volatile private var directory: File? = null
    @Volatile private var model: TinyRecommendationModel? = null
    @Volatile private var attempted = false
    private val loadLock = Any()
    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
    private val inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val resolved = object : LinkedHashMap<String, Song?>(128, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Song?>) = size > 128
    }

    /**
     * Account-driven candidates for a radio seed (LK-06), installed by a host only while the listener
     * has opted in and is signed in ([LastFmDiscovery.configured]); null sends nothing anywhere.
     * Fetched in the background and used from the next batch for that seed, so radio never waits on it.
     */
    @Volatile internal var accountCandidates: (suspend (Song) -> List<RecommendationModel.Candidate>)? = null
        set(value) { field = value; synchronized(accountResults) { accountResults.clear() } }
    private val accountResults = object : LinkedHashMap<String, List<RecommendationModel.Candidate>>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<RecommendationModel.Candidate>>) = size > 64
    }
    private val accountInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Installs (or, with null, removes) the Last.fm feed; hosts pass [LastFmDiscovery.configured]. */
    fun useLastFm(discovery: LastFmDiscovery?) {
        if (discovery == null) { if (accountCandidates != null) accountCandidates = null; return }
        accountCandidates = { seed -> discovery.candidates(seed) }
    }

    /** What the account feed already answered for [seed]; starts the lookup when it has not been asked. */
    internal fun accountFor(seed: Song): List<RecommendationModel.Candidate> {
        val feed = accountCandidates ?: return emptyList()
        val key = RecommendationModel.normalize(seed.artist) + "" + RecommendationModel.titleKey(seed.title)
        synchronized(accountResults) { accountResults[key] }?.let { return it }
        if (accountInFlight.add(key)) prefetchScope.launch {
            try {
                val found = withTimeoutOrNull(8_000) { feed(seed) }.orEmpty()
                if (accountCandidates === feed) synchronized(accountResults) { accountResults[key] = found }
            } catch (cancel: CancellationException) { throw cancel
            } catch (_: Exception) { /* Provider radio stays authoritative. */
            } finally { accountInFlight.remove(key) }
        }
        return emptyList()
    }

    /** Call once at app startup. Loading and decompression happen on the first radio request's IO dispatcher. */
    fun configure(cacheDirectory: File, preferenceDirectory: File = File(cacheDirectory, "preferences")) {
        directory = cacheDirectory
        LocalPreferenceLearning.configure(preferenceDirectory)
        com.cosmotune.music.playback.AutoplayMemory.configure(preferenceDirectory)
        prefetchScope.launch { load() }
    }

    /**
     * The provider's order, nudged: it knows what goes with the song, so taste and the local model move a song a few places and
     * never past most of the station. Quantised hash embeddings can collide, so weak similarities abstain.
     */
    internal fun stationOrder(count: Int, scores: FloatArray, preferences: FloatArray): List<Int> = (0 until count).sortedBy { index ->
        index - MODEL_PLACES * ((scores[index] - .65f) / .35f).coerceIn(0f, 1f) - TASTE_PLACES * preferences[index]
    }

    private const val MODEL_PLACES = 4f
    private const val TASTE_PLACES = 25f

    suspend fun enhance(seed: Song, remote: List<Song>, search: suspend (String) -> List<Song>): List<Song> = withContext(Dispatchers.IO) {
        val allowed = remote.filterNot(LocalPreferenceLearning::lessLikeThis)
        val graph = load()
        val candidates = graph?.recommend(seed).orEmpty()
        val scores = graph?.scoreAll(seed, allowed) ?: FloatArray(allowed.size)
        val preferences = LocalPreferenceLearning.adjustments(seed, allowed)
        val ordered = stationOrder(allowed.size, scores, preferences).map(allowed::get)
        val additions = ArrayList<Song>(3)
        for (candidate in candidates.take(3) + accountFor(seed).take(3)) {
                if (remote.any { TrackMatcher.best(listOf(it), candidate.target()) != null }) continue
                val key = candidate.key
                val held = synchronized(resolved) { resolved.containsKey(key) to resolved[key] }
                val song = held.second
                if (!held.first && inFlight.add(key)) {
                    // Live provider resolution never delays the current radio batch. A later
                    // request can use the verified match; misses remain ordinary provider radio.
                    prefetchScope.launch {
                        try {
                            val found = withTimeoutOrNull(2_000) {
                                val query = TrackMatcher.queries(candidate.target()).firstOrNull() ?: return@withTimeoutOrNull null
                                TrackMatcher.best(search(query), candidate.target())
                            }
                            if (found != null) synchronized(resolved) { resolved[key] = found }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            // The provider remains authoritative and can recover next time.
                        } finally { inFlight.remove(key) }
                    }
                }
                if (song != null && !LocalPreferenceLearning.lessLikeThis(song) && song.videoId != seed.videoId && additions.none { it.videoId == song.videoId }) additions += song
        }
        if (additions.isEmpty()) return@withContext MusicDiscoveryRanker.deduplicate(ordered.mapIndexed { rank, song -> MusicCandidate(song, MusicCandidateOrigin.RADIO, rank) }).map { it.song }
        // Retain provider diversity and its familiar first choices, interspersing bounded discoveries.
        val result = ordered.toMutableList()
        additions.forEachIndexed { index, song -> result.add(minOf(2 + index * 5, result.size), song) }
        MusicDiscoveryRanker.deduplicate(result.mapIndexed { rank, song -> MusicCandidate(song, MusicCandidateOrigin.RADIO, rank) }).map { it.song }
    }

    /** Reuses the mapped tiny model and existing learner without discovering or resolving more songs. */
    suspend fun localScores(seed: Song?, songs: List<Song>): FloatArray = withContext(Dispatchers.IO) {
        val bounded = songs.take(2_000)
        val values = if (seed == null) FloatArray(bounded.size) else load()?.scoreAll(seed, bounded) ?: FloatArray(bounded.size)
        val preferences = LocalPreferenceLearning.adjustments(seed, bounded)
        FloatArray(songs.size) { index -> if (index < bounded.size)
            (((values[index] - .65f) / .35f).coerceIn(0f, 1f) * .2f + preferences[index]) else 0f }
    }

    suspend fun playlist(seed: Song, library: List<Song>, limit: Int = 30, discover: Boolean = true,
        search: suspend (String) -> List<Song>): List<Song> = withContext(Dispatchers.IO) {
        val count = limit.coerceIn(10, 50)
        val graph = load()
        val pool = library.filter { !it.isVideo && it.videoId.isNotBlank() && it.videoId != seed.videoId && !LocalPreferenceLearning.lessLikeThis(it) }
            .distinctBy { it.videoId }.take(2_000)
        val scores = graph?.scoreAll(seed, pool) ?: FloatArray(pool.size)
        val personal = LocalPreferenceLearning.adjustments(seed, pool)
        val ranked = pool.indices.sortedByDescending { scores[it] + personal[it] }.map { pool[it] }
        val newSongs = ArrayList<Song>()
        if (discover && graph != null) {
            for (candidate in graph.recommend(seed, 8)) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (ranked.any { TrackMatcher.best(listOf(it), candidate.target()) != null }) continue
                try {
                    val found = withTimeoutOrNull(2_000) {
                        val query = TrackMatcher.queries(candidate.target()).firstOrNull() ?: return@withTimeoutOrNull null
                        TrackMatcher.best(search(query), candidate.target())
                    }
                    if (found != null && !LocalPreferenceLearning.lessLikeThis(found)) newSongs += found
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* Other candidates and known library recordings remain usable. */ }
            }
        }
        val result = ranked.toMutableList()
        newSongs.distinctBy { it.videoId }.forEachIndexed { index, song -> result.add(minOf(index * 3, result.size), song) }
        // A soft artist limit protects variety; backfill when the library is small rather than fabricate songs.
        val artists = mutableMapOf<String, Int>()
        val diverse = result.filter { song ->
            val artist = song.artist.lowercase(java.util.Locale.ROOT)
            val existing = artists.getOrDefault(artist, 0)
            if (existing >= 3) false else { artists[artist] = existing + 1; true }
        }
        MusicDiscoveryRanker.deduplicate((listOf(seed) + diverse + result).filterNot(LocalPreferenceLearning::lessLikeThis)
            .mapIndexed { rank, song -> MusicCandidate(song, MusicCandidateOrigin.LIBRARY, rank) }).map { it.song }.take(count)
    }

    private fun load(): TinyRecommendationModel? {
        model?.let { return it }
        if (attempted || directory == null) return null
        synchronized(loadLock) {
            model?.let { return it }
            if (attempted) return null
            try {
                val root = directory ?: return null
                val manifest = javaClass.getResourceAsStream("/recommendations/manifest.json")?.bufferedReader()?.use { Json.parseToJsonElement(it.readText()).jsonObject }
                    ?: return null
                val sha = manifest.getValue("sha256").jsonPrimitive.content
                require(sha.matches(Regex("[0-9a-f]{64}")))
                val expected = manifest.getValue("unpacked_bytes").jsonPrimitive.content.toLong()
                require(expected in 40..TinyRecommendationModel.MAX_BYTES)
                check(root.isDirectory || root.mkdirs())
                val target = File(root, "recommendations-${sha.take(16)}.ctrec")
                if (!valid(target, sha, expected)) {
                    require(root.usableSpace >= expected + 32L * 1024 * 1024) { "Insufficient cache space" }
                    val temporary = File.createTempFile("recommendations-", ".part", root)
                    try {
                        val packed = javaClass.getResourceAsStream("/recommendations/recommendations.ctrec.gz") ?: return null
                        GZIPInputStream(packed).use { input ->
                            FileOutputStream(temporary).use { output ->
                                val buffer = ByteArray(64 * 1024)
                                var size = 0L
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    size += n
                                    require(size <= expected) { "Oversized model" }
                                    output.write(buffer, 0, n)
                                }
                                output.fd.sync()
                            }
                        }
                        require(valid(temporary, sha, expected)) { "Model checksum mismatch" }
                        java.nio.file.Files.move(temporary.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                    } finally { temporary.delete() }
                }
                model = TinyRecommendationModel.open(target)
                // Only obsolete files created by this loader, inside its dedicated cache.
                root.listFiles()?.filter { it != target && it.name.matches(Regex("recommendations-[0-9a-f]{16}\\.ctrec")) }?.forEach { it.delete() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Discovery must never prevent the provider's radio from playing.
            } finally { attempted = true }
            return model
        }
    }

    private fun valid(file: File, sha: String, expected: Long): Boolean {
        if (!file.isFile || file.length() != expected) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == sha
    }
}
