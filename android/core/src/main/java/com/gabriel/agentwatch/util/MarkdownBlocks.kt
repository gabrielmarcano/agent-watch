package com.gabriel.agentwatch.util

/** A run of inline text with one style. */
data class MdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val url: String? = null
)

/**
 * One block of an agent's markdown answer. The reader shows each block as its own list item, so a
 * long answer never sits in one item that the round screen clips.
 */
sealed interface MdBlock {
    data class Heading(val level: Int, val spans: List<MdSpan>) : MdBlock
    data class Paragraph(val spans: List<MdSpan>) : MdBlock
    /** [marker] is "•" or "3."; [depth] 0 is top level. */
    data class ListItem(val marker: String, val spans: List<MdSpan>, val depth: Int) : MdBlock
    /** Verbatim monospace text: fenced code, pipe lines that are not a table, or a terminal screen. */
    data class Code(val text: String) : MdBlock
    /** One table row, as (column header, cell) pairs: a table does not fit a watch, a record does. */
    data class Record(val fields: List<Pair<String, List<MdSpan>>>) : MdBlock
    data class Quote(val spans: List<MdSpan>) : MdBlock
    data object Rule : MdBlock
}

private val HEADING = Regex("^(#{1,6})\\s+(.*?)\\s*#*\\s*$")
private val BULLET = Regex("^(\\s*)[-*+]\\s+(.*)$")
private val NUMBERED = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
private val RULE = Regex("^\\s{0,3}([-*_])(\\s*\\1){2,}\\s*$")
private val FENCE = Regex("^\\s{0,3}(```|~~~)")

/** Splits an agent's markdown answer into blocks. Covers what agents write; anything else is a paragraph. */
fun parseMarkdown(source: String): List<MdBlock> {
    val lines = source.replace("\r\n", "\n").split('\n')
    val blocks = mutableListOf<MdBlock>()
    val paragraph = mutableListOf<String>()
    val quote = mutableListOf<String>()

    fun flush() {
        if (paragraph.isNotEmpty()) blocks += MdBlock.Paragraph(parseInline(paragraph.joinToString(" ")))
        if (quote.isNotEmpty()) blocks += MdBlock.Quote(parseInline(quote.joinToString(" ")))
        paragraph.clear()
        quote.clear()
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        when {
            FENCE.containsMatchIn(line) -> {
                flush()
                val fence = FENCE.find(line)!!.groupValues[1]
                val code = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith(fence)) code += lines[i++]
                blocks += MdBlock.Code(code.joinToString("\n").trimEnd())
            }
            trimmed.isEmpty() -> flush()
            trimmed.startsWith("|") -> {
                flush()
                val table = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith("|")) table += lines[i++].trim()
                blocks += tableBlocks(table)
                continue
            }
            HEADING.matches(trimmed) -> {
                flush()
                val m = HEADING.find(trimmed)!!
                blocks += MdBlock.Heading(m.groupValues[1].length, parseInline(m.groupValues[2]))
            }
            RULE.matches(line) -> {
                flush()
                blocks += MdBlock.Rule
            }
            trimmed.startsWith(">") -> {
                if (paragraph.isNotEmpty()) flush()
                quote += trimmed.removePrefix(">").trim()
            }
            BULLET.matches(line) -> {
                flush()
                val m = BULLET.find(line)!!
                blocks += MdBlock.ListItem("•", parseInline(m.groupValues[2]), depthOf(m.groupValues[1]))
            }
            NUMBERED.matches(line) -> {
                flush()
                val m = NUMBERED.find(line)!!
                blocks += MdBlock.ListItem("${m.groupValues[2]}.", parseInline(m.groupValues[3]), depthOf(m.groupValues[1]))
            }
            else -> {
                if (quote.isNotEmpty()) flush()
                paragraph += trimmed
            }
        }
        i++
    }
    flush()
    return blocks
}

private val TABLE_SEPARATOR = Regex("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?$")

private val UNESCAPED_PIPE = Regex("(?<!\\\\)\\|")

