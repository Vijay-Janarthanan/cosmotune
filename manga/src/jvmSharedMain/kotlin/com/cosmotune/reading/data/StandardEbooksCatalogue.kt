package com.cosmotune.reading.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.jsoup.Jsoup

/** The public Atom feed, which advertises DRM-free editions as enclosures. */
internal class StandardEbooksCatalogue(client: OkHttpClient) {
    class VerificationRequired : IllegalStateException(
        "Standard Ebooks needs browser verification. Download the EPUB on its site, then import it into Read."
    )

    private val catalogue = PersonalOpdsCatalogue(ID, "https://standardebooks.org/feeds/atom/new-releases", client = client)

    suspend fun browse(): ReadingCataloguePage {
        val page = catalogue.browse()
        return page.copy(publications = page.publications.mapNotNull { publication ->
            val editions = publication.links.filter {
                it.relation == "enclosure" && it.mediaType == EPUB && it.url.toHttpUrlOrNull()?.let(::isEditionUrl) == true
            }
            val edition = editions.firstOrNull { it.title.contains("compatible", ignoreCase = true) }
                ?: editions.firstOrNull() ?: return@mapNotNull null
            publication.copy(
                id = "$ID:${publication.id}",
                links = publication.links.filter { it.kind == ReadingLinkKind.DETAILS } + edition.copy(kind = ReadingLinkKind.ACQUIRE),
                accessEvidence = "source-advertised-acquisition",
            )
        })
    }

    companion object {
        const val ID = "standardebooks"
        const val EPUB = "application/epub+zip"

        fun isEditionUrl(url: HttpUrl): Boolean = url.isHttps && url.host == "standardebooks.org" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
            url.encodedPath.startsWith("/ebooks/") && "/downloads/" in url.encodedPath && url.encodedPath.endsWith(".epub")

        /** The publisher's immediate XHTML refresh supplies a temporary token for this exact EPUB. */
        fun downloadRefresh(edition: HttpUrl, html: String): HttpUrl? {
            if (!isEditionUrl(edition)) return null
            val meta = Jsoup.parse(html).head().select("meta[http-equiv=refresh]").singleOrNull() ?: return null
            val target = immediateRefresh.matchEntire(meta.attr("content").trim())?.groupValues?.get(1) ?: return null
            return edition.resolve(target)?.takeIf {
                isEditionUrl(it) && it.encodedPath == edition.encodedPath && it.querySize == 1 &&
                    !it.queryParameter("download-token").isNullOrBlank()
            }
        }

        private val immediateRefresh = Regex("""0\s*;\s*url\s*=\s*(\S+)""", RegexOption.IGNORE_CASE)
    }
}
