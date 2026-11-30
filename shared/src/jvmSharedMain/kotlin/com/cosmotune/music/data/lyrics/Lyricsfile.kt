package com.cosmotune.music.data.lyrics

/**
 * LRCLIB's word-synced lyrics: the `lyricsfile` field of a `get` or `search` answer, a Lyricsfile 1.0 document
 * (https://github.com/tranxuanthang/lyricsfile, YAML):
 *
 * ```
 * version: '1.0'
 * lines:
 *   - text: 'Sailing on the tide'
 *     start_ms: 12000
 *     end_ms: 15500
 *     words:
 *       - text: 'Sailing '
 *         start_ms: 12000
 *         end_ms: 12800
 * ```
 *
 * Only the part Cosmotune needs is read, by a small reader of its own (no YAML library): block maps and lists, plain, single-
 * and double-quoted text (also wrapped over several lines), `|` and `>` blocks (skipped), and `[]`. The result is enhanced LRC
 * ([toEnhancedLrc]), so word timing reaches the player through the same reader as every other word-timed lyrics. Word starts
 * are what the format guarantees; a word runs until the next one starts, and the last until the line's `end_ms`.
 */
internal object Lyricsfile {

    private const val DEFAULT_WORD_MS = 500L

    /** The document as enhanced LRC, or null when it is not a Lyricsfile 1.0 with at least one timed line. */
    fun toEnhancedLrc(yaml: String): String? {
        val root = (MiniYaml.parse(yaml) as? Map<*, *>) ?: return null
        if (root["version"] != "1.0") return null
        val lines = (root["lines"] as? List<*>)?.mapNotNull { it as? Map<*, *> } ?: return null
        val out = lines.mapNotNull(::lineOf).sortedBy { it.first }.map { it.second }
        return out.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    private fun lineOf(line: Map<*, *>): Pair<Long, String>? {
        val text = clean(line["text"] as? String ?: "")
        val words = (line["words"] as? List<*>).orEmpty().mapNotNull { w ->
            val word = w as? Map<*, *> ?: return@mapNotNull null
            val start = (word["start_ms"] as? String)?.toLongOrNull() ?: return@mapNotNull null
            Triple(start, (word["end_ms"] as? String)?.toLongOrNull(), clean(word["text"] as? String ?: ""))
        }.sortedBy { it.first }
        val lineStart = (line["start_ms"] as? String)?.toLongOrNull() ?: words.firstOrNull()?.first ?: return null
        if (words.none { it.third.isNotBlank() }) {
            return text.takeIf { it.isNotBlank() }?.let { lineStart to "${stamp('[', lineStart, ']')}${it.trim()}" }
        }
        val lineEnd = (line["end_ms"] as? String)?.toLongOrNull()
        val lastStart = words.last().first
        val closing = lineEnd?.takeIf { it > lastStart }
            ?: words.last().second?.takeIf { it > lastStart }
            ?: (lastStart + DEFAULT_WORD_MS)
        val start = minOf(lineStart, words.first().first)
        val body = StringBuilder()
        words.forEach { (wordStart, _, word) -> body.append(stamp('<', wordStart, '>')).append(word) }
        // The bare stamp that closes the line is where its last word stops.
        body.append(stamp('<', closing, '>'))
        return start to "${stamp('[', start, ']')}$body"
    }

    /** Stamps inside a line are read as `<` or `[`: neither may appear in the words themselves. */
    private fun clean(text: String) = text.replace('<', '(').replace('>', ')').replace('[', '(').replace(']', ')').replace("\n", " ")

    private fun stamp(open: Char, ms: Long, close: Char): String {
        val total = ms.coerceAtLeast(0)
        return "%c%02d:%02d.%03d%c".format(open, total / 60_000, total / 1_000 % 60, total % 1_000, close)
    }
}

/**
 * The few things of YAML a Lyricsfile uses, read into maps (keys to values), lists and strings (every scalar stays text, so
 * `12000` is "12000" and `'1.0'` is "1.0"). Anything it does not understand ends the read with null rather than a wrong answer.
 */
internal object MiniYaml {
    private class Row(val indent: Int, val text: String)

    fun parse(yaml: String): Any? = runCatching {
        val rows = yaml.lineSequence().map { it.trimEnd('\r') }
            .filter { it.isNotBlank() && !it.trimStart().startsWith("#") && it.trim() != "---" && it.trim() != "..." }
            .map { Row(it.length - it.trimStart().length, it.trimStart()) }.toMutableList()
        if (rows.isEmpty()) return@runCatching null
        Reader(rows).node(0)
    }.getOrNull()

    private fun isItem(text: String) = text == "-" || text.startsWith("- ")

    private class Reader(val rows: MutableList<Row>) {
        var at = 0

