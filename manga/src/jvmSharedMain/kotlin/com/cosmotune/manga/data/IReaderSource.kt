package com.cosmotune.manga.data

import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** A closed set of website readers. The extension catalogue never supplies code or a request URL. */
internal enum class IReaderSite(
    val pkg: String, host: String, path: String, val body: String, val chapters: String = "a[href]",
    val madara: Boolean = false,
) {
    ROYAL("ireader.royalroad.en", "www.royalroad.com", "/fiction/[0-9]+/[^/]+", ".chapter-content", "#chapters a[href]"),
    CHIREADS("ireader.chireads.fr", "chireads.com", "/category/translatedtales/[^/]+", "#content.read-txt", ".refresh-detail-chapter-list a[href]"),
    GLACE("ireader.noveldeglace.fr", "noveldeglace.com", "/roman/[^/]+", ".chapter-inner, .entry-content-chapitre"),
    FULL("ireader.novelfull.en", "novelfull.com", "/[^/]+\\.html", "#chapter-content", ".list-chapter a[href]"),
    NOVGO("ireader.allnovelfull.en", "novgo.net", "/[^/]+\\.html", "#chapter-content", "#list-chapter a[href]"),
    HALL("ireader.novelhall.en", "www.novelhall.com", "/[^/]+-[0-9]+", "#htmlContent", "#chapter-list-ul a[href]"),
    FAN("ireader.fanmtl.en", "www.fanmtl.com", "/novel/[^/]+\\.html", "#chapter-content, .chapter-content", ".chapter-list a[href]"),
    WUXIA("ireader.wuxiaworldsite.en", "wuxiaworld.site", "/novel/[^/]+", ".chapter-content .content-rendered"),
    STORY("ireader.storyseedling.en", "storyseedling.com", "/series/[0-9]+", "article .prose, .prose"),
    FICTION("ireader.fictionzone.en", "fictionzone.net", "/novel/[^/]+", ".chapter-content-refresh__body, .chapter-content"),
    SUN("ireader.sunovels.ar", "sunovels.com", "/novel/[^/]+", ".chapter-content"),
    SLEEPY("ireader.sleepytranslations.sleepytranslations.en", "sleepytranslations.com", "/series/[^/]+", ".reading-content", ".wp-manga-chapter a[href]", true),
    SONIC("ireader.sonicmtl.sonicmtl.en", "www.sonicmtl.com", "/novel/[^/]+", ".reading-content", ".wp-manga-chapter a[href]", true),
    HEAVEN("ireader.lightnovelheaven.lightnovelheaven.en", "lightnovelheaven.com", "/series/[^/]+", ".reading-content", ".wp-manga-chapter a[href]", true),
    TURKCE("ireader.turkcelightnovels.turkcelightnovels.tu", "turkcelightnovels.com", "/light-novel/[^/]+", ".reading-content", ".chapter-item a[href]");

    val origin = "https://$host"
    val bookPath = Regex("$path/?")
}

/** Plain, publicly returned HTML only. The same source drives Read, Manga, offline chapters and progress. */
internal class IReaderSource(override val config: MangaSourceConfig, client: OkHttpClient) : MangaSource, MangaTextSource {
    private val entry = IReaderDirectory.entry(config.id)
    private val site = requireNotNull(entry.profile)
    private val origin = site.origin.toHttpUrl()
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(18, TimeUnit.SECONDS).build()

    init {
        require(config.kind == IReaderDirectory.KIND && config.baseUrl == site.origin)
    }

    private fun allowed(url: HttpUrl): Boolean = url.isHttps && url.host == origin.host && url.port == 443 &&
        url.username.isEmpty() && url.password.isEmpty() && url.toString().length <= 2048

    private fun link(node: Element, attr: String = "href") = node.absUrl(attr).toHttpUrlOrNull()
        ?.takeIf(::allowed)?.newBuilder()?.fragment(null)?.build()

