package com.cosmotune.podio

/**
 * Some publisher feeds contain years of daily episodes in a single document. At the network
 * limit keep the complete entries, leaving the partial last one out. The normal XML parser
 * still validates the resulting document, resolves links and establishes episode identities.
 */
internal fun completePodcastEntries(prefix: String): String {
    var cursor = 0
    var end = -1
    var closing = ""
    while (cursor < prefix.length) {
        val tag = prefix.indexOf('<', cursor)
        if (tag < 0) break
        // Notes often contain quoted markup. Never use an apparent closing tag inside it.
        val terminator = when {
            prefix.startsWith("<![CDATA[", tag) -> "]]>"
            prefix.startsWith("<!--", tag) -> "-->"
            prefix.startsWith("<?", tag) -> "?>"
            else -> ">"
        }
        val stop = prefix.indexOf(terminator, tag + 1)
        if (stop < 0) break
        cursor = stop + terminator.length
        if (prefix.startsWith("</item>", tag)) {
            end = cursor
            closing = "</channel></rss>"
        } else if (prefix.startsWith("</entry>", tag)) {
            end = cursor
            closing = "</feed>"
        }
    }
    require(end > 0) { "The feed is too large to read a complete episode" }
    return prefix.substring(0, end) + closing
}
