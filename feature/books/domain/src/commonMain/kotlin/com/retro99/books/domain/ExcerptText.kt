package com.retro99.books.domain

/** One document of a book (an EPUB chapter file) as plain pieces: its section heading, its paragraphs, and whether it is front or back matter. */
data class ExcerptDocument(val heading: String?, val paragraphs: List<String>, val frontMatter: Boolean)

private val FRONT_TYPES = setOf(
    "frontmatter", "backmatter", "titlepage", "halftitlepage", "imprint", "colophon", "toc", "loi",
    "copyright-page", "uncopyright", "endnotes",
)
private val TYPE_ATTR = Regex("epub:type=\"([^\"]*)\"", RegexOption.IGNORE_CASE)
private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")
private val ROMAN_OR_NUMBER = Regex("^(?:[IVXLCDMivxlcdm]+|[0-9]+)\\.?$")
private val SKIPPED_BLOCKS = setOf("head", "script", "style")

/** The most an XHTML document is read from: a chapter file longer than this is cut here (the reader asks the file for no more bytes either). */
const val EXCERPT_DOCUMENT_BYTES = 512 * 1024

private val NAMED_ENTITIES = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "mdash" to "—",
    "ndash" to "–", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”",
)

private fun decodeEntities(s: String): String = ENTITY.replace(s) { m ->
    val body = m.groupValues[1]
    when {
        body.startsWith("#x") -> body.drop(2).toIntOrNull(16)?.let { codePointText(it) }
        body.startsWith("#") -> body.drop(1).toIntOrNull()?.let { codePointText(it) }
        else -> NAMED_ENTITIES[body]
    } ?: m.value
}

private fun codePointText(cp: Int): String? = if (cp in 1..0xFFFF) cp.toChar().toString() else null

private fun tidyText(text: String): String = decodeEntities(text).replace(Regex("[\\s\\u00A0]+"), " ").trim()

/**
 * Plain text of an XHTML document: its first real heading, its paragraphs and whether it is front or back matter. One pass over at most
 * [EXCERPT_DOCUMENT_BYTES] characters, finding each tag by the next `>`: an unclosed or stray tag costs nothing more (no pattern is re-run from every
 * `<`, which made a chapter of unclosed tags quadratic). A paragraph or heading left open by the next one is closed by it; one open at the end is dropped.
 */
fun excerptDocumentFromHtml(html: String): ExcerptDocument {
    val src = if (html.length > EXCERPT_DOCUMENT_BYTES) html.substring(0, EXCERPT_DOCUMENT_BYTES) else html
    var heading: String? = null
    val paragraphs = mutableListOf<String>()
    val types = mutableSetOf<String>()
    var front = false
    val open = StringBuilder()
    var capturing = ' ' // 'h' heading, 'p' paragraph, ' ' neither
    val unclosed = mutableSetOf<String>() // skipped-block names whose closing tag was already searched for in vain
    fun flush() {
        val text = tidyText(open.toString())
        if (capturing == 'h') { if (heading == null && text.isNotEmpty() && !ROMAN_OR_NUMBER.matches(text)) heading = text }
        else if (capturing == 'p' && text.isNotEmpty()) paragraphs += text
        capturing = ' '
        open.setLength(0)
    }
    var i = 0
    while (i < src.length) {
        val lt = src.indexOf('<', i)
        if (lt < 0) { if (capturing != ' ') open.append(src, i, src.length); break }
        if (capturing != ' ') open.append(src, i, lt)
        val gt = src.indexOf('>', lt + 1)
        if (gt < 0) break
        i = gt + 1
        val closing = src.startsWith("/", lt + 1)
        var n = lt + 1 + (if (closing) 1 else 0)
        while (n < gt && (src[n].isLetterOrDigit() || src[n] == ':')) n++
        val name = src.substring(lt + 1 + (if (closing) 1 else 0), n).lowercase()
        if (!closing && name in SKIPPED_BLOCKS && name !in unclosed) {
            val end = src.indexOf("</$name", i, ignoreCase = true)
            if (end >= 0) {
                i = src.indexOf('>', end).let { if (it < 0) src.length else it + 1 }
                continue
            }
            unclosed += name
        }
        if (!closing) {
            TYPE_ATTR.findAll(src.substring(n, gt)).forEach { m -> m.groupValues[1].split(' ').forEach { types += it.substringAfter(':') } }
            if (name == "nav") front = true
        }
        val isHeading = name.length == 2 && name[0] == 'h' && name[1] in '1'..'6'
        val selfClosed = src[gt - 1] == '/'
        when {
            !closing && !selfClosed && (isHeading || name == "p") -> { if (capturing != ' ') flush(); capturing = if (isHeading) 'h' else 'p' }
            closing && ((isHeading && capturing == 'h') || (name == "p" && capturing == 'p')) -> flush()
            capturing != ' ' -> open.append(' ')
        }
    }
    return ExcerptDocument(heading, paragraphs, front || types.any { it in FRONT_TYPES })
}

