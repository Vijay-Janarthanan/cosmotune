package com.cosmotune.manga.data

import com.cosmotune.watch.AnimeTracker
import com.cosmotune.watch.tracking.ListSignIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** A reading list the listener signed in to: the service, the name shown, and the session it handed back (never the password). */
@Serializable data class MangaTrackerAccount(val service: String, val user: String, val token: String, val refresh: String = "", val expiresAtMs: Long = 0)

/** A series linked to its entry on a reading list: the entry's id and title there, and the last chapter count sent to it. */
@Serializable data class MangaTrack(val service: String, val remoteId: String, val title: String, val chapter: Int = 0, val url: String = "")

/** One search hit on a reading list, to link a series to. */
@Serializable data class MangaTrackerMatch(val remoteId: String, val title: String, val detail: String, val cover: String?, val url: String)

/** The reading lists Cosmotune can keep up to date. */
object MangaTrackers {
    const val MANGAUPDATES = "mangaupdates"
    const val KOMGA = "komga"
    const val ANILIST = "anilist"
    const val MYANIMELIST = "myanimelist"
    /** The lists a series can be linked to, in the order they are offered. */
    val lists = listOf(MANGAUPDATES, ANILIST, MYANIMELIST)
    fun name(service: String): String = when (service) { MANGAUPDATES -> "MangaUpdates"; KOMGA -> "Komga"; ANILIST -> "AniList"; MYANIMELIST -> "MyAnimeList"; else -> service }
}

/**
 * The chapter count a reading list should show for [book]: the highest whole chapter number among its read chapters (a source
 * that numbers nothing counts the read chapters instead). Half chapters do not count past the whole one before them.
 */
fun mangaTrackedChapter(book: MangaBook, read: Set<String>): Int {
    val done = book.chapters.filter { it.id in read }
    if (done.isEmpty()) return 0
    val numbered = done.filter { it.number > 0f }
    return if (numbered.isEmpty()) done.size else numbered.maxOf { it.number }.toInt()
}

/** How well a reading-list title matches a series title, 0 to 1: equal ignoring case and punctuation is 1. */
fun mangaTitleScore(a: String, b: String): Double {
    fun words(value: String) = value.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().split(' ').filter { it.isNotBlank() }.toSet()
    val left = words(a); val right = words(b)
    if (left.isEmpty() || right.isEmpty()) return 0.0
    if (left == right) return 1.0
    return left.intersect(right).size.toDouble() / left.union(right).size
}

/**
 * MangaUpdates (Baka-Updates Manga) reading lists, through its public API: the listener signs in with their own account, the
 * session it returns is kept (the password is not), and finished chapters move the series' chapter count on their Reading list.
 */
class MangaUpdatesTracker(private val client: OkHttpClient, private val base: String = "https://api.mangaupdates.com/v1") {
    private val json = Json { ignoreUnknownKeys = true }
    private val type = "application/json".toMediaType()

    suspend fun signIn(user: String, password: String): MangaTrackerAccount {
        require(user.isNotBlank() && password.isNotBlank()) { "Enter your MangaUpdates user name and password" }
        val body = buildJsonObject { put("username", user.trim()); put("password", password) }
        val answer = call("PUT", "account/login", body, token = null, signIn = true).jsonObject
        val token = answer["context"]?.jsonObject?.get("session_token")?.jsonPrimitive?.contentOrNull
            ?: error(answer["reason"]?.jsonPrimitive?.contentOrNull ?: "MangaUpdates did not accept this sign-in")
        return MangaTrackerAccount(MangaTrackers.MANGAUPDATES, user.trim(), token)
    }

