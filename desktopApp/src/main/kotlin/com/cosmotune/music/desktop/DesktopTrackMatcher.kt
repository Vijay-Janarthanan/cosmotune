package com.cosmotune.music.desktop

import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.durationMillis
import com.cosmotune.music.data.sources.TrackMatcher
import java.util.Locale
import kotlin.math.abs

/** Conservative cross-catalogue matching for source fallback. */
internal object DesktopTrackMatcher {

    /** A title split into what it is and what is said about it. */
    internal data class TitleParts(
        val words: List<String>,
        val core: String,
        val versions: Set<String>,
    )

    fun best(candidates: List<Song>, target: Song): Song? = ranked(candidates, target).firstOrNull()

    /** Every candidate that is the same recording, most confident first. */
    fun ranked(candidates: List<Song>, target: Song): List<Song> = candidates
        .mapNotNull { candidate -> score(candidate, target)?.let { candidate to it } }
        .sortedByDescending { it.second }
        .map { it.first }

    /** Whether two rows agree on runtime to within [seconds]. */
    fun withinSeconds(candidate: Song, target: Song, seconds: Int): Boolean {
        val wanted = target.durationMillis().takeIf { it > 0L } ?: return false
        val got = candidate.durationMillis().takeIf { it > 0L } ?: return false
        return abs(wanted - got) <= seconds * 1_000L
    }

    /** What to ask a catalogue for, in the order to ask it. */
    fun queries(target: Song): List<String> {
        val title = searchableTitle(target.title, target.artist)
        if (title.isBlank()) return emptyList()
        val artist = primaryArtist(target.artist)
        return if (artist.isBlank()) listOf(title) else listOf("$title $artist", title)
    }

    /** The title with the packaging taken off, version markers kept. */
    internal fun searchableTitle(title: String, artist: String = ""): String =
        parseTitle(title, artist).let { (it.words + it.versions).joinToString(" ") }

    /** The first credited artist — who a catalogue is most likely to file the track under. */
    internal fun primaryArtist(artist: String): String =
        com.cosmotune.music.data.model.ArtistIdentity.split(artist.lowercase(Locale.ROOT), ARTIST_SEPARATOR, keepEmpty = true).first()

    private fun score(candidate: Song, target: Song): Int? = judge(candidate, target).score

    /** Why [candidate] is not the same recording as [target], in a few words, or null when it is. */
    fun whyNot(candidate: Song, target: Song): String? = judge(candidate, target).reason

    /**
     * For the log: what a catalogue answered for one query when none of it was taken, the nearest
     * rows first, each with the reason it was turned down. [extra] adds a later check's reason for
     * a row the title, singers and length let through.
     */
    fun missSummary(rows: List<Song>, target: Song, extra: (Song) -> String? = { null }, limit: Int = 4): String {
        if (rows.isEmpty()) return "no rows"
        val wantedCore = parseTitle(target.title, target.artist).core
        val nearest = rows.sortedByDescending { parseTitle(it.title, it.artist).core == wantedCore }.take(limit)
        val reasons = nearest.joinToString("; ") { row ->
            val reason = whyNot(row, target) ?: extra(row) ?: "not taken"
            "'${row.title}' by '${row.artist}'" + (row.durationText?.let { " ($it)" } ?: "") + ": $reason"
        }
        val more = (rows.size - nearest.size).takeIf { it > 0 }?.let { "; and $it more" }.orEmpty()
        return "${rows.size} row(s), none taken — $reasons$more"
    }

    /**
     * [song] with the length the player measured when its queue copy carries none (a song started from Search), so a
     * catalogue that needs the length to know a row is the same recording can still match it. A copy that has a length
     * keeps it.
     */
    fun withKnownLength(song: Song, measuredMs: Long): Song =
        if (song.durationMillis() > 0L || measuredMs <= 0L) song else song.copy(durationText = clock(measuredMs))

    private class Judgement(val score: Int?, val reason: String?)

    private fun refused(reason: String) = Judgement(null, reason)