/** The cells of a "| a | b |" line, split on its unescaped pipes (`\|` is a literal pipe). */
internal fun tableCells(line: String): List<String> {
    var s = line.trim().removePrefix("|")
    if (s.endsWith("|") && !s.endsWith("\\|")) s = s.dropLast(1)
    return s.split(UNESCAPED_PIPE).map { it.trim().replace("\\|", "|") }
}

/** Whether a markdown table (a pipe line, then a `|---|` separator) starts at [lines]`[i]`. */
internal fun isTableStart(lines: List<String>, i: Int): Boolean =
    lines[i].trim().startsWith("|") && i + 1 < lines.size && TABLE_SEPARATOR.matches(lines[i + 1].trim())

/** A markdown table → one [MdBlock.Record] per row; pipe lines without a header separator stay verbatim. */
private fun tableBlocks(lines: List<String>): List<MdBlock> {
    if (lines.size < 2 || !TABLE_SEPARATOR.matches(lines[1])) return listOf(MdBlock.Code(lines.joinToString("\n")))
    val headers = tableCells(lines[0])
    return lines.drop(2).map { row ->
        MdBlock.Record(
            tableCells(row).mapIndexedNotNull { col, cell ->
                if (cell.isEmpty()) null else headers.getOrElse(col) { "" } to parseInline(cell)
            }
        )
    }
}

private fun depthOf(indent: String): Int = indent.replace("\t", "    ").length / 2

/**
 * A terminal screen (`source: "screen"`), which is not markdown: verbatim monospace blocks split on
 * blank lines. Tables are the exception: the bridge turns the ones the agent drew with box
 * characters into markdown tables, and they become one [MdBlock.Record] per row, as in an answer.
 */
fun screenBlocks(screen: String): List<MdBlock> {
    val blocks = mutableListOf<MdBlock>()
    val text = mutableListOf<String>()
    fun flushText() {
        text.joinToString("\n")
            .split(Regex("\n\\s*\n"))
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .forEach { blocks += MdBlock.Code(it.trim('\n')) }
        text.clear()
    }

    val lines = screen.replace("\r\n", "\n").split('\n')
    var i = 0
    while (i < lines.size) {
        if (isTableStart(lines, i)) {
            flushText()
            val table = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith("|")) table += lines[i++].trim()
            blocks += tableBlocks(table)
        } else {
            text += lines[i++]
        }
    }
    flushText()
    return blocks
}

/**
 * The blocks a reader shows for one stored answer: [parseMarkdown] when `source` is `transcript`,
 * [screenBlocks] otherwise (a screen capture must not be rendered as markdown, contracts.md §2).
 * Both clients' readers go through here, so the rule has one home.
 */
fun readerBlocks(text: String, source: String): List<MdBlock> =
    if (source == "transcript") parseMarkdown(text) else screenBlocks(text)

private val BARE_URL = Regex("https?://[^\\s<>\\[\\]\"'`]+")
private val TRAILING_URL_PUNCT = setOf('.', ',', ';', ':', '!', '?', '\'', '"', ']')

/** Whether [url] is safe and meaningful to open from a mobile device. */
internal fun isClickableUrl(url: String): Boolean {
    val trimmed = url.trim()
    return trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("mailto:", ignoreCase = true)
}

/**
 * Splits plain text into [MdSpan]s with bare `http://` / `https://` URLs tagged with [MdSpan.url].
 * Used for outgoing messages, peer cards, and screen-capture fallbacks.
 */
fun linkifyPlainText(text: String): List<MdSpan> {
    if (text.isEmpty()) return emptyList()
    val out = mutableListOf<MdSpan>()
    emitWithBareUrls(text) { s, url ->
        if (s.isNotEmpty()) out += MdSpan(s, url = url)
    }
    return out
}

private fun emitWithBareUrls(text: String, emit: (String, String?) -> Unit) {
    var cursor = 0
    for (match in BARE_URL.findAll(text)) {
        val start = match.range.first
        var end = match.range.last + 1
        while (end > start) {
            val ch = text[end - 1]
            if (ch in TRAILING_URL_PUNCT) {
                end--
            } else if (ch == ')') {
                val candidate = text.substring(start, end)
                if (candidate.count { it == ')' } > candidate.count { it == '(' }) {
                    end--
                } else {
                    break
                }
            } else {
                break
            }
        }
        if (start > cursor) emit(text.substring(cursor, start), null)
        val url = text.substring(start, end)
        if (url.length > "https://".length || (url.startsWith("http://", ignoreCase = true) && url.length > "http://".length)) {
            emit(url, url)
        } else {
            emit(url, null)
        }
        cursor = end
    }
    if (cursor < text.length) emit(text.substring(cursor), null)
}

