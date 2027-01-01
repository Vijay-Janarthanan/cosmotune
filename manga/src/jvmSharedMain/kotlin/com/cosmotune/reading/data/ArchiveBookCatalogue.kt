package com.cosmotune.reading.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Historical editions from library collections. An item record must advertise the actual public file. */
internal class ArchiveBookCatalogue(client: OkHttpClient) {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    suspend fun browse(query: String, offset: Int): ReadingSearchPage {
        val term = query.take(200).replace(Regex("""[^\p{L}\p{M}\p{N}]+"""), " ").trim()
        val filter = "mediatype:texts AND collection:(americana OR toronto OR europeanlibraries) AND year:[1450 TO 1929]" +
            " AND NOT collection:(inlibrary OR printdisabled) AND NOT access-restricted-item:true"
        val textFilter = if (term.isBlank()) "" else """ AND (title:"$term" OR creator:"$term")"""
        val url = ROOT.newBuilder().addPathSegment("advancedsearch.php").addQueryParameter("q", filter + textFilter)
            .addQueryParameter("rows", PAGE.toString()).addQueryParameter("page", (offset.coerceAtLeast(0) / PAGE + 1).toString())
            .addQueryParameter("sort[]", "downloads desc").addQueryParameter("output", "json")
            .apply { (listOf("identifier", "title", "creator", "language", "year", "collection") + textFlags)
                .forEach { addQueryParameter("fl[]", it) } }.build()
        val result = read(url)["response"] as? JsonObject ?: error("Internet Archive returned an invalid catalogue.")
        val total = result.value("numFound").toLongOrNull() ?: 0
        val search = BookSearchQuery(query.take(200))
        val books = (result["docs"] as? JsonArray).orEmpty().take(PAGE).mapNotNull { row ->
            val item = row as? JsonObject ?: return@mapNotNull null
            val id = item.value("identifier").takeIf(IDENTIFIER::matches) ?: return@mapNotNull null
            val title = item.value("title").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val year = item.value("year").takeIf { it.toIntOrNull() in 1450..1929 } ?: return@mapNotNull null
            val authors = item.values("creator")
            if (item.unavailableText() || !search.matches(title, authors)) return@mapNotNull null
            ReadingPublication("$ID:$id", title, authors = authors, languages = item.values("language"),
                links = listOf(ReadingLink("View on Internet Archive", ROOT.newBuilder().addPathSegment("details").addPathSegment(id).build().toString(),
                    kind = ReadingLinkKind.DETAILS)), coverUrl = "https://archive.org/services/img/$id",
                publishedDate = year, sourceId = ID)
        }
        // Page offsets refer to unfiltered records. Only the single-page total is known exactly.
        val next = (offset + PAGE).takeIf { it < total && offset >= 0 && it <= MAX_OFFSET }
        return ReadingSearchPage(ID, books, if (offset == 0 && total <= PAGE) books.size.toLong() else total, next)
    }

    private fun searchTerm(query: String) =
        query.take(200).replace('’', '\'').replace(Regex("""[^\p{L}\p{M}\p{N}']+"""), " ").trim()

    private suspend fun communityIndex(term: String, offset: Int, language: String?, audio: Boolean,
        titleOnly: String? = null): JsonObject {
        val pageSize = if (audio) 40 else COMMUNITY_PAGE
        require(offset in 0..MAX_OFFSET && offset % pageSize == 0)
        require(language == null || language.matches(Regex("[a-z]{3}")))
        if (term.length < 2 || term.none { it.isLetterOrDigit() }) return JsonObject(emptyMap())
        // Apostrophes may be represented as word boundaries in older scans.
        val titles = listOfNotNull(term, titleOnly).flatMap { listOf(it, it.replace('\'', ' ')) }
            .distinct().joinToString(" OR ") { "title:\"$it\"" }
        val media = if (audio) "mediatype:audio AND collection:opensource_audio AND format:\"VBR MP3\""
            else "mediatype:texts AND collection:opensource AND (format:\"EPUB\" OR format:\"Text PDF\" OR format:\"PDF\")"
        val filter = "$media " +
            "AND NOT (collection:(inlibrary OR printdisabled OR lendinglibrary) OR access-restricted-item:true OR noindex:true) " +
            "AND ($titles)" + (language?.let { " AND language:$it" } ?: "")
        val url = ROOT.newBuilder().addPathSegment("advancedsearch.php").addQueryParameter("q", filter)
            .addQueryParameter("rows", pageSize.toString()).addQueryParameter("page", (offset / pageSize + 1).toString())
            .addQueryParameter("sort[]", "downloads desc").addQueryParameter("output", "json")
            .apply { listOf("identifier", "title", "creator", "language", "year", "collection", "format", "subject",
                "access-restricted-item", "noindex").forEach { addQueryParameter("fl[]", it) }
                if (!audio) (listOf("imagecount", "item_size", "mediatype") + extraTextFlags)
                    .forEach { addQueryParameter("fl[]", it) }
            }.build()
        return read(url)["response"] as? JsonObject ?: error("Internet Archive returned an invalid catalogue.")
    }