    private fun judge(candidate: Song, target: Song): Judgement {
        val wantedCode = TrackMatcher.normalizeIsrc(target.recordingIsrc)
        val candidateCode = TrackMatcher.normalizeIsrc(candidate.recordingIsrc)
        if (wantedCode != null && candidateCode != null && candidateCode != wantedCode) {
            return refused("different recording code")
        }
        val wanted = parseTitle(target.title, target.artist)
        val got = parseTitle(candidate.title, candidate.artist)
        if (wanted.core.isEmpty() || got.core.isEmpty()) return refused("no title to compare")
        if (wanted.core != got.core && !TrackMatcher.verifiedTitleSpelling(candidate, TrackMatcher.targetOf(target))) return refused("another title")
        // Direction matters both ways round: asking for the album cut must not land on the live
        // take, and asking for the live take must not land on the album cut.
        if (wanted.versions != got.versions) {
            val label = (got.versions - wanted.versions).ifEmpty { wanted.versions - got.versions }.joinToString(" ")
            return refused("another version ($label)")
        }

        val targetArtists = artistNames(target.artist)
        val candidateArtists = artistNames(candidate.artist)
        val differentCredits = targetArtists.isNotEmpty() && candidateArtists.isNotEmpty() &&
            targetArtists.none { wanted -> candidateArtists.any { got -> sameArtist(wanted, got) } }
        if (differentCredits && !TrackMatcher.matchingCreditSpelling(candidate, TrackMatcher.targetOf(target))) return refused("other singers")

        val wantedDuration = target.durationMillis().takeIf { it > 0L }
        val candidateDuration = candidate.durationMillis().takeIf { it > 0L }
        if (wantedDuration != null && candidateDuration != null &&
            abs(wantedDuration - candidateDuration) > DURATION_TOLERANCE_MS
        ) return refused("length ${clock(candidateDuration)}, wanted ${clock(wantedDuration)}")

        val artistScore = when {
            differentCredits || targetArtists.isEmpty() || candidateArtists.isEmpty() -> 0
            targetArtists == candidateArtists -> 30
            else -> 20
        }
        val durationScore = when {
            wantedDuration == null || candidateDuration == null -> 0
            else -> (20 - (abs(wantedDuration - candidateDuration) / 1_000L).toInt()).coerceAtLeast(0)
        }
        // Preserve the title, version, credit and length checks above. Among their survivors,
        // prefer the requested master, then the film album over a compilation.
        val codeScore = if (wantedCode != null && wantedCode == candidateCode) 100 else 0
        return Judgement(100 + artistScore + durationScore + codeScore +
            TrackMatcher.albumScore(target.albumName, candidate.albumName), null)
    }

    /** `m:ss` for a log line. */
    internal fun clock(millis: Long): String {
        val seconds = millis / 1_000L
        return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    }

    /** A title split into its core words and the qualifiers around them. */
    internal fun parseTitle(raw: String, artist: String = ""): TitleParts {
        val versions = sortedSetOf<String>()
        var text = raw.lowercase(Locale.ROOT).replace("&", " and ")

        // Bracketed asides, innermost first: (From "Awarapan 2"), [Official Audio], (Live at
        // Wembley).
        repeat(BRACKET_PASSES) {
            if (!BRACKETED.containsMatchIn(text)) return@repeat
            text = BRACKETED.replace(text) { match ->
                classify(match.groupValues[1], versions)
                " "
            }
        }
        // An unbalanced bracket — a title truncated mid-aside — takes the rest of the line with it
        // rather than leaving half an aside in the core.
        text.indexOfFirst { it == '(' || it == '[' }.takeIf { it >= 0 }?.let { open ->
            classify(text.substring(open), versions)
            text = text.substring(0, open)
        }
        // Dash- and pipe-separated tails.
        repeat(DASH_PASSES) {
            val dash = DASH.find(text) ?: return@repeat
            val head = text.substring(0, dash.range.first)
            val tail = text.substring(dash.range.last + 1)
            text = if (isArtistName(head, artist)) {
                classify(head, versions)
                tail
            } else {
                classify(tail, versions)
                head
            }
        }
        // A feat.
        text = text.replace(FEATURING, " ")

        var words = text.split(WORD_SEPARATOR)
            .map { it.replace(NON_ALNUM, "") }
            .filter { it.isNotEmpty() && it !in JOINING_WORDS }
        // An upload's trailing label, printed without brackets to hang it on.
        while (words.size > 1 && words.last() in TRAILING_NOISE) {
            words = words.dropLast(1)
        }
        return TitleParts(words = words, core = words.joinToString(""), versions = versions)
    }

    /** Files one dropped segment under [versions], or discards it. */
    private fun classify(segment: String, versions: MutableSet<String>) {
        val words = segment.split(WORD_SEPARATOR)
            .map { it.replace(NON_ALNUM, "") }
            .filter { it.isNotEmpty() }
        if (words.isEmpty()) return
        if (words.joinToString("") in NEUTRAL_SEGMENTS) return
        val marks = words.filter { it in VERSION_WORDS }
        if (marks.isNotEmpty()) versions += marks
    }

