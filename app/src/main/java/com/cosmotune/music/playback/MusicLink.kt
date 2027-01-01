package com.cosmotune.music.playback

import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import com.cosmotune.music.data.spotify.SharedPlaylistLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What an intent from outside the app turned out to be asking for. */
sealed interface LinkRequest {
    /** A song, by video id — `watch?v=`, a `youtu.be` short link, a Short. */
    data class Track(val videoId: String, val positionMs: Long = 0L) : LinkRequest

    /** An album, playlist or artist page, by browse id. */
    data class Page(val browseId: String) : LinkRequest

    data class ImportPlaylist(val link: String) : LinkRequest

    /**
     * Words rather than an id: "play Blinding Lights", or a shared search URL.
     *
     * [play] separates the two. A spoken request is an instruction — it should
     * start the best match, not leave a list on screen for someone whose phone
     * is in their pocket — while a search *link* is a page somebody meant to
     * show you.
     */
    data class Search(val query: String, val play: Boolean) : LinkRequest

    /** "Play music", with nothing said about what. */
    data object Resume : LinkRequest

    /** A song file another app opened with Cosmotune ("Open with" from a file manager or a download): its `content:` or `file:` address. */
    data class AudioFile(val uri: String) : LinkRequest

    /** A computer's sign-in code scanned with the camera: sign Cosmotune there in with this phone's account, once agreed. */
    data class SignInComputer(val link: com.cosmotune.remote.PhoneSignIn.Link) : LinkRequest
}

/**
 * Links and voice requests handed to Cosmotune from elsewhere on the device.
 *
 * The same relay [PlayerDeepLink] is, and for the same reason: what has to
 * happen — start a queue, push a page, run a search — is all inside
 * `CosmotuneApp`'s composition, which [MainActivity][com.cosmotune.music.MainActivity]
 * has no handle on. The activity reads the intent, this holds the answer, and
 * the composition serves it once its controller and view model exist.
 *
 * Kept apart from [PlayerDeepLink] rather than folded into it because the two
 * are answered by different things at different times: opening the player is a
 * boolean the sheet reads, while this is a request that may take a network
 * round trip before anything happens on screen.
 */
object MusicLink {

    /**
     * Marks an intent as already read.
     *
     * MainActivity is `singleTask` and declares no `configChanges`, so a theme
     * or font-size change destroys and recreates it — with `getIntent()` still
     * returning the link that launched it. Without this, rotating the phone an
     * hour later would replay the shared song over whatever is playing.
     */
    private const val EXTRA_CONSUMED = "cosmotune.linkConsumed"

    private val _pending = MutableStateFlow<LinkRequest?>(null)

    /** The outstanding request, or null. Cleared by [handled]. */
    val pending: StateFlow<LinkRequest?> = _pending.asStateFlow()

