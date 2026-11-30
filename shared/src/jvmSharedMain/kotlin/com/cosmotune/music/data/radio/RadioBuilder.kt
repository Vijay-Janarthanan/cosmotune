package com.cosmotune.music.data.radio

import com.cosmotune.music.data.YtMusicRepository
import com.cosmotune.music.data.model.SearchFilter
import com.cosmotune.music.data.model.SearchResult
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.recommendations.LocalRecommendations
import com.cosmotune.music.data.recommendations.MusicBlocks
import com.cosmotune.music.data.recommendations.MusicRecordingIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/** One thing a radio is made from: a song, an artist or a genre. [id] is the song's video id or the artist's browse id ("" if unknown). */
@Serializable
data class RadioPick(
    val kind: Kind,
    val title: String,
    val subtitle: String = "",
    val id: String = "",
    val thumbnailUrl: String? = null,
    /** The song itself, when the pick is one: its radio starts from it, and it plays first. */
    val song: Song? = null,
) {
    @Serializable
    enum class Kind { SONG, ARTIST, GENRE }

    /** What tells two picks apart: the same song, artist or genre added twice is one pick. */
    val key: String get() = kind.name + ":" + (id.ifBlank { title.trim().lowercase() })
}

/** A radio the listener kept: what it is made of and how varied it is. */
@Serializable
data class SavedRadio(val id: String, val name: String, val picks: List<RadioPick>, val variety: Float, val savedAtMs: Long = 0L)

/**
 * Make a radio (SimpMusic 2.7.0's idea, written for Cosmotune): the listener picks artists, songs and genres and how varied it
 * should be, and the queue is filled from YouTube Music's radio calls for each pick, mixed by the local ranker.
 *
 * [mix] is the part that decides, and has no network in it: the pools (one per pick, in the order the radio gave them) are
 * interleaved so every pick has its share, the local ranker's [score] moves songs up or down more the higher the [variety], and a
 * cap keeps one artist from filling the queue: higher for an artist the listener picked, lower for anyone else.
 */
object RadioBuilder {
    const val MAX_PICKS = 8
    const val QUEUE_SIZE = 50

    /** How many songs one pick may give. */
    private const val POOL_SIZE = 50

    /** A name for a radio from its picks: "Radio · Moon Road, Test Artist +1". */
    fun name(picks: List<RadioPick>): String {
        val shown = picks.take(2).joinToString(", ") { it.title }
        val more = picks.size - 2
        return if (picks.isEmpty()) "Radio" else "Radio · $shown" + if (more > 0) " +$more" else ""
    }

    /** The artist names a radio's picks stand for: an artist's own, and a picked song's. */
    internal fun pickedArtists(picks: List<RadioPick>): Set<String> = picks.flatMap { pick ->
        when (pick.kind) {
            RadioPick.Kind.ARTIST -> listOf(pick.title)
            RadioPick.Kind.SONG -> pick.song?.let(MusicBlocks::artistsOf) ?: pick.subtitle.takeIf { it.isNotBlank() }?.let(::listOf).orEmpty()
            RadioPick.Kind.GENRE -> emptyList()
        }
    }.map(MusicBlocks::key).filter { it.isNotEmpty() }.toSet()

    /**
     * The radio's queue from one pool of songs for each pick.
     *
     * [variety] runs from 0 (stay close: every pick's own radio in turn) to 1 (roam: the local ranker and a little chance decide
     * more than the radio's own order). [score] is the local ranker's say about a song, about -1 to 1.
     */
    fun mix(
        pools: List<List<Song>>,
        variety: Float,
        picked: Set<String> = emptySet(),
        score: (Song) -> Float = { 0f },
        limit: Int = QUEUE_SIZE,
        allow: (Song) -> Boolean = MusicBlocks::allows,
    ): List<Song> {
        val v = variety.coerceIn(0f, 1f)
        class Row(val song: Song, val score: Float, val artist: String)
        val seen = HashSet<String>()
        val rows = ArrayList<Row>()
        pools.forEachIndexed { poolIndex, pool ->
            var position = 0
            for (song in pool) {
                if (song.videoId.isBlank() || song.isVideo || !allow(song)) continue
                if (!seen.add(MusicRecordingIdentity.key(song)) || !seen.add("id:" + song.videoId)) continue
                // The radio's own order: 1/(2+place), pools taking turns at the same place.
                val own = 1f / (2 + position) - poolIndex * 1e-4f
                val chance = ((song.videoId.hashCode() and 0x7fffffff) % 1000) / 1000f * 0.25f
                val mixed = (1f - v) * own * 2f + v * (0.5f + score(song).coerceIn(-1f, 1f) * 0.5f + chance + own)
                rows += Row(song, mixed, MusicBlocks.artistsOf(song).firstOrNull()?.let(MusicBlocks::key).orEmpty())
                position++
            }
        }
        val pickedCap = Math.round(10f - 5f * v)
        val otherCap = Math.round(4f - 2f * v)
        val perArtist = HashMap<String, Int>()
        val chosen = ArrayList<Song>()
        for (row in rows.sortedByDescending { it.score }) {
            if (chosen.size >= limit) break
            val cap = if (row.artist in picked) pickedCap else otherCap
            val count = perArtist.getOrDefault(row.artist, 0)
            if (row.artist.isNotEmpty() && count >= cap) continue
            perArtist[row.artist] = count + 1
            chosen += row.song
        }
        return chosen
    }

