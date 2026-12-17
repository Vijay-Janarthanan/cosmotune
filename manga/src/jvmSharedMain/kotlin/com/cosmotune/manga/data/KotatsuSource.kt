package com.cosmotune.manga.data

import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.parsers.MangaParser
import org.koitharu.kotatsu.parsers.exception.AuthRequiredException
import org.koitharu.kotatsu.parsers.exception.ContentUnavailableException
import org.koitharu.kotatsu.parsers.exception.NotFoundException
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import org.koitharu.kotatsu.parsers.ParsersBundle
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.MangaState
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.model.Manga as ParserBook
import org.koitharu.kotatsu.parsers.model.MangaChapter as ParserChapter

/** A source failure the reader can act on; the message is shown as is. */
class MangaSourceFailure(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/**
 * One pinned Kotatsu parser behind the shared [MangaSource] contract, on Android and the desktop JVM alike.
 * [parserOverride] exists for offline tests; the app always builds the parser from the pinned catalogue.
 */
class KotatsuSource(override val config: MangaSourceConfig, private val context: ParserContext, parserOverride: MangaParser? = null) : MangaSource {
    internal val bundle = context.parsers
    private val source = requireNotNull(bundle.findSource(config.id.removePrefix("kotatsu:"))) { "This source was removed from the active parser catalogue. Choose another source." }
        .also { require(allowed(it)) { "This manga source is excluded by the source filter." } }
    val parser = parserOverride ?: context.parserUpdates.newParser(bundle, source, context)
    override val verificationWebsite: String get() = parser.domain.let { if ("://" in it) it else "https://$it" }

    /** The language chosen for a multi-language source, as a BCP 47 tag in the source settings; blank for the source's default. */
    private val locale: Locale? get() = config.settings[LOCALE]?.takeIf { it.isNotBlank() }?.let(Locale::forLanguageTag)

    override suspend fun browse(query: String, offset: Int): MangaBrowsePage = guarded {
        if (query.isNotBlank() && !parser.filterCapabilities.isSearchSupported) throw MangaSourceFailure("${config.name} does not support search. Clear the search to browse it.")
        val results = parser.getList(offset, parser.availableSortOrders.first(), MangaListFilter(query = query.takeIf { it.isNotBlank() }, locale = locale))
        browsePage(results, offset)
    }
    override suspend fun details(book: MangaBook): MangaBook = guarded { convert(parser.getDetails(raw(book))).copy(addedAtMs = book.addedAtMs) }

    override suspend fun related(book: MangaBook): List<MangaBook> = guarded { parser.getRelatedManga(raw(book)).map(::convert).filter { it.id != book.id }.take(30) }

    override val orders: Set<MangaListOrder> get() = ORDERS.filterValues { it in parser.availableSortOrders }.keys

    override suspend fun catalogue(order: MangaListOrder, offset: Int): MangaBrowsePage = guarded {
        val sort = ORDERS[order]?.takeIf { it in parser.availableSortOrders } ?: parser.availableSortOrders.first()
        val results = parser.getList(offset, sort, MangaListFilter(locale = locale))
        browsePage(results, offset)
    }

    // Advance by the raw server page size even when the same entry was returned twice.
    private fun browsePage(results: List<ParserBook>, offset: Int) =
        MangaBrowsePage(results.distinctBy { it.id }.map(::convert), if (results.isEmpty()) null else offset + results.size)

    private fun raw(book: MangaBook): ParserBook = ParserBook(
            id = book.id.substringAfterLast(':').toLong(), title = book.title, altTitles = book.parserData?.alternateTitles.orEmpty(),
            url = book.url, publicUrl = book.parserData?.publicUrl ?: book.url, rating = book.parserData?.rating ?: -1f,
            contentRating = book.parserData?.contentRating?.let { ContentRating.valueOf(it) }, coverUrl = book.coverUrl,
            tags = book.parserData?.tagKeys.orEmpty().map { (key, title) -> MangaTag(title, key, source) }.toSet(),
            state = book.parserData?.state?.let { MangaState.valueOf(it) }, authors = book.authors.toSet(), source = source,
        )
    override suspend fun pages(chapter: MangaChapter): List<MangaPage> = guarded {
        val raw = ParserChapter(
            id = chapter.id.substringAfterLast(':').toLong(), title = chapter.title, number = chapter.number,
            volume = chapter.volume, url = chapter.url, scanlator = chapter.scanlator, uploadDate = chapter.uploadDate,
            branch = chapter.branch, source = source,
        )
        val headers = parser.getRequestHeaders().toMap()
        parser.getPages(raw).map { page -> MangaPage("${config.id}:page:${page.id}", url = parser.getPageUrl(page), headers = headers) }
    }

    /** The languages a multi-language source can filter its catalogue by; empty for a single-language source. */
    override suspend fun languages(): List<String> = guarded {
        if (config.language.isNotBlank()) emptyList()
        else parser.getFilterOptions().availableLocales.map { it.toLanguageTag() }.filter { it.isNotBlank() && it != "und" }.distinct().sorted()
    }

    private suspend fun <T> guarded(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        try { context.parserUpdates.using(bundle, block) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: AuthRequiredException) {
            throw MangaSourceFailure("${config.name} requires signing in on its website. You can try Website verification in Manga sources; browser sessions and account-specific source APIs are not supported by every website.", failure)
        }
        catch (failure: TooManyRequestExceptions) { throw MangaSourceFailure("${config.name} is limiting requests. Wait a minute, then retry.", failure) }
        catch (failure: NotFoundException) { throw MangaSourceFailure("${config.name} no longer has this page. Refresh the series or search again.", failure) }
        catch (failure: ContentUnavailableException) { throw MangaSourceFailure(failure.message ?: "${config.name} has made this content unavailable.", failure) }
    }

    private fun convert(raw: ParserBook): MangaBook {
        val id = "${config.id}:${raw.id}"
        return MangaBook(
            id = id, sourceId = config.id, title = raw.title, url = raw.url,
            coverUrl = raw.largeCoverUrl ?: raw.coverUrl, authors = raw.authors.toList(),
            description = raw.description.orEmpty(), tags = raw.tags.map { it.title }, language = config.language,
            chapters = raw.chapters.orEmpty().distinctBy { it.id }.map { chapter ->
                MangaChapter("${config.id}:chapter:${chapter.id}", id, config.id,
                    chapter.title ?: "Chapter ${chapter.number}", chapter.url, chapter.number, chapter.branch.orEmpty(),
                    volume = chapter.volume, scanlator = chapter.scanlator, uploadDate = chapter.uploadDate, branch = chapter.branch)
            },
            parserData = MangaParserBookData(raw.publicUrl, raw.altTitles, raw.rating, raw.contentRating?.name, raw.state?.name,
                raw.tags.associate { it.key to it.title }),
        )
    }
    companion object {
        const val LOCALE = MANGA_LANGUAGE_SETTING
        private val ORDERS = mapOf(
            MangaListOrder.LATEST to org.koitharu.kotatsu.parsers.model.SortOrder.UPDATED,
            MangaListOrder.POPULAR to org.koitharu.kotatsu.parsers.model.SortOrder.POPULARITY,
            MangaListOrder.TOP_DAY to org.koitharu.kotatsu.parsers.model.SortOrder.POPULARITY_TODAY,
            MangaListOrder.TOP_WEEK to org.koitharu.kotatsu.parsers.model.SortOrder.POPULARITY_WEEK,
            MangaListOrder.TOP_MONTH to org.koitharu.kotatsu.parsers.model.SortOrder.POPULARITY_MONTH,
        )
        fun catalogue(bundle: ParsersBundle = bundledParsers()): List<MangaSourceDescriptor> = bundle.sources.filter { !it.isBroken && allowed(it) }.map {
            MangaSourceDescriptor("kotatsu:${it.name}", it.title, it.locale)
        }.filterNot { MangaSourcePolicy.blocked(it.id, it.title) }.sortedWith(compareBy({ it.language }, { it.title }))
        internal fun allowed(source: org.koitharu.kotatsu.parsers.model.ParserMangaSource): Boolean =
            source.contentType !in setOf(org.koitharu.kotatsu.parsers.model.ContentType.HENTAI,
                org.koitharu.kotatsu.parsers.model.ContentType.IMAGE_SET, org.koitharu.kotatsu.parsers.model.ContentType.ARTIST_CG,
                org.koitharu.kotatsu.parsers.model.ContentType.GAME_CG, org.koitharu.kotatsu.parsers.model.ContentType.BOOK) &&
            !MangaSourcePolicy.blocked(source.name, source.title)
    }
}