    private fun fetch(address: HttpUrl, form: FormBody? = null, referer: HttpUrl? = null): Document {
        var url = address
        repeat(4) {
            require(allowed(url)) { "Outside the selected provider" }
            val request = Request.Builder().url(url).header("Accept", "text/html, application/xhtml+xml")
                .header("User-Agent", "Cosmotune/1.0 (Reader catalogue)")
            if (form != null) request.post(form).header("X-Requested-With", "XMLHttpRequest")
                .tag(IReaderContents::class.java, IReaderContents)
            if (referer != null) request.header("Referer", referer.toString())
            http.newCall(request.build()).execute().use { response ->
                if (response.isRedirect && form == null) {
                    url = requireNotNull(response.header("Location")?.let { url.resolve(it) })
                    return@use
                }
                check(response.isSuccessful) { "${entry.name} returned HTTP ${response.code}. Try another source or retry later." }
                val limit = 6 * 1024 * 1024
                val bytes = response.body.byteStream().use { it.readNBytes(limit + 1) }
                check(bytes.size <= limit) { "The provider page is too large." }
                return Jsoup.parse(bytes.inputStream(), response.body.contentType()?.charset()?.name(), url.toString())
            }
        }
        error("Too many provider redirects")
    }

    private fun id(url: HttpUrl) = MessageDigest.getInstance("SHA-256")
        .digest((entry.id + url.encodedPath).toByteArray()).joinToString("") { "%02x".format(it) }

    override suspend fun browse(query: String, offset: Int): MangaBrowsePage = withContext(Dispatchers.IO) {
        val search = query.trim().take(250)
        val page = offset.coerceIn(0, 499) + 1
        val home = origin.newBuilder()
        val remote = when {
            site == IReaderSite.ROYAL -> {
                home.encodedPath(if (search.isBlank()) "/fictions/best-rated" else "/fictions/search")
                    .addQueryParameter("page", page.toString())
                if (search.isNotBlank()) home.addQueryParameter("title", search)
                true
            }
            search.isBlank() -> false
            site.madara -> { home.addQueryParameter("s", search).addQueryParameter("post_type", "wp-manga"); true }
            site == IReaderSite.FULL || site == IReaderSite.NOVGO -> {
                home.encodedPath("/search").addQueryParameter("keyword", search).addQueryParameter("page", page.toString())
                true
            }
            else -> false
        }
        val doc = fetch(home.build())
        val books = linkedMapOf<String, MangaBook>()
        for (node in doc.select("a[href]")) {
            val url = link(node) ?: continue
            if (!site.bookPath.matches(url.encodedPath) || url.query != null) continue
            val title = node.attr("title").ifBlank { node.text() }.ifBlank { node.selectFirst("img")?.attr("alt").orEmpty() }
                .trim().take(300)
            if (title.isBlank() || title.all { it.isDigit() } || MangaSourcePolicy.blocked(title)) continue
            if (!remote && !title.contains(search, true)) continue
            val img = node.selectFirst("img")
            val cover = img?.let { link(it, "data-src") ?: link(it, "src") }
            val key = id(url)
            if (books[key] == null || (cover != null && books[key]?.coverUrl == null))
                books[key] = MangaBook(key, config.id, title, url.toString(), cover?.toString(), language = entry.language)
            if (books.size >= 150) break
        }
        check(books.isNotEmpty() || search.isNotEmpty()) { "${entry.name} returned no readable listings. Try again later." }
        val next = if (remote && books.isNotEmpty() && page < 500 &&
            doc.select("a[href]").any { link(it)?.queryParameter("page") == (page + 1).toString() }) page else null
        MangaBrowsePage(books.values.toList(), next)
    }