    /** One pick's songs, in the radio's order: a song's radio (the song first), an artist's songs then their radio, a genre's search. */
    suspend fun candidates(pick: RadioPick): List<Song> = try {
        when (pick.kind) {
            RadioPick.Kind.SONG -> {
                val seed = pick.song ?: Song(videoId = pick.id, title = pick.title, artist = pick.subtitle, thumbnailUrl = pick.thumbnailUrl)
                listOf(seed) + radioOf(seed)
            }
            RadioPick.Kind.ARTIST -> {
                val own = if (pick.id.isNotBlank()) YtMusicRepository.artistPage(pick.id).getOrNull()?.songs.orEmpty().take(10)
                else songsFor(pick.title)
                val start = own.firstOrNull()
                val radio = if (start != null) radioOf(start) else emptyList()
                // Their own songs and the radio from the first one, taking turns.
                own.zipAll(radio)
            }
            RadioPick.Kind.GENRE -> songsFor(pick.title + " songs")
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptyList()
    }

    private suspend fun radioOf(seed: Song): List<Song> =
        YtMusicRepository.radio(seed.videoId, seed).getOrNull().orEmpty().filterNot { it.videoId == seed.videoId }.take(POOL_SIZE)

    private suspend fun songsFor(query: String): List<Song> =
        YtMusicRepository.search(query, SearchFilter.SONGS).getOrNull().orEmpty().mapNotNull {
            when (it) {
                is SearchResult.Track -> it.song
                is SearchResult.TopTrack -> it.song
                else -> null
            }
        }.take(POOL_SIZE)

    private fun <T> List<T>.zipAll(other: List<T>): List<T> = buildList {
        for (i in 0 until maxOf(this@zipAll.size, other.size)) {
            this@zipAll.getOrNull(i)?.let(::add)
            other.getOrNull(i)?.let(::add)
        }
    }

    /**
     * The queue for [picks] at [variety]: every pick's songs asked at once (one that does not answer in time is left out), then
     * [mix]ed. [fetch] and [rank] are the network and the local ranker, handed in so a test can use its own.
     */
    suspend fun build(
        picks: List<RadioPick>,
        variety: Float,
        fetch: suspend (RadioPick) -> List<Song> = ::candidates,
        rank: suspend (Song?, List<Song>) -> Map<String, Float> = { seed, songs ->
            val scores = LocalRecommendations.localScores(seed, songs)
            songs.indices.associate { songs[it].videoId to scores[it] * 5f }
        },
    ): List<Song> {
        if (picks.isEmpty()) return emptyList()
        val pools = coroutineScope {
            picks.take(MAX_PICKS).map { pick ->
                async {
                    withTimeoutOrNull(12_000) {
                        try { fetch(pick) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { emptyList() }
                    }.orEmpty()
                }
            }.map { it.await() }
        }
        val seed = picks.firstNotNullOfOrNull { it.song }
        val all = pools.flatten()
        val scores = runCatching { rank(seed, all) }.getOrDefault(emptyMap())
        val queue = mix(pools, variety, pickedArtists(picks), score = { scores[it.videoId] ?: 0f })
        // Picked songs open the radio, in the order picked.
        val first = picks.mapNotNull { it.song }.filter { s -> queue.any { it.videoId == s.videoId } }
            .mapNotNull { s -> queue.firstOrNull { it.videoId == s.videoId } }
        return (first + queue).distinctBy { it.videoId }
    }
}