    suspend fun search(account: MangaTrackerAccount, title: String): List<MangaTrackerMatch> {
        val body = buildJsonObject { put("search", title.take(200)); put("perpage", 10) }
        return call("POST", "series/search", body, account.token).jsonObject["results"]?.jsonArray.orEmpty().mapNotNull { hit ->
            val record = hit.jsonObject["record"]?.jsonObject ?: return@mapNotNull null
            val id = record["series_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val name = record["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val detail = listOfNotNull(record["type"]?.jsonPrimitive?.contentOrNull, record["year"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }).joinToString(", ")
            val cover = record["image"]?.jsonObject?.get("url")?.jsonObject?.get("thumb")?.jsonPrimitive?.contentOrNull
            MangaTrackerMatch(id, org.jsoup.Jsoup.parse(name).text(), detail, cover, record["url"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }
    }

    /** Puts the series on the Reading list (when it is on none) and returns the chapter count the list holds. */
    suspend fun link(account: MangaTrackerAccount, remoteId: String): Int {
        val current = entry(account, remoteId)
        if (current != null) return current
        call("POST", "lists/series", buildJsonArray { add(buildJsonObject { put("series", buildJsonObject { put("id", remoteId.toLong()) }); put("list_id", 0) }) }, account.token)
        return 0
    }

    suspend fun setChapter(account: MangaTrackerAccount, remoteId: String, chapter: Int) {
        val item = listItem(account, remoteId)
        if (((item?.get("status") as? JsonObject)?.get("chapter")?.jsonPrimitive?.intOrNull ?: 0) >= chapter) return
        val list = item?.get("list_id")?.jsonPrimitive?.intOrNull ?: run { link(account, remoteId); 0 }
        call("POST", "lists/series/update", buildJsonArray { add(buildJsonObject {
            put("series", buildJsonObject { put("id", remoteId.toLong()) }); put("list_id", list)
            put("status", buildJsonObject { put("chapter", chapter) })
        }) }, account.token)
    }

    private suspend fun entry(account: MangaTrackerAccount, remoteId: String): Int? =
        listItem(account, remoteId)?.let { item -> (item["status"] as? JsonObject)?.get("chapter")?.jsonPrimitive?.intOrNull ?: 0 }

    private suspend fun listId(account: MangaTrackerAccount, remoteId: String): Int? = listItem(account, remoteId)?.get("list_id")?.jsonPrimitive?.intOrNull

    private suspend fun listItem(account: MangaTrackerAccount, remoteId: String): JsonObject? = try {
        call("GET", "lists/series/${remoteId.toLong()}", null, account.token).jsonObject
    } catch (missing: NotOnList) { null }

    private class NotOnList : IllegalStateException("Not on a list")

    private suspend fun call(method: String, path: String, body: JsonElement?, token: String?, signIn: Boolean = false): JsonElement = withContext(Dispatchers.IO) {
        val url = (base.trimEnd('/') + "/" + path).toHttpUrl()
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .apply { token?.let { header("Authorization", "Bearer $it") } }
            .method(method, body?.toString()?.toRequestBody(type)).build()
        client.newBuilder().followRedirects(false).build().newCall(request).execute().use { response ->
            if (response.code == 404 && method == "GET") throw NotOnList()
            if (response.code == 401 || response.code == 403) throw MangaSourceFailure(if (signIn) "MangaUpdates did not accept this user name and password" else "MangaUpdates signed you out. Sign in again in Settings › Manga.")
            check(response.isSuccessful) { "MangaUpdates returned HTTP ${response.code}" }
            val bytes = response.body.byteStream().use { it.readNBytes(1024 * 1024 + 1) }
            require(bytes.size <= 1024 * 1024) { "MangaUpdates answered with too much data" }
            if (bytes.isEmpty()) JsonObject(emptyMap()) else json.parseToJsonElement(bytes.toString(Charsets.UTF_8))
        }
    }
}

/**
 * Keeps the reading lists up to date: after a chapter is finished, each linked list gets the series' chapter count, and a Komga
 * series marks the finished book read on the listener's server. Outstanding writes survive restarts.
 */
class MangaTracking(private val store: MangaStore, private val client: OkHttpClient, internal val mangaUpdates: MangaUpdatesTracker = MangaUpdatesTracker(client),
    internal val lists: MangaListApi = MangaListApi(client),
    private val server: suspend (MangaSourceConfig, String) -> Unit = { config, chapter ->
        when (config.kind) { "komga" -> KomgaSource(config, client).markRead(chapter); "suwayomi" -> SuwayomiSource(config, client).markRead(chapter) }
    }) {

    suspend fun signIn(user: String, password: String) {
        val account = mangaUpdates.signIn(user, password)
        store.update { it.copy(trackerAccounts = it.trackerAccounts + (account.service to account)) }
    }

    private val signInMessage = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** How the last AniList or MyAnimeList sign-in went, in the listener's words, while it is news. */
    val signInNews: kotlinx.coroutines.flow.StateFlow<String?> = signInMessage

    /** The AniList or MyAnimeList sign-in page to open in the browser (the app's one sign-in, shared with Watch); null without a client id. */
    fun signInPage(service: MangaListService): String? {
        signInMessage.value = null
        return ListSignIn.start(service.tracker, ListSignIn.Asker.MANGA)
    }

    /** Finishes a sign-in [back] from the browser and keeps the account. */
    suspend fun finish(back: ListSignIn.Back) {
        val service = MangaListService.of(back.service)
        signInMessage.value = try {
            val session = ListSignIn.finish(back, client)
            val account = MangaTrackerAccount(service.key, session.user ?: service.label, session.token, session.refresh, session.expiresAtMs)
            store.update { it.copy(trackerAccounts = it.trackerAccounts + (account.service to account)) }
            "Signed in to ${service.label} as ${account.user}"
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { failure.message ?: "${service.label} could not be reached" }
    }

    /** The account for [service], renewed when it has expired (and kept); null when it is signed out or cannot be renewed. */
    private suspend fun account(service: String, now: Long = System.currentTimeMillis()): MangaTrackerAccount? {
        val saved = store.state.value.trackerAccounts[service] ?: return null
        if (service == MangaTrackers.MANGAUPDATES || saved.expiresAtMs == 0L || now < saved.expiresAtMs - 60_000) return saved
        // Only MyAnimeList's session can be renewed (with its refresh token); an expired AniList one needs a new sign-in.
        if (service != MangaTrackers.MYANIMELIST || saved.refresh.isBlank() || ListSignIn.clientId(AnimeTracker.MYANIMELIST) == null) return null
        val renewed = ListSignIn.renew(ListSignIn.Session(saved.token, saved.refresh, saved.expiresAtMs, saved.user), client, now)
        val fresh = saved.copy(token = renewed.token, refresh = renewed.refresh, expiresAtMs = renewed.expiresAtMs)
        store.update { if (it.trackerAccounts[service] != saved) it else it.copy(trackerAccounts = it.trackerAccounts + (service to fresh)) }
        return fresh.takeIf { store.state.value.trackerAccounts[service] == fresh }
    }

    private suspend fun listed(account: MangaTrackerAccount, remoteId: String): Int =
        if (account.service == MangaTrackers.MANGAUPDATES) mangaUpdates.link(account, remoteId) else lists.listed(account, remoteId)

    private suspend fun setChapter(account: MangaTrackerAccount, remoteId: String, chapter: Int) =
        if (account.service == MangaTrackers.MANGAUPDATES) mangaUpdates.setChapter(account, remoteId, chapter) else lists.setChapter(account, remoteId, chapter)

    suspend fun signOut(service: String) = store.update { old ->
        old.copy(trackerAccounts = old.trackerAccounts - service, tracks = old.tracks.mapValues { (_, list) -> list.filterNot { it.service == service } }.filterValues { it.isNotEmpty() })
    }

    suspend fun search(title: String, service: String = MangaTrackers.MANGAUPDATES): List<MangaTrackerMatch> {
        val account = account(service) ?: error("Sign in to ${MangaTrackers.name(service)} first")
        val found = if (service == MangaTrackers.MANGAUPDATES) mangaUpdates.search(account, title) else lists.search(account, title)
        return found.sortedByDescending { mangaTitleScore(it.title, title) }
    }

    /** Links [book] to [match] on [service] and sends its chapter count when Cosmotune has read further than the list says. */
    suspend fun link(book: MangaBook, match: MangaTrackerMatch, service: String = MangaTrackers.MANGAUPDATES) {
        check(!store.state.value.isPrivate(book.id)) { "Tracking is paused while reading privately." }
        val account = account(service) ?: error("Sign in to ${MangaTrackers.name(service)} first")
        store.save(book)
        val listed = listed(account, match.remoteId)
        check(!store.state.value.isPrivate(book.id) && store.state.value.trackerAccounts[service] == account)
        val read = mangaTrackedChapter(book, store.state.value.readChapters)
        if (MangaListApi.shouldSend(read, listed)) setChapter(account, match.remoteId, read)
        val track = MangaTrack(service, match.remoteId, match.title, maxOf(read, listed), match.url)
        store.update { old -> old.copy(tracks = old.tracks + (book.id to (old.tracks[book.id].orEmpty().filterNot { it.service == track.service } + track))) }
    }

    suspend fun unlink(bookId: String, service: String) = store.update { old ->
        val left = old.tracks[bookId].orEmpty().filterNot { it.service == service }
        old.copy(tracks = if (left.isEmpty()) old.tracks - bookId else old.tracks + (bookId to left))
    }

    private val delivery = Mutex()

    fun watch(scope: kotlinx.coroutines.CoroutineScope) = scope.launch {
        launch { ListSignIn.returns.collect { back -> if (back.started.asker == ListSignIn.Asker.MANGA) finish(back) } }
        // Retry on startup, when a new chapter is read, and after privacy is turned off.
        launch {
            store.state.map { state -> state.pendingTracks.filterNot { state.isPrivate(it.bookId) }.map { it.copy(failed = false) } }
                .distinctUntilChanged().collect { if (it.isNotEmpty()) retry() }
        }
        // Desktop has no connectivity callback. Probe only outstanding records, with a bounded backoff.
        var wait = 30_000L
        while (true) {
            kotlinx.coroutines.delay(wait)
            if (store.state.value.pendingTracks.isEmpty()) wait = 30_000L
            else { retry(); wait = (wait * 2).coerceAtMost(300_000L) }
        }
    }

    /** Compatibility for explicitly pushing server marks. Normal completion goes through the durable queue. */
    suspend fun send(bookId: String, read: List<MangaChapter>) {
        val state = store.state.value
        if (state.isPrivate(bookId)) return
        val book = state.books.find { it.id == bookId } ?: return
        val config = state.sources.find { it.id == book.sourceId && it.enabled && it.kind in setOf("komga", "suwayomi") }
        if (config != null && state.serverWriteBack) read.filterNot { it.id in state.readChapters }.forEach { server(config, it.url) }
        retry()
    }

    suspend fun retry() = delivery.withLock {
        for (item in store.state.value.pendingTracks) {
            val state = store.state.value
            if (item !in state.pendingTracks || state.isPrivate(item.bookId)) continue
            var count = item.chapter
            val success = try {
                if (item.service == MangaTrackers.KOMGA) {
                    if (!state.serverWriteBack || item.remoteId !in state.readChapters) continue
                    val book = state.books.find { it.id == item.bookId } ?: continue
                    val config = state.sources.find { it.id == book.sourceId && it.enabled && it.baseUrl == item.user } ?: continue
                    val chapter = book.chapters.find { it.id == item.remoteId } ?: continue
                    withContext(Dispatchers.IO) { server(config, chapter.url) }
                } else {
                    val signed = account(item.service) ?: error("Sign in again")
                    if (signed.user != item.user) continue
                    val remote = if (item.service == MangaTrackers.MANGAUPDATES) 0 else lists.listed(signed, item.remoteId)
                    val latest = store.state.value
                    if (item !in latest.pendingTracks || latest.isPrivate(item.bookId) || latest.trackerAccounts[item.service] != signed) continue
                    if (remote >= count) count = remote
                    else if (item.service == MangaTrackers.MANGAUPDATES) mangaUpdates.setChapter(signed, item.remoteId, count)
                    else lists.setChapter(signed, item.remoteId, count, if (item.complete) java.time.LocalDate.parse(item.day) else null)
                }
                true
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { false }
            if (!success && item.failed) continue
            store.update { old ->
                if (item !in old.pendingTracks) return@update old
                if (!success) return@update old.copy(pendingTracks = old.pendingTracks.map { if (it == item) it.copy(failed = true) else it })
                val tracks = old.tracks[item.bookId]?.map { track ->
                    if (track.service == item.service && track.remoteId == item.remoteId) track.copy(chapter = maxOf(track.chapter, count)) else track
                }
                old.copy(pendingTracks = old.pendingTracks - item,
                    tracks = if (tracks == null) old.tracks else old.tracks + (item.bookId to tracks))
            }
        }
    }
}