    /** Reads an incoming intent, and reports whether it carried a request. */
    fun consume(intent: Intent?): Boolean {
        if (intent == null || intent.getBooleanExtra(EXTRA_CONSUMED, false)) return false
        val request = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { uri ->
                if (uri.scheme == "cosmotune" && uri.host == "signin") com.cosmotune.remote.PhoneSignIn.Link.parse(uri.toString())?.let(LinkRequest::SignInComputer)
                else if (uri.scheme == "cosmotune" && uri.host == "handoff") parse(uri)
                else if (uri.scheme == "cosmotune") SharedPlaylistLink.fromOpenUri(uri.toString())?.let(LinkRequest::ImportPlaylist)
                else if (uri.scheme == "content" || uri.scheme == "file") {
                    if (isAudioFile(intent.type, uri.lastPathSegment)) LinkRequest.AudioFile(uri.toString()) else null
                }
                else parse(uri)
            }
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.let { shared ->
                SharedPlaylistLink.fromText(shared)?.let(LinkRequest::ImportPlaylist)
                    ?: firstUrl(shared)?.let { parse(Uri.parse(it)) }
            }
            // The assistant's "play <something>". An empty query is the whole
            // point of the Resume case: "play music" names nothing, and the
            // useful answer is to carry on with what was already on.
            MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH -> {
                val query = intent.getStringExtra(SearchManager.QUERY).orEmpty().trim()
                if (query.isEmpty()) LinkRequest.Resume else LinkRequest.Search(query, play = true)
            }
            else -> null
        } ?: return false
        intent.putExtra(EXTRA_CONSUMED, true)
        _pending.value = request
        return true
    }

    /**
     * Called once the request has actually been acted on.
     *
     * By whoever acted, not by whoever set it — this object outlives the
     * composition, and a request left standing would be served again by the
     * next one, which is the shared song starting over on the first
     * configuration change.
     */
    fun handled(request: LinkRequest) {
        // A lookup may finish after the user has opened a different link.
        _pending.compareAndSet(request, null)
    }

    /** A request from inside the app, served the same way: a YouTube link pasted into Search. */
    fun offer(request: LinkRequest) {
        _pending.value = request
    }

    /** A song file by its type, or by its name when the opening app gave no type; a video or anything else is not Music's. */
    internal fun isAudioFile(type: String?, name: String?): Boolean =
        type?.lowercase()?.startsWith("audio/") ?: ((name ?: "").substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS)

    private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav", "wma", "alac", "aiff", "aif", "ape", "mka", "weba")

    /**
     * What a YouTube or YouTube Music URL points at, or null for one this app
     * has nothing to show for.
     *
     * Deliberately forgiving about the host: `music.youtube.com`,
     * `www.youtube.com`, `m.youtube.com` and `youtu.be` all address the same
     * catalogue with the same ids, and a link is just as likely to arrive
     * through a share sheet — where the manifest's host list never applies —
     * as through the browser.
     */
    fun parse(uri: Uri): LinkRequest? {
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        val segments = uri.pathSegments.orEmpty()
        if (uri.scheme == "cosmotune" && host == "handoff") {
            val id = com.cosmotune.music.data.lyrics.publicHandoffId(segments.singleOrNull()) ?: return null
            val offset = uri.getQueryParameter("positionMs")?.toLongOrNull()?.takeIf { it in 0L..86_400_000L } ?: return null
            return LinkRequest.Track(id, offset)
        }
        if (host == "youtu.be") {
            return segments.firstOrNull()?.let(::track)
        }
        if (host != "youtube.com" && host != "music.youtube.com" && host != "m.youtube.com") {
            return null
        }
        val list = uri.getQueryParameter("list")?.trim().orEmpty()
        return when (segments.firstOrNull()) {
            // A watch link often carries the playlist it was opened from as
            // well. The video is what was tapped, so it wins; the list only
            // stands in when the link names no video at all, which is how YT
            // Music writes "play this album" links.
            "watch" -> uri.getQueryParameter("v")?.let(::track) ?: playlist(list)
            "playlist" -> playlist(list)
            // A Short and an embed are both a bare id in the path.
            "shorts", "embed", "v" -> segments.getOrNull(1)?.let(::track)
            // `channel/UC…` is an artist; `browse/MPREb…` is a release. Both
            // are browse ids already, so neither needs rewriting.
            "channel", "browse" -> segments.getOrNull(1)?.takeIf { it.isNotBlank() }
                ?.let(LinkRequest::Page)
            "search" -> uri.getQueryParameter("q")?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { LinkRequest.Search(it, play = false) }
            // A link to nothing in particular — music.youtube.com itself, an
            // account page. Opening the app on its own tab is the right answer,
            // and that has already happened by the time this is read.
            else -> list.takeIf { it.isNotEmpty() }?.let { playlist(it) }
        }
    }

    private fun track(videoId: String): LinkRequest.Track? =
        videoId.trim().takeIf { it.isNotEmpty() }?.let { LinkRequest.Track(it) }

    /**
     * A playlist id as the browse id its page is fetched under.
     *
     * `VL` is the prefix every playlist browse carries — an album's
     * `OLAK5uy_…` share id included, which is the shape a "share this album"
     * link out of YT Music actually has.
     */
    private fun playlist(listId: String): LinkRequest.Page? {
        if (listId.isEmpty()) return null
        return LinkRequest.Page(if (listId.startsWith("VL")) listId else "VL$listId")
    }

    /**
     * The first http(s) URL in shared text.
     *
     * Share sheets rarely send the bare link: YT Music sends the song's title
     * and a newline before it, other apps wrap it in a sentence.
     */
    private fun firstUrl(text: String): String? =
        URL_IN_TEXT.find(text)?.value

    private val URL_IN_TEXT = Regex("""https?://\S+""")
}