private const val MIN_PARAGRAPH = 40
private const val MIN_DOCUMENT_TEXT = 60
private const val SCANNED_DOCUMENTS = 12
private const val SCAN_CHARS = 3_000 // more than the excerpt can use: a long chapter is not joined whole

/** The first readable lines of a book: front matter, contents and short documents are passed over. Null when no document has any. */
fun firstExcerpt(documents: Sequence<ExcerptDocument>): BookExcerpt.Lines? {
    for (doc in documents.take(SCANNED_DOCUMENTS)) {
        if (doc.frontMatter) continue
        val text = buildString {
            for (p in doc.paragraphs) {
                if (p.length < MIN_PARAGRAPH) continue
                if (isNotEmpty()) append(' ')
                append(LEADING_NUMBER.replaceFirst(p, "")) // every numbered paragraph, not only the first
                if (length >= SCAN_CHARS) break
            }
        }
        if (text.length < MIN_DOCUMENT_TEXT) continue
        return BookExcerpt.Lines(doc.heading, shapeExcerpt(text))
    }
    return null
}

private val ABBREVIATIONS = setOf("mr", "mrs", "ms", "dr", "st", "sr", "jr", "prof", "mt", "vs", "etc", "no", "vol", "ch")
private const val CLOSERS = "\"')”’"
private const val OPENERS = "\"'(“‘"

private fun isAbbreviation(text: String, dot: Int): Boolean {
    var s = dot
    while (s > 0 && text[s - 1].isLetter()) s--
    val word = text.substring(s, dot)
    return word.length == 1 && word[0].isUpperCase() || word.lowercase() in ABBREVIATIONS
}

/** A paragraph number ("1.") at the start of a sentence is a marker, not a sentence. */
private fun isNumberMarker(text: String, start: Int, dot: Int) = dot > start && text.substring(start, dot).all { it.isDigit() }

/** Splits at sentence ends: a full stop, ! or ? (with closing quotes) before a capital, digit or opening quote. */
internal fun splitSentences(text: String): List<String> {
    val out = mutableListOf<String>()
    var start = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '.' || c == '!' || c == '?') {
            var j = i + 1
            while (j < text.length && text[j] in CLOSERS) j++
            var k = j
            while (k < text.length && text[k] == ' ') k++
            val boundary = k > j && k < text.length &&
                (text[k].isUpperCase() || text[k].isDigit() || text[k] in OPENERS) &&
                !(c == '.' && (isAbbreviation(text, i) || isNumberMarker(text, start, i)))
            if (boundary) {
                out += text.substring(start, j).trim()
                start = k
                i = k
                continue
            }
        }
        i++
    }
    if (start < text.length) out += text.substring(start).trim()
    return out.filter { it.isNotEmpty() }
}

// About 20 lines of a phone card at 17 sp: the card shows as many whole lines as its height takes, the step 2 and 5 cards of a tall phone take 15 or more.
private const val MIN_CHARS = 600
private const val MAX_CHARS = 900
// An ordinal before a lower-case word ("5. maja 1920") is part of the sentence; paragraph numbering ("1. Alice", "12) Preheat") is followed by a capital.
private val LEADING_NUMBER = Regex("^\\s*\\d{1,3}[.)]\\s+(?=\\p{Lu})")

/** Whole sentences from the start of [text], at least [minChars] when it has that much and never past [maxChars] (one longer sentence is cut at a word). */
internal fun shapeExcerpt(text: String, minChars: Int = MIN_CHARS, maxChars: Int = MAX_CHARS): String {
    val sb = StringBuilder()
    // A bare paragraph number ("1. Alice was...") is a marker, not part of the book's words; a year ("1984.") stays.
    for (sentence in splitSentences(LEADING_NUMBER.replaceFirst(text, ""))) {
        if (sb.length >= minChars / 2 && sb.length + 1 + sentence.length > maxChars) break
        if (sb.isNotEmpty()) sb.append(' ')
        sb.append(sentence)
        if (sb.length >= minChars) break
    }
    if (sb.length <= maxChars) return sb.toString()
    val cut = sb.substring(0, maxChars)
    return cut.substringBeforeLast(' ', cut).trimEnd(',', ';', ':', ' ') + "…"
}