    /** Community records are a separate title index. A matching row never constitutes a file offer. */
    suspend fun community(query: String, offset: Int, language: String? = null,
        preferredAuthors: List<String> = emptyList()): ReadingSearchPage {
        val term = searchTerm(query)
        // A credit can be a separate creator field or part of the title, with or without "by".
        // Keep the original phrase too. "Death by Chocolate" can itself be the whole title.
        val by = term.lastIndexOf(" by ", ignoreCase = true)
        val titleOnly = term.takeIf { by >= 2 && it.length - by > 5 }?.substring(0, by)
        val requestedCredit = titleOnly?.let { creditKey(term.substring(by + 4)) }?.takeIf { it.isNotEmpty() }
        val result = communityIndex(term, offset, language, audio = false, titleOnly = titleOnly)
        val total = result.value("numFound").toLongOrNull() ?: 0
        val match = BookSearchQuery(titleOnly ?: term)
        val wanted = (titleOnly ?: term).lowercase()
        val preferred = preferredAuthors.map(::creditKey).filter(String::isNotEmpty).toSet()
        data class Hit(val book: ReadingPublication, val title: String, val author: String, val epub: Boolean,
            val bytes: Long, val secondary: Boolean)
        val hits = (result["docs"] as? JsonArray).orEmpty().take(COMMUNITY_PAGE).mapNotNull { row ->
            val item = row as? JsonObject ?: return@mapNotNull null
            val id = item.value("identifier").takeIf(IDENTIFIER::matches) ?: return@mapNotNull null
            val title = item.value("title").take(300).trim()
            if (!item.communityText() || !match.matches(title, emptyList()) ||
                item.values("format").none { it in bookFormats }) return@mapNotNull null
            val key = searchTerm(title.lowercase().removeSuffix(".pdf").removeSuffix(".epub"))
            val byline = key.takeIf { it.startsWith("$wanted by ") }?.removePrefix("$wanted by ")
            val authors = item.values("creator").filter(String::isNotBlank)
            if (requestedCredit != null && !key.contains(term, ignoreCase = true) &&
                authors.none { creditKey(it) == requestedCredit } &&
                !(key.startsWith("$wanted ") && creditKey(key.removePrefix("$wanted ")) == requestedCredit)) {
                return@mapNotNull null
            }
            val book = ReadingPublication("$COMMUNITY:$id", title, authors, item.values("language"),
                coverUrl = "https://archive.org/services/img/$id", sourceId = COMMUNITY,
                publishedDate = item.value("year").ifBlank { null },
                scanImages = item.scanImages(),
                links = listOf(ReadingLink("View on Internet Archive", "https://archive.org/details/$id", kind = ReadingLinkKind.DETAILS)))
            val names = authors.ifEmpty { listOfNotNull(byline) }.map(::creditKey)
            val credit = names.firstOrNull { it in preferred } ?: names.firstOrNull().orEmpty()
            Hit(book, key, credit, "EPUB" in item.values("format"),
                item.value("item_size").toLongOrNull()?.takeIf { it > 0 } ?: 0L,
                secondaryText.containsMatchIn(key) || item.values("subject").any {
                    secondaryText.containsMatchIn(it) || excluded.matches(it.trim())
                })
        }.distinctBy { it.book.id }
        // Compare length only after checking title and attribution. Image count can distinguish a few
        // scanned pages from a much longer edition. Total item size includes covers and derivative files.
        val credits = hits.filter { !it.secondary && it.author.isNotBlank() }.groupingBy { it.author }.eachCount()
        val books = hits.sortedWith(compareBy<Hit> { it.secondary }
            .thenByDescending { it.author in preferred }
            .thenByDescending {
                when {
                    it.title == wanted || it.title.startsWith("$wanted by ") -> 2
                    it.title.startsWith("$wanted ") -> 1
                    else -> 0
                }
            }
            // Keep short works searchable, but put a handful of scanned images behind other copies.
            .thenBy { it.book.scanImages in 1..15 }
            .thenByDescending { (credits[it.author] ?: 0) > 1 }
            .thenByDescending { it.book.scanImages ?: 0 }
            .thenByDescending { it.title == wanted }
            .thenByDescending { it.author.isNotEmpty() }
            .thenByDescending { it.epub }
            .thenByDescending { it.bytes }).map { it.book }
        val next = (offset + COMMUNITY_PAGE).takeIf { it < total && it <= MAX_OFFSET }
        return ReadingSearchPage(COMMUNITY, books, if (offset == 0 && next == null) books.size.toLong() else total, next)
    }