    private fun isArtistName(text: String, artist: String): Boolean {
        if (artist.isBlank()) return false
        val words = text.split(WORD_SEPARATOR).map { it.replace(NON_ALNUM, "") }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        val credited = artist.lowercase(Locale.ROOT).split(WORD_SEPARATOR)
            .map { it.replace(NON_ALNUM, "") }
            .filter { it.isNotEmpty() }
            .toSet()
        return words.all { it in credited }
    }

    private fun artistNames(value: String): Set<List<String>> {
        val normalized = value.lowercase(Locale.ROOT).trim()
        if (normalized.isUnknownArtist()) return emptySet()
        return normalized
            .split(ARTIST_SEPARATOR)
            .map { name ->
                name.split(WORD_SEPARATOR)
                    .map { it.replace(NON_ALNUM, "") }
                    .filter { it.length > 1 }
            }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    private fun String.isUnknownArtist(): Boolean =
        this in setOf("unknown", "unknown artist", "unknown artist(s)")

    private fun sameArtist(first: List<String>, second: List<String>): Boolean =
        containsWords(first, second) || containsWords(second, first) || runTogether(first, second) ||
            com.cosmotune.music.data.model.ArtistIdentity.knownCatalogueAlias(first, second)

    /**
     * The same name with its words broken differently: YouTube Music files "Yuvanshankar Raja" where
     * Amazon says "Yuvan Shankar Raja", and as whole words neither is a run of the other. A name of
     * one word on each side is only equal when it is equal, and a short run of letters proves nothing.
     */
    private fun runTogether(first: List<String>, second: List<String>): Boolean {
        if (first.size == 1 && second.size == 1) return false
        val joined = first.joinToString("")
        return joined.length >= MIN_RUN_TOGETHER_CHARS && joined == second.joinToString("")
    }

    private fun containsWords(outer: List<String>, inner: List<String>): Boolean =
        inner.isNotEmpty() && inner.size <= outer.size &&
            (0..outer.size - inner.size).any { start ->
                outer.subList(start, start + inner.size) == inner
            }

    private const val BRACKET_PASSES = 3
    private const val MIN_RUN_TOGETHER_CHARS = 5
    private const val DASH_PASSES = 3

    private val WORD_SEPARATOR = Regex("""[\s.·]+""")
    private val NON_ALNUM = Regex("""[^a-z0-9]""")
    private val BRACKETED = Regex("""[(\[]([^()\[\]]*)[)\]]""")
    private val DASH = Regex("""\s+[-–—|]+\s+""")
    private val FEATURING = Regex("""\b(feat|ft|featuring|with)\b.*""")
    private val ARTIST_SEPARATOR =
        Regex("""\s*(?:[,&/;·|]|\band\b|\bx\b|\bvs\.?\b|\bfeat\.?\b|\bft\.?\b|\bfeaturing\b|\bwith\b)\s*""")

    private val VERSION_WORDS = setOf(
        "remix", "remixes", "rmx", "refix", "flip", "bootleg", "mashup", "medley",
        "live", "concert", "unplugged", "acoustic", "instrumental", "karaoke", "karoake",
        // A stem is not the song: "Vocals Only", "Acapella" and friends carry the right title and
        // the right artist and are not remotely the recording anybody asked for.
        "vocals", "vocal", "acapella", "acappella", "backing", "stems", "stem",
        "cover", "demo", "reprise", "remake", "rework", "extended", "edit",
        "version", "mix", "dub", "vip", "session", "sessions",
        "sped", "slowed", "reverb", "nightcore", "lofi", "orchestral", "symphonic",
        "part", "pt", "chapter",
    )

    private val NEUTRAL_SEGMENTS = setOf(
        "albumversion", "originalversion", "originalmix", "singleversion",
        "radioversion", "radioedit", "stereoversion", "monoversion",
        "studioversion", "fullversion", "standardversion", "explicitversion",
        "deluxeversion", "originaltrack",
    )

    private val TRAILING_NOISE = setOf(
        "song", "songs", "video", "audio", "lyrics", "lyric", "lyrical",
        "official", "full", "hd", "hq", "4k", "mp3", "ost", "soundtrack",
    )

    private val JOINING_WORDS = setOf("and")

    private const val DURATION_TOLERANCE_MS = 30_000L
}