    override suspend fun details(book: MangaBook): MangaBook = withContext(Dispatchers.IO) {
        val url = book.url.toHttpUrl()
        require(book.sourceId == config.id && allowed(url) && site.bookPath.matches(url.encodedPath))
        val doc = fetch(url)
        val path = url.encodedPath.trimEnd('/')
        val slug = path.substringAfterLast('/')
        val first = when {
            site.madara -> fetch(origin.newBuilder().encodedPath("$path/ajax/chapters/").build(), FormBody.Builder().build(), url)
            else -> doc
        }
        val found = linkedMapOf<String, MangaChapter>()
        fun collect(page: Document) {
            for (node in page.select(site.chapters)) {
                val target = link(node) ?: continue
                val p = target.encodedPath
                val valid = when (site) {
                    IReaderSite.ROYAL -> p.startsWith("$path/chapter/") || p.startsWith("/fiction/chapter/")
                    IReaderSite.CHIREADS -> p.startsWith("/translatedtales/$slug/")
                    IReaderSite.GLACE -> p.startsWith("/chapitre/")
                    IReaderSite.FAN -> p.startsWith(path.removeSuffix(".html") + "_")
                    IReaderSite.FULL, IReaderSite.NOVGO -> p.startsWith(path.removeSuffix(".html") + "/")
                    IReaderSite.WUXIA -> p.startsWith("$path/chapter-")
                    else -> p.startsWith("$path/") && p.trimEnd('/') != path && "/ajax/" !in p
                }
                if (!valid || found.containsKey(p)) continue
                val title = node.attr("title").ifBlank { node.text() }.trim().take(300)
                if (title.isBlank()) continue
                found[p] = MangaChapter(id(target), book.id, config.id, title, target.toString(),
                    language = entry.language, text = true)
                if (found.size >= 12_000) break
            }
        }
        collect(first)
        if (site == IReaderSite.FULL || site == IReaderSite.NOVGO) {
            // Fetch a single additional contents page per refresh and retain previously loaded chapters.
            val pages = doc.select("a[href]").mapNotNull { link(it)?.takeIf { to -> to.encodedPath == path }
                ?.queryParameter("page")?.toIntOrNull() }.filter { it in 2..1000 }
            val last = pages.maxOrNull() ?: 1
            val already = book.chapters.size / found.size.coerceAtLeast(1)
            if (last > 1) {
                val next = (already + 1).coerceIn(2, last)
                book.chapters.filter { it.sourceId == config.id && it.text }.forEach { chapter ->
                    chapter.url.toHttpUrlOrNull()?.takeIf(::allowed)?.let { found.putIfAbsent(it.encodedPath, chapter) }
                }
                collect(fetch(url.newBuilder().setQueryParameter("page", next.toString()).build()))
            }
        }
        check(found.isNotEmpty()) { "${entry.name} did not return a public chapter list for this title." }
        val ordered = when {
            site.madara || site == IReaderSite.TURKCE -> found.values.toList().asReversed()
            site == IReaderSite.WUXIA -> found.values.sortedBy { it.url.substringAfterLast("chapter-").trimEnd('/').toIntOrNull() ?: Int.MAX_VALUE }
            else -> found.values.toList()
        }
        val intro = doc.selectFirst("meta[name=description],meta[property=og:description]")?.attr("content").orEmpty()
        val cover = doc.selectFirst("meta[property=og:image]")?.let { link(it, "content") }
        book.copy(chapters = ordered.mapIndexed { i, chapter -> chapter.copy(number = (i + 1).toFloat()) },
            description = intro.take(2400), coverUrl = cover?.toString() ?: book.coverUrl)
    }

    override suspend fun pages(chapter: MangaChapter): List<MangaPage> = error("This chapter is text")

    override suspend fun chapterText(chapter: MangaChapter): MangaNovelChapter = withContext(Dispatchers.IO) {
        require(chapter.sourceId == config.id && chapter.text)
        val doc = fetch(chapter.url.toHttpUrl())
        val content = doc.selectFirst(site.body) ?: error("This chapter is unavailable from ${entry.name} or requires access on the source website.")
        val result = MangaNovelText.parse(content.outerHtml(), chapter.title,
            "nav, footer, aside, script, .ads, .adsbygoogle, .chapter-nav, .navigation, .comments, .d-none, [hidden]")
        check(result.blocks.any { it.text.isNotBlank() }) { "This chapter has no public text." }
        result
    }
}