    /** Bound the detail lookups. Plain title matches can be anything from a podcast to a film score. */
    suspend fun recordings(query: String): List<ReadingAudiobook> = coroutineScope {
        val term = searchTerm(query)
        val match = BookSearchQuery(term)
        val docs = communityIndex(term, 0, null, audio = true)["docs"] as? JsonArray
        val candidates = docs.orEmpty().filterIsInstance<JsonObject>().filter { item ->
            item.spokenWord() && match.matches(item.value("title"), emptyList()) &&
                IDENTIFIER.matches(item.value("identifier"))
        }.distinctBy { it.value("identifier") }.sortedByDescending { it.value("title").contains("unabridged", true) }
        // A series can have more than four volumes, and popular bundles can fail the single-file check.
        // Keep concurrency separate from how many candidates we can verify for one submitted search.
        val slots = Semaphore(4)
        candidates.take(12).map { item ->
            async {
                try { slots.withPermit { recording(item.value("identifier")) }?.takeIf { match.matches(it.title, emptyList()) } }
                catch (e: CancellationException) { throw e }
                catch (_: java.io.IOException) { null }
                catch (_: IllegalArgumentException) { null }
                catch (_: IllegalStateException) { null }
            }
        }.awaitAll().filterNotNull()
    }

    /** A single, complete spoken-word file. Never concatenate unrelated books from a series pack. */
    suspend fun recording(id: String): ReadingAudiobook? {
        require(IDENTIFIER.matches(id))
        val root = read(ROOT.newBuilder().addPathSegment("metadata").addPathSegment(id).build())
        val meta = root["metadata"] as? JsonObject ?: return null
        if (root.restricted() || meta.value("identifier") != id || meta.value("mediatype") != "audio" || !meta.spokenWord()) return null
        val file = (root["files"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .singleOrNull { it.value("source") == "original" && it.value("name").endsWith(".mp3", true) } ?: return null
        val name = file.value("name")
        if (file.restricted() || file.value("format") != "VBR MP3" || name.length > 240 ||
            name.any { it == '/' || it == '\\' || it.isISOControl() } || excluded.containsMatchIn(name.replace('_', ' ')) ||
            file.value("size").toLongOrNull() !in 1L..4_294_967_296L) return null
        val duration = ReadingAudioLibrary.length(file.value("length"))
        if (duration <= 0 || duration == Long.MAX_VALUE) return null
        val title = meta.value("title").take(300)
        val url = ROOT.newBuilder().addPathSegment("download").addPathSegment(id).addPathSegment(name).build()
        return ReadingAudiobook("archiveaudio:$id", title, meta.values("creator").joinToString(", ").take(300),
            coverUrl = "https://archive.org/services/img/$id", source = ReadingAudioSource.ARCHIVE, remoteId = id,
            tracks = listOf(ReadingAudioTrack(url.toString(), title, duration)))
    }

    suspend fun details(publication: ReadingPublication): ReadingPublication {
        val id = requireNotNull(itemId(publication))
        val root = read(ROOT.newBuilder().addPathSegment("metadata").addPathSegment(id).build())
        if (publication.sourceId == COMMUNITY) {
            val meta = (root["metadata"] as? JsonObject)?.takeIf {
                it.value("identifier") == id && it.value("mediatype") == "texts" && it.communityText() && !root.unavailableText()
            }
            val links = if (meta == null) emptyList() else fileLinks(root, id, community = true)
            return publication.copy(scanImages = meta?.scanImages() ?: publication.scanImages,
                links = links + publication.links.filter { it.kind == ReadingLinkKind.DETAILS &&
                it.url == "https://archive.org/details/$id" })
        }
        return publication.copy(links = publication.links.filter { it.kind != ReadingLinkKind.ACQUIRE } + editions(root, id))
    }

    private suspend fun read(url: HttpUrl): JsonObject =
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).awaitReading(retryHeaders = true) {
            Json.parseToJsonElement(it.catalogueText(8 * 1024 * 1024)).jsonObject
        }

    companion object {
        const val ID = "internetarchive"
        const val COMMUNITY = "archivecommunity"
        const val COMMUNITY_NAME = "Internet Archive · Community"
        private const val COMMUNITY_PAGE = 80
        private val bookFormats = setOf("EPUB", "PDF", "Text PDF", "Additional PDF")
        private val excluded = Regex("""(?i)\b(?:fan\s*fic(?:tion)?|summary|summaries|study guide|game guide|walkthrough|patch|renderer|gameplay|software|workbook|preview|excerpt|sample|website captures)\b""")
        private val unavailable = setOf("inlibrary", "printdisabled", "lendinglibrary")
        private val extraTextFlags = listOf("is_dark", "private", "nodownload", "stream_only")
        private val textFlags = listOf("access-restricted-item", "noindex") + extraTextFlags
        private val enabledFlags = setOf("true", "1", "yes")
        private val secondaryText = Regex("""(?i)\b(?:book review|commentary|analysis|discussion guide|reading guide|lesson plan|worksheets?|printables?|abridged|chapter\s+\d+)\b""")
        private fun JsonObject.scanImages() = value("imagecount").toIntOrNull()?.takeIf { it in 1..1_000_000 }
        private fun creditKey(credit: String): String {
            val parts = credit.substringBeforeLast(", ", credit).takeIf { credit.substringAfterLast(", ").firstOrNull()?.isDigit() == true }
                ?: credit
            val name = if (parts.count { it == ',' } == 1) parts.substringAfter(',') + parts.substringBefore(',') else parts
            return name.lowercase().filter(Char::isLetterOrDigit)
        }
        private fun JsonObject.unavailableText() = values("collection").any { it.trim().lowercase() in unavailable } ||
            textFlags.any { key -> values(key).any { it.trim().lowercase() in enabledFlags } }

        private fun JsonObject.communityText() = "opensource" in values("collection") && !unavailableText() &&
            values("mediatype").all { it == "texts" } && !excluded.containsMatchIn(value("title").replace('_', ' '))

        private fun JsonObject.restricted() = flag("access-restricted-item") || flag("is_dark") || flag("noindex") ||
            flag("private") || flag("nodownload") || flag("stream_only")
        private val narration = Regex("""(?i)\b(audio[\s-]?books?|narrated by|read by|unabridged)\b""")
        private val otherAudio = Regex("""(?i)\b(music|review|commentary|analysis|soundtrack|playlist|theme|soundscape|podcast|trailer|piano|songs?|score)\b""")
        private fun JsonObject.spokenWord(): Boolean {
            val title = value("title")
            val tags = title + " " + values("subject").joinToString(" ")
            return publicCommunityItem("opensource_audio") && title.isNotBlank() && narration.containsMatchIn(tags) &&
                !excluded.containsMatchIn(title) && !otherAudio.containsMatchIn(tags)
        }
        private fun JsonObject.publicCommunityItem(collection: String = "opensource"): Boolean {
            val collections = values("collection")
            return collection in collections && collections.none { it in unavailable } && !restricted()
        }
        private const val PAGE = 24
        private const val MAX_OFFSET = 4800
        private val ROOT = "https://archive.org/".toHttpUrl()
        private val IDENTIFIER = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,159}")
        private val FILE_HOST = Regex("(?:ia|dn)\\d+\\.(?:us|eu|ca)\\.archive\\.org")
        private val COLLECTIONS = setOf("americana", "toronto", "europeanlibraries")

        fun itemId(publication: ReadingPublication): String? = publication.id.substringAfter(':', "")
            .takeIf { publication.sourceId in setOf(ID, COMMUNITY) && publication.id.substringBefore(':') == publication.sourceId &&
                IDENTIFIER.matches(it) }

        fun editions(root: JsonObject, id: String): List<ReadingLink> {
            val metadata = root["metadata"] as? JsonObject ?: return emptyList()
            val year = (metadata.value("year").ifBlank { metadata.value("date") }).take(4).toIntOrNull()
            val collections = metadata.values("collection")
            if (metadata.value("identifier") != id || !IDENTIFIER.matches(id) || year !in 1450..1929 ||
                collections.none(COLLECTIONS::contains) || metadata.unavailableText() || root.unavailableText()) return emptyList()
            return fileLinks(root, id, community = false).distinctBy { it.mediaType }.sortedBy { it.mediaType }
        }

        private fun fileLinks(root: JsonObject, id: String, community: Boolean): List<ReadingLink> {
            val links = (root["files"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { file ->
                val name = file.value("name")
                val size = file.value("size").toLongOrNull()
                if (file.unavailableText() || name.isBlank() || name.length > 220 ||
                    (community && (excluded.containsMatchIn(name.replace('_', ' ')) || name.endsWith("_lcp.epub", true))) ||
                    name.any { it == '/' || it == '\\' || it.isISOControl() } || size !in 1L..512L * 1024 * 1024 ||
                    Regex("(?i)(?:^|[._ -])(?:preview|sample|encrypted|protected)(?:[._ -]|$)").containsMatchIn(name)) return@mapNotNull null
                val mime = when {
                    file.value("format") == "EPUB" && name.endsWith(".epub", true) -> "application/epub+zip"
                    file.value("format") in setOf("PDF", "Text PDF", "Additional PDF") && name.endsWith(".pdf", true) -> "application/pdf"
                    else -> return@mapNotNull null
                }
                val title = if (community) name.substringBeforeLast('.').removeSuffix(".pdf").replace('_', ' ') else ""
                ReadingLink(title, ROOT.newBuilder().addPathSegment("download").addPathSegment(id).addPathSegment(name).build().toString(),
                    mime, kind = ReadingLinkKind.ACQUIRE)
            }.distinctBy { it.url }
            return if (!community) links else links.sortedWith { a, b ->
                ReadingConvert.natural(a.title, b.title).takeIf { it != 0 } ?: a.mediaType.compareTo(b.mediaType)
            }
        }

        fun isEdition(url: HttpUrl, id: String): Boolean = url.isHttps && url.port == 443 && url.host == ROOT.host &&
            url.query == null && url.pathSegments.size == 3 && url.pathSegments[0] == "download" &&
            url.pathSegments[1] == id && url.pathSegments[2].substringAfterLast('.').lowercase() in setOf("pdf", "epub")

        fun isRedirect(original: HttpUrl, target: HttpUrl): Boolean {
            val id = original.pathSegments[1]
            if (!target.isHttps || target.port != 443 || target.query != null) return false
            val sameFile = target.pathSegments.takeLast(2) == original.pathSegments.takeLast(2)
            return sameFile && (isEdition(target, id) || FILE_HOST.matches(target.host) &&
                target.pathSegments.size == 4 && target.pathSegments[0].all(Char::isDigit) && target.pathSegments[1] == "items")
        }

        private fun JsonObject.value(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        private fun JsonObject.values(key: String) = when (val field = this[key]) {
            is JsonArray -> field.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> listOfNotNull(field.contentOrNull)
            else -> emptyList()
        }
        private fun JsonObject.flag(key: String) = value(key).lowercase() in setOf("true", "1", "yes")
    }
}
