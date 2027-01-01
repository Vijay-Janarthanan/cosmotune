package com.cosmotune.reading.data

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

/** Only publisher-advertised editions. Loading a shelf fetches metadata, never the books themselves. */
internal class FullBookCatalogue(client: OkHttpClient) {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS).build()
    private val index = http.newBuilder().callTimeout(6, TimeUnit.SECONDS).build()
    private val opds = GutenbergBookCatalogue(client)

    suspend fun gutenberg(query: String, offset: Int, language: String?): ReadingSearchPage {
        require(offset in 0..100_000 && offset % PAGE == 0 && query.length <= 500)
        require(language == null || language.matches(Regex("[a-z]{2}")))
        val url = "https://gutendex.com/books/".toHttpUrl().newBuilder().apply {
            if (offset > 0) addQueryParameter("page", (offset / PAGE + 1).toString())
            if (query.isNotBlank()) addQueryParameter("search", query.trim())
            if (language != null) addQueryParameter("languages", language)
        }.build()
        return try {
            index.newCall(Request.Builder().url(url).build()).awaitReading { response ->
                val root = Json.parseToJsonElement(response.catalogueText(2 * 1024 * 1024)).jsonObject
                val rows = root["results"] as? JsonArray ?: error("Missing book index")
                val books = rows.take(PAGE).mapNotNull { (it as? JsonObject)?.gutenbergBook() }.distinctBy { it.id }
                    .matchingWorks(query)
                // Always reconstruct the next request here. Never follow an arbitrary URL from JSON.
                val next = (offset + PAGE).takeIf { it <= 100_000 && root.text("next").isNotEmpty() }
                val total = if (offset == 0 && next == null) books.size.toLong() else root.text("count").toLongOrNull()
                ReadingSearchPage("gutendex", books, total ?: books.size.toLong(), next)
            }
        } catch (e: CancellationException) { throw e }
        catch (failure: Exception) {
            // Don't change language or mix two differently ordered catalogues in the middle of paging.
            if (offset != 0 || language != null) throw failure
            officialPage(query, 0)
        }
    }

    suspend fun officialPage(query: String, offset: Int): ReadingSearchPage {
        require(offset in 0..24_975 && offset % 25 == 0)
        val page = opds.browse(query, offset / 25 + 1)
        val books = page.publications
        return ReadingSearchPage("gutenberg", books, books.size.toLong(),
            (offset + 25).takeIf { page.next != null && it <= 24_975 })
    }

    suspend fun tamil(query: String, offset: Int): ReadingSearchPage {
        require(offset in 0..12_000 && offset % TAMIL_PAGE == 0 && query.length <= 500)
        val page = offset / TAMIL_PAGE + 1
        val url = "https://freetamilebooks.com/wp-json/wp/v2/ebooks".toHttpUrl().newBuilder()
            .addQueryParameter("per_page", TAMIL_PAGE.toString()).addQueryParameter("page", page.toString())
            .addQueryParameter("_fields", "id,link,title,content")
            .apply { if (query.isNotBlank()) addQueryParameter("search", query.trim()) }.build()
        return http.newCall(Request.Builder().url(url).build()).awaitReading { response ->
            val items = Json.parseToJsonElement(response.catalogueText(3 * 1024 * 1024)).jsonArray
            val books = items.take(TAMIL_PAGE).mapNotNull { (it as? JsonObject)?.tamilBook() }.distinctBy { it.id }
            val pages = response.header("X-WP-TotalPages")?.toIntOrNull() ?: page
            ReadingSearchPage(TAMIL, books, response.header("X-WP-Total")?.toLongOrNull() ?: books.size.toLong(),
                (offset + TAMIL_PAGE).takeIf { items.isNotEmpty() && page < pages && it <= 12_000 })
        }
    }

    companion object {
        const val NAME = "Free books"
        const val TAMIL = "freetamilebooks"
        const val TAMIL_NAME = "Free Tamil Ebooks"
        private const val PAGE = 32
        private const val TAMIL_PAGE = 12
        private const val PG = "https://www.gutenberg.org"
        private val archiveId = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,159}")
        private val author = Regex("""^(?:நூலாசிரியர்|ஆசிரியர்|எழுதியவர்|Author)\s*[:：\-–]\s*(.+)$""", RegexOption.IGNORE_CASE)
        private val sample = Regex("""(?i)(?:^|[._ -])(?:sample|excerpt|preview)(?:[._ -]|$)""")
        private val fileLabel = Regex("""(?i)([^\s<>]+)\.(epub|pdf)\b""")
        private val slugFormat = Regex("""-(epub|pdf)(?:-\d+)?$""")
        internal fun tamilQuery(query: String) = query.any { it in '\u0B80'..'\u0BFF' }

        private fun List<ReadingPublication>.matchingWorks(query: String): List<ReadingPublication> {
            if (query.isBlank()) return this
            val search = BookSearchQuery(query)
            return filter { book -> search.matches(book.title, book.authors) }
        }
        private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        private fun JsonObject.rendered(key: String) = (this[key] as? JsonObject)?.text("rendered").orEmpty()
        private fun JsonObject.gutenbergBook(): ReadingPublication? {
            if (text("copyright") != "false" || text("media_type") != "Text") return null
            val id = text("id").toIntOrNull()?.takeIf { it in 1..9_999_999 } ?: return null
            val title = text("title").takeIf { it.isNotBlank() && !sample.containsMatchIn(it) } ?: return null
            val formats = this["formats"] as? JsonObject ?: return null
            val epub = formats.text("application/epub+zip")
            if (epub !in listOf("$PG/ebooks/$id.epub3.images", "$PG/ebooks/$id.epub.images", "$PG/ebooks/$id.epub.noimages",
                    "$PG/cache/epub/$id/pg$id-images-3.epub", "$PG/cache/epub/$id/pg$id-images.epub")) return null
            val authors = (this["authors"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("name")?.takeIf(String::isNotBlank) }
            val languages = (this["languages"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            return ReadingPublication("gutenberg:$id", title, authors, languages, sourceId = "gutenberg",
                coverUrl = "$PG/cache/epub/$id/pg$id.cover.medium.jpg",
                links = listOf(ReadingLink("", epub, "application/epub+zip", kind = ReadingLinkKind.ACQUIRE),
                    ReadingLink("Project Gutenberg", "$PG/ebooks/$id", kind = ReadingLinkKind.DETAILS)))
        }

        private fun HttpUrl.publisher(path: String) = isHttps && host == "freetamilebooks.com" && port == 443 &&
            username.isEmpty() && password.isEmpty() && fragment == null && pathSegments.firstOrNull() == path

        private fun JsonObject.tamilBook(): ReadingPublication? {
            val details = text("link").toHttpUrlOrNull()?.takeIf { it.publisher("ebooks") } ?: return null
            val title = Jsoup.parseBodyFragment(rendered("title")).text().takeIf(String::isNotBlank) ?: return null
            val doc = Jsoup.parseBodyFragment(rendered("content"))
            val links = doc.select("a[href]").mapNotNull { a -> a.attr("href").toHttpUrlOrNull()?.let { it to a.text() } }
            val id = links.firstNotNullOfOrNull { (url, _) ->
                url.pathSegments.getOrNull(1)?.takeIf { url.isHttps && url.host == "archive.org" &&
                    url.pathSegments.firstOrNull() == "details" && archiveId.matches(it) }
            } ?: return null
            val files = links.mapNotNull { (link, label) ->
                val url = link.newBuilder().query(null).build()
                // WordPress truncates long Tamil slugs to a number. The download label still lists the actual file.
                val slug = url.pathSegments.getOrNull(1) ?: return@mapNotNull null
                val file = fileLabel.find(label)
                val format = file?.groupValues?.get(2)?.lowercase() ?: slugFormat.find(slug)?.groupValues?.get(1)
                    ?: return@mapNotNull null
                if (sample.containsMatchIn(label) || !isTamilDownload(url, format)) return@mapNotNull null
                when (format) {
                    "epub" -> ReadingLink("", url.toString(), "application/epub+zip", kind = ReadingLinkKind.ACQUIRE)
                    "pdf" -> {
                        val size = if (Regex("""(?i)6[\s_-]*inch""").containsMatchIn("$slug $label")) "Mobile" else "A4"
                        ReadingLink(size, url.toString(), "application/pdf", kind = ReadingLinkKind.ACQUIRE)
                    }
                    else -> null
                }
            }.distinctBy { it.url }.sortedBy { it.mediaType }
            if (files.isEmpty()) return null
            val writer = doc.select("p").firstNotNullOfOrNull { author.matchEntire(it.text())?.groupValues?.get(1) }
            val cover = doc.select("img[src]").firstNotNullOfOrNull {
                it.attr("src").toHttpUrlOrNull()?.takeIf { url -> url.publisher("wp-content") && url.encodedPath.startsWith("/wp-content/uploads/") }
            }
            return ReadingPublication("$TAMIL:$id", title, listOfNotNull(writer), listOf("ta"), sourceId = TAMIL,
                coverUrl = cover?.toString(), links = files + ReadingLink(TAMIL_NAME, details.toString(), kind = ReadingLinkKind.DETAILS))
        }

        fun isTamilDownload(url: HttpUrl, format: String): Boolean {
            val slug = url.pathSegments.getOrNull(1) ?: return false
            return url.publisher("download") && url.query == null && url.pathSegments.drop(2).all { it.isEmpty() } &&
                format in setOf("epub", "pdf") && !sample.containsMatchIn(slug) &&
                slug.matches(Regex("""[\p{L}\p{M}\p{N}_-]{1,300}""")) &&
                (slugFormat.find(slug)?.groupValues?.get(1) ?: format) == format
        }

        /** The publisher redirects to its named Archive item, then to a mirror of that exact file. */
        fun isTamilRedirect(publicationId: String, from: HttpUrl, to: HttpUrl, format: String): Boolean {
            val id = publicationId.removePrefix("$TAMIL:")
            if (id == publicationId || !archiveId.matches(id)) return false
            val name = to.pathSegments.last()
            if (!name.endsWith(".$format", true) || sample.containsMatchIn(name) ||
                name.any { it == '/' || it == '\\' || it.isISOControl() }) return false
            return if (isTamilDownload(from, format)) ArchiveBookCatalogue.isEdition(to, id)
                else ArchiveBookCatalogue.isEdition(from, id) && ArchiveBookCatalogue.isRedirect(from, to)
        }
    }
}