        fun node(minIndent: Int): Any? {
            val row = rows.getOrNull(at) ?: return null
            if (row.indent < minIndent) return null
            return if (isItem(row.text)) list(row.indent) else map(row.indent)
        }

        fun list(indent: Int): List<Any?> {
            val items = ArrayList<Any?>()
            while (at < rows.size && rows[at].indent == indent && isItem(rows[at].text)) {
                val row = rows[at]
                val rest = row.text.removePrefix("-").trimStart()
                if (rest.isEmpty()) { at++; items += node(indent + 1); continue }
                // "- key: value": the item is a map whose first key sits where the text after the dash starts.
                val shifted = indent + (row.text.length - rest.length)
                rows[at] = Row(shifted, rest)
                items += if (keyEnd(rest) != null || isItem(rest)) node(shifted) else { at++; scalar(rest, indent) }
            }
            return items
        }

        fun map(indent: Int): Map<String, Any?> {
            val result = LinkedHashMap<String, Any?>()
            while (at < rows.size && rows[at].indent == indent && !isItem(rows[at].text)) {
                val text = rows[at].text
                val colon = keyEnd(text) ?: error("not a key: $text")
                val key = unquote(text.substring(0, colon).trim())
                val value = text.substring(colon + 1).trim()
                at++
                result[key] = when {
                    value.isEmpty() -> {
                        val next = rows.getOrNull(at)
                        when {
                            next == null -> null
                            next.indent > indent -> node(next.indent)
                            next.indent == indent && isItem(next.text) -> list(indent)
                            else -> null
                        }
                    }
                    value.startsWith("|") || value.startsWith(">") -> { skipBlock(indent); "" }
                    value == "[]" -> emptyList<Any?>()
                    value == "{}" -> emptyMap<String, Any?>()
                    else -> scalar(value, indent)
                }
            }
            return result
        }

        /** Lines deeper than [indent] belong to a `|` or `>` text, which a Lyricsfile's reading needs none of. */
        private fun skipBlock(indent: Int) { while (at < rows.size && rows[at].indent > indent) at++ }

        /** A scalar starting on this line; a quoted one that is not closed carries on over the lines that follow, folded to spaces. */
        private fun scalar(first: String, indent: Int): String {
            val quote = first.firstOrNull()?.takeIf { it == '\'' || it == '"' }
            if (quote == null) {
                val sb = StringBuilder(first.substringBefore(" #"))
                while (at < rows.size && rows[at].indent > indent && keyEnd(rows[at].text) == null) sb.append(' ').append(rows[at++].text.substringBefore(" #"))
                return sb.toString().trim()
            }
            var text = first
            while (closing(text, quote) < 0) {
                val next = rows.getOrNull(at++) ?: error("unterminated quote")
                text = text.trimEnd() + " " + next.text
            }
            return unquote(text.substring(0, closing(text, quote) + 1))
        }
    }

    /** The index of the quote that closes [text] (which opens with [quote]), or -1. */
    private fun closing(text: String, quote: Char): Int {
        var i = 1
        while (i < text.length) {
            val c = text[i]
            if (quote == '\'' && c == '\'') {
                if (text.getOrNull(i + 1) == '\'') { i += 2; continue }
                return i
            }
            if (quote == '"' && c == '\\') { i += 2; continue }
            if (quote == '"' && c == '"') return i
            i++
        }
        return -1
    }

    /** Where the `:` of "key: value" is, skipping a quoted key; null when the text is not a key. */
    private fun keyEnd(text: String): Int? {
        if (text.startsWith("'") || text.startsWith("\"")) {
            val end = closing(text, text[0])
            if (end < 0) return null
            val colon = end + 1
            return if (text.getOrNull(colon) == ':' && (colon + 1 == text.length || text[colon + 1] == ' ')) colon else null
        }
        var i = text.indexOf(':')
        while (i >= 0) {
            if (i + 1 == text.length || text[i + 1] == ' ') return i
            i = text.indexOf(':', i + 1)
        }
        return null
    }

    fun unquote(raw: String): String {
        val text = raw.trim()
        if (text.length >= 2 && text.startsWith("'") && text.endsWith("'")) return text.substring(1, text.length - 1).replace("''", "'")
        if (text.length >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
            val body = text.substring(1, text.length - 1)
            val sb = StringBuilder()
            var i = 0
            while (i < body.length) {
                val c = body[i]
                if (c != '\\' || i + 1 >= body.length) { sb.append(c); i++; continue }
                when (val e = body[i + 1]) {
                    'n' -> sb.append('\n')
                    't' -> sb.append('\t')
                    'r' -> sb.append('\r')
                    '0' -> sb.append('\u0000')
                    'u' -> { sb.append(body.substring(i + 2, i + 6).toInt(16).toChar()); i += 4 }
                    else -> sb.append(e)
                }
                i += 2
            }
            return sb.toString()
        }
        return text
    }
}