private const val PDF_PAGES = 12
private const val MIN_PROSE = 60
private const val MAX_HEADING_LINE = 40

private fun joinLines(lines: List<String>): String {
    val sb = StringBuilder()
    for ((n, line) in lines.withIndex()) {
        if (n > 0) {
            if (sb.endsWith('-') && line.firstOrNull()?.isLowerCase() == true) sb.setLength(sb.length - 1) else sb.append(' ')
        }
        sb.append(line)
    }
    return sb.toString().replace(Regex("\\s+"), " ").trim()
}

private val PAGE_NUMBER = Regex("(?i)\\bpage\\s*\\d+\\b")
private const val ROMAN = "(?=[IVXLCDM]+\$)M{0,3}(?:CM|CD|D?C{0,3})(?:XC|XL|L?X{0,3})(?:IX|IV|V?I{0,3})" // a valid numeral, so a word such as "did" or "mild" alone on a line is not one
private val BARE_PAGE = Regex("^(?:\\d+|$ROMAN|${ROMAN.lowercase()})(?:\\s*(?:/|of)\\s*\\d+)?$")
private const val MAX_RUNNING_LINE = 60

/** A running header or footer: a short line naming a page ("Title - page 3", "Page 3 of 90"), or only a page number ("12", "IV", "iv", "3 / 90"); a numeral counts only alone on a line (standsAlone), so "di" or "mix" inside a sentence stay. */
private fun isRunningLine(line: String) = line.length <= MAX_RUNNING_LINE && (PAGE_NUMBER.containsMatchIn(line) || BARE_PAGE.matches(line))

private fun isHeadingLine(line: String) = line.length <= MAX_HEADING_LINE && line.last() !in ",;-"

private fun isWords(text: String): Boolean = text.length >= MIN_PROSE && text.count { it.isLetter() } * 10 >= text.length * 7

private fun isProse(text: String): Boolean = isWords(text) && text.any { it in ".!?”\"" }

private fun tidyHeading(h: String): String =
    if (h.any { it.isLetter() } && h == h.uppercase()) h.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } else h

/**
 * The first lines of a PDF from the text of its first pages, one string per page. A page holding no prose (contents, title, dotted leaders) is passed
 * over; [BookExcerpt.NoText] when no page holds any prose (a scan has none).
 */
fun excerptFromPdfPages(pages: Sequence<String>): BookExcerpt {
    var loose: BookExcerpt.Lines? = null // words with no sentence marks (a word list, verse): still text, not a scan
    for (page in pages.take(PDF_PAGES)) {
        val raw = page.lines().map { it.trim() }
        val first = raw.indexOfFirst { it.isNotEmpty() }
        val last = raw.indexOfLast { it.isNotEmpty() }
        // A running line stands alone: the first or last line of the page, or its own block. The same words inside a wrapped paragraph are body text.
        fun standsAlone(i: Int) = i == first || i == last || (raw.getOrNull(i - 1).isNullOrEmpty() && raw.getOrNull(i + 1).isNullOrEmpty())
        val blocks = raw.mapIndexed { i, line -> if (isRunningLine(line) && standsAlone(i)) "" else line }.fold(mutableListOf(mutableListOf<String>())) { acc, line ->
            if (line.isEmpty()) { if (acc.last().isNotEmpty()) acc += mutableListOf<String>() } else acc.last() += line
            acc
        }.filter { it.isNotEmpty() }
        var heading: String? = null
        val prose = mutableListOf<String>()
        for (block in blocks) {
            if (block.any { "...." in it }) { if (prose.isEmpty()) heading = null; continue }
            val peeled = if (block.size > 1) block.takeWhile { isHeadingLine(it) } else emptyList()
            val rest = if (block.size > 1) block.drop(peeled.size) else block
            if (peeled.isNotEmpty() && prose.isEmpty()) heading = peeled.joinToString(" ")
            val text = joinLines(rest)
            if (isProse(text)) prose += text
            else if (loose == null && isWords(text)) loose = BookExcerpt.Lines(peeled.takeIf { it.isNotEmpty() }?.joinToString(" ")?.let(::tidyHeading), shapeExcerpt(text))
            else if (prose.isEmpty() && block.size == 1) heading = text.takeIf { isHeadingLine(it) }
        }
        if (prose.isNotEmpty()) return BookExcerpt.Lines(heading?.let(::tidyHeading), shapeExcerpt(prose.joinToString(" ")))
    }
    return loose ?: BookExcerpt.NoText
}