private fun findClosingParen(s: String, start: Int): Int {
    var depth = 0
    for (idx in start until s.length) {
        when (s[idx]) {
            '(' -> depth++
            ')' -> {
                if (depth == 0) return idx
                depth--
            }
            '\n' -> return -1
        }
    }
    return -1
}

/**
 * Inline markdown: `code`, **bold** / __bold__, *italic* / _italic_, [text](url) (clickable when
 * http/https/mailto), bare http(s) URLs, ~~strike~~ (plain). An unmatched marker stays literal;
 * `_` inside a word (snake_case) is not italic. Neighbouring spans with the same style and url
 * are merged.
 */
fun parseInline(text: String): List<MdSpan> {
    val out = mutableListOf<MdSpan>()
    fun add(s: String, bold: Boolean = false, italic: Boolean = false, code: Boolean = false, url: String? = null) {
        if (s.isEmpty()) return
        val last = out.lastOrNull()
        if (last != null && last.bold == bold && last.italic == italic && last.code == code && last.url == url) {
            out[out.lastIndex] = last.copy(text = last.text + s)
        } else {
            out += MdSpan(s, bold, italic, code, url)
        }
    }

    fun parse(s: String, bold: Boolean, italic: Boolean, linkUrl: String?) {
        var i = 0
        val plain = StringBuilder()
        fun emitPlain() {
            if (plain.isEmpty()) return
            val chunk = plain.toString()
            plain.clear()
            if (linkUrl != null) {
                add(chunk, bold, italic, url = linkUrl)
            } else {
                emitWithBareUrls(chunk) { part, bareUrl ->
                    add(part, bold, italic, url = bareUrl)
                }
            }
        }
        while (i < s.length) {
            val c = s[i]
            // `code`
            if (c == '`') {
                val end = s.indexOf('`', i + 1)
                if (end > i) {
                    emitPlain(); add(s.substring(i + 1, end), code = true, url = linkUrl); i = end + 1; continue
                }
            }
            // [text](url)
            if (c == '[' && linkUrl == null) {
                val close = s.indexOf("](", i + 1)
                val paren = if (close > i) findClosingParen(s, close + 2) else -1
                if (close > i && paren > close) {
                    emitPlain()
                    val href = s.substring(close + 2, paren).trim()
                    val resolved = href.takeIf { isClickableUrl(it) }
                    parse(s.substring(i + 1, close), bold, italic, resolved)
                    i = paren + 1; continue
                }
            }
            // **bold**, __bold__, ~~strike~~
            if ((c == '*' || c == '_' || c == '~') && s.startsWith("$c$c", i)) {
                val marker = "$c$c"
                val end = s.indexOf(marker, i + 2)
                if (end > i + 2 && (c != '_' || isBoundary(s, i - 1))) {
                    emitPlain()
                    parse(s.substring(i + 2, end), bold || c != '~', italic, linkUrl)
                    i = end + 2; continue
                }
            }
            // *italic*, _italic_ (a `_` must open and close at word boundaries)
            if ((c == '*' || c == '_') && i + 1 < s.length && !s[i + 1].isWhitespace() &&
                (c == '*' || isBoundary(s, i - 1))
            ) {
                var end = s.indexOf(c, i + 1)
                while (end > 0 && (s[end - 1].isWhitespace() || (c == '_' && !isBoundary(s, end + 1)))) {
                    end = s.indexOf(c, end + 1)
                }
                if (end > i + 1) {
                    emitPlain(); parse(s.substring(i + 1, end), bold, true, linkUrl); i = end + 1; continue
                }
            }
            plain.append(c)
            i++
        }
        emitPlain()
    }

    parse(text, bold = false, italic = false, linkUrl = null)
    return out
}

private fun isBoundary(s: String, index: Int): Boolean = index !in s.indices || !s[index].isLetterOrDigit()
