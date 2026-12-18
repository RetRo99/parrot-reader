package com.retro99.mobi.implementation

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.parser.Parser
import com.retro99.mobi.api.MobiLimits

/** A paragraph ([level] 0) or a heading of that level of a text or Word document; [markup] is a ready table or picture (level 0, [text] unused). */
internal class DocBlock(val level: Int, val text: String, val markup: String? = null)

private val NUMBER_WORDS = "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen twenty first second third fourth fifth".split(' ')

private val NUMBERED = Regex(
    "^(chapter|part|book|volume|section|canto|act|letter|глава|часть|книга|том|kapitel|teil|buch|band|chapitre|partie|livre|tome|capítulo|capitulo|parte|libro|tomo)" +
        "\\s+(\\d{1,4}|[IVXLCDM]{1,8}|${NUMBER_WORDS.joinToString("|")})(?![\\p{L}\\d])[^\\n]{0,70}$",
    RegexOption.IGNORE_CASE,
)

private val STANDALONE = Regex(
    "^(" + listOf(
        "prologue", "epilogue", "preface", "foreword", "introduction", "contents", "table of contents", "appendix", "afterword", "interlude", "prelude",
        "dedication", "acknowledgements", "acknowledgments", "пролог", "эпилог", "предисловие", "введение", "оглавление", "содержание", "послесловие",
        "vorwort", "prolog", "nachwort", "einleitung", "inhalt", "anhang", "préface", "épilogue", "avant-propos", "table des matières",
        "prefacio", "prólogo", "epílogo", "introducción", "índice",
    ).joinToString("|") + ")[.:!]?$",
    RegexOption.IGNORE_CASE,
)

private val ROMAN_OR_NUMBER = Regex("^([IVXLCDM]{1,8}|\\d{1,3})[.)]?$")

private fun isAllCaps(s: String): Boolean {
    val letters = s.filter { it.isLetter() }
    return letters.length >= 3 && s.length <= 60 && letters.none { it.isLowerCase() } && !s.endsWith(",")
}

/** A line that announces a chapter by its words, safe anywhere in the text. */
private fun isKeywordHeading(line: String) = line.length <= 80 && (NUMBERED.matches(line) || STANDALONE.matches(line))

/** A line that only looks like a heading when it stands alone between blank lines: a Roman numeral, a number, SHOUTING. */
private fun isLoneHeading(line: String) = line.length <= 60 && (ROMAN_OR_NUMBER.matches(line) || isAllCaps(line))

private val SPACES = Regex("\\s+")

/** [text] cut at a sentence end, else a space, into pieces of at most [max] characters. */
internal fun splitLong(text: String, max: Int): List<String> {
    if (text.length <= max) return listOf(text)
    val out = ArrayList<String>()
    var start = 0
    while (text.length - start > max) {
        val sentence = text.lastIndexOf(". ", start + max)
        val space = text.lastIndexOf(' ', start + max)
        val cut = when {
            sentence > start + max / 2 -> sentence + 1
            space > start + max / 2 -> space
            else -> start + max
        }
        out += text.substring(start, cut).trim()
        start = cut
    }
    out += text.substring(start).trim()
    return out.filter { it.isNotEmpty() }
}

/** Paragraphs and headings of a plain text. Hard-wrapped text (several lines to a paragraph, blank lines between) is joined; one line to a paragraph is kept. */
internal fun textBlocks(text: String): List<DocBlock> {
    val lines = text.replace("\r\n", "\n").replace('\r', '\n').replace('\u000C', '\n').split('\n').map { it.replace('\t', ' ').trim() }
        .dropWhile { it.isEmpty() }.dropLastWhile { it.isEmpty() } // the blank lines at the ends say nothing of the paragraphs
    val groups = ArrayList<List<String>>()
    var current = ArrayList<String>()
    var blank = 0
    for (line in lines) {
        if (line.isEmpty()) {
            blank++
            if (current.isNotEmpty()) { groups += current; current = ArrayList() }
        } else {
            current += line
        }
    }
    if (current.isNotEmpty()) groups += current
    if (groups.isEmpty()) return emptyList()
    val lineCount = groups.sumOf { it.size }
    // Hard-wrapped text has several lines to a paragraph; text with one line to a paragraph (blank lines between, or none) does not.
    val wrapped = blank > 0 && lineCount >= groups.size * 1.8
    val spaced = blank > 0
    val blocks = ArrayList<DocBlock>()
    fun paragraph(s: String) { for (piece in splitLong(s.replace(SPACES, " "), 20_000)) blocks += DocBlock(0, piece) }
    for (group in groups) {
        val joined = group.joinToString(" ")
        when {
            // "CHAPTER I." over "Down the Rabbit-Hole": two or three short lines whose first is a heading.
            wrapped && group.size in 2..3 && joined.length <= 100 && isKeywordHeading(group[0]) && group.drop(1).none { it.endsWith(".") && it.length > 60 } ->
                blocks += DocBlock(1, joined.replace(SPACES, " "))
            wrapped && group.size == 1 && (isKeywordHeading(group[0]) || isLoneHeading(group[0])) -> blocks += DocBlock(1, group[0])
            wrapped -> paragraph(joined)
            else -> for (line in group) {
                if (isKeywordHeading(line) || (spaced && group.size == 1 && isLoneHeading(line))) blocks += DocBlock(1, line) else paragraph(line)
            }
        }
    }
    return blocks
}

private val GUTENBERG_TITLE = Regex("^(title|titel|titre|título|название):\\s*(.+)$", RegexOption.IGNORE_CASE)
private val GUTENBERG_AUTHOR = Regex("^(author|autor|auteur|автор):\\s*(.+)$", RegexOption.IGNORE_CASE)
private val GUTENBERG_LANGUAGE = Regex("^(language|sprache|langue|idioma|язык):\\s*(.+)$", RegexOption.IGNORE_CASE)
private val LANGUAGES = mapOf(
    "english" to "en", "german" to "de", "deutsch" to "de", "french" to "fr", "français" to "fr", "spanish" to "es", "español" to "es",
    "russian" to "ru", "русский" to "ru", "italian" to "it", "latin" to "la", "dutch" to "nl", "portuguese" to "pt",
)

private val HEADER_LINE = Regex(
    "^(title|titel|titre|título|название|author|autor|auteur|автор|editor|translator|illustrator|release date|posting date|first posted|" +
        "most recently updated|last updated|language|sprache|langue|idioma|язык|credits|character set encoding|original publication|contributor)\\s*:\\s*\\S.*$",
    RegexOption.IGNORE_CASE,
)

/**
 * The "Title: ...", "Author: ...", "Release date: ..." lines at the head of a Project Gutenberg text, which
 * stand one to a line with no blank between, and the text after them. Each line is a paragraph of its own
 * rather than one run-on paragraph. Only groups of lines that all look like that, in the first 80 lines.
 */
private fun splitGutenbergHeader(text: String): Pair<List<String>, String> {
    val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val header = ArrayList<String>()
    var i = 0
    while (i < minOf(lines.size, 80)) {
        while (i < lines.size && lines[i].isBlank()) i++
        var j = i
        while (j < lines.size && lines[j].isNotBlank()) j++
        val group = lines.subList(i, j).map { it.trim() }
        if (group.isEmpty() || !group.all { HEADER_LINE.matches(it) }) break
        header += group
        i = j
    }
    return header to lines.drop(i).joinToString("\n")
}

/**
 * A text's first line as its title, when it stands alone above a blank line and reads like a title: short, not a sentence
 * (no full stop, comma, colon or semicolon at its end) and not a chapter line or a bare number. Else null.
 */
internal fun firstLineTitle(text: String): String? {
    val lines = text.replace("\r\n", "\n").replace('\r', '\n').lines().dropWhile { it.isBlank() }
    val first = lines.firstOrNull()?.trim()?.replace(SPACES, " ") ?: return null
    if (lines.getOrNull(1)?.isNotBlank() == true) return null
    val sentence = first.last() in ".,;:" || first.length > 80
    return first.takeUnless { sentence || isKeywordHeading(first) || ROMAN_OR_NUMBER.matches(first) }
}

/** Whether [value] is a line a book's title or author can be on: not a paragraph of the text. */
private fun plausibleName(value: String) = value.length <= 200

internal fun textBook(text: String, id: String, stem: String?, report: Report): Book {
    // A binary file named .txt: NULs and other control characters, which no text has in any number.
    if (text.count { it < ' ' && it != '\n' && it != '\r' && it != '\t' && it != '\u000C' } * 100 > text.length) corrupt("Not a text file")
    val (header, rest) = splitGutenbergHeader(text)
    val blocks = header.map { DocBlock(0, it) } + textBlocks(rest)
    if (blocks.isEmpty()) corrupt("No text")
    val head = text.lineSequence().take(80).map { it.trim() }.toList()
    fun field(regex: Regex) = head.firstNotNullOfOrNull { regex.find(it)?.groupValues?.get(2)?.trim() }?.takeIf(::plausibleName)
    val meta = plainMeta(
        id = id,
        title = field(GUTENBERG_TITLE) ?: firstLineTitle(rest),
        stem = stem,
        creators = listOfNotNull(field(GUTENBERG_AUTHOR)),
        language = field(GUTENBERG_LANGUAGE)?.let { LANGUAGES[it.lowercase()] },
    )
    return blocksBook(meta, blocks, report, splitLevel = 1)
}

private class Chapter(val heading: String?) {
    val pieces = ArrayList<String>() // markup of the paragraphs and sub-headings, with their characters
    var chars = 0
}

/**
 * The EPUB for [blocks]: a chapter at each heading of [splitLevel] or above, and one that runs
 * past [MAX_CHAPTER_CHARS] goes on in a further file at a paragraph end. Text before the first
 * heading is a chapter of its own, named for the book.
 */
internal fun blocksBook(meta: Meta, blocks: List<DocBlock>, report: Report, splitLevel: Int): Book {
    val chapters = ArrayList<Chapter>()
    var chapter = Chapter(null)
    for (block in blocks) {
        report.budget.work(1)
        if (block.level in 1..splitLevel) {
            // A heading straight after a heading ("PART ONE", then "CHAPTER I") is part of the same chapter.
            if (chapter.pieces.isEmpty() && chapter.heading != null) {
                chapter.pieces += "<h2>${esc(block.text)}</h2>"
                continue
            }
            if (chapter.pieces.isNotEmpty() || chapter.heading != null) chapters += chapter
            chapter = Chapter(block.text)
        } else if (block.markup != null) {
            chapter.pieces += block.markup
            chapter.chars += block.markup.length
        } else if (block.level > 0) {
            chapter.pieces += "<h${minOf(block.level, 6)}>${esc(block.text)}</h${minOf(block.level, 6)}>"
            chapter.chars += block.text.length
        } else {
            chapter.pieces += "<p>${esc(block.text)}</p>"
            chapter.chars += block.text.length
        }
    }
    if (chapter.pieces.isNotEmpty() || chapter.heading != null) chapters += chapter

    val sections = ArrayList<Section>()
    val toc = ArrayList<TocEntry>()
    for (c in chapters) {
        val title = c.heading ?: meta.title
        val files = ArrayList<StringBuilder>()
        var size = 0
        var body = StringBuilder().also { files += it }
        if (c.heading != null) body.append("<h1>").append(esc(c.heading)).append("</h1>")
        for (piece in c.pieces) {
            if (size + piece.length > MAX_CHAPTER_CHARS && size > 0) {
                body = StringBuilder().also { files += it }
                size = 0
            }
            body.append(piece)
            size += piece.length
        }
        var entry: TocEntry? = null
        files.forEachIndexed { n, markup ->
            val file = sectionFile(sections.size)
            sections += Section(file, xhtmlPage(title, markup.toString(), report), linear = true, svg = false)
            checkSectionSize(sections.last().xhtml.length.toLong())
            if (n == 0) { entry = TocEntry(title, file); toc += entry!! } else entry!!.children += TocEntry("$title (${n + 1})", file)
        }
    }
    if (sections.isEmpty()) corrupt("No text")
    return Book(meta, sections, mutableListOf(), toc, cover = null)
}

private val STYLE = Regex("^(heading|title|titre|titulo|ttulo|berschrift|überschrift|заголовок)\\s*(\\d)?", RegexOption.IGNORE_CASE)

/** A Word document's text, tables and pictures (the common formats: [imageType]). Lists come out as the plain paragraphs they hold. [picture] gives the bytes a relationship id points to. */
internal fun docxBook(
    documentXml: String,
    coreXml: String?,
    id: String,
    stem: String?,
    report: Report,
    picture: (String) -> ByteArray? = { null },
): Book {
    if (markupCount(documentXml, report) > MobiLimits.MAX_SECTION_MARKUP) tooLarge("Over ${MobiLimits.MAX_SECTION_MARKUP} pieces of markup")
    val doc = Ksoup.parse(documentXml, parser = Parser.xmlParser())
    val resources = mutableListOf<Resource>()
    val paths = HashMap<String, String?>() // relationship id to its resource path, null for a picture left out
    fun imageTags(p: Element) = (p.getElementsByTag("a:blip").map { it.attr("r:embed") } + p.getElementsByTag("v:imagedata").map { it.attr("r:id") })
        .filter { it.isNotEmpty() }
        .mapNotNull { rid ->
            paths.getOrPut(rid) {
                val bytes = picture(rid) ?: return@getOrPut null
                val type = imageType(bytes) ?: return@getOrPut null
                report.budget.output(bytes.size.toLong())
                val path = "res/r" + resources.size.toString().padStart(5, '0') + "." + type.first
                resources += Resource(path, type.second, Slice(bytes, 0, bytes.size))
                path
            }
        }
        .map { "<img src=\"$it\" alt=\"\"/>" }
    fun textOf(p: Element) = buildString {
        for (el in p.getAllElements()) when (el.tagName()) {
            "w:t" -> append(el.wholeText())
            "w:tab", "w:br", "w:noBreakHyphen" -> append(' ')
        }
    }.replace(SPACES, " ").trim()
    val blocks = ArrayList<DocBlock>()
    fun table(t: Element): String = buildString {
        append("<table>")
        for (tr in t.children().filter { it.tagName() == "w:tr" }) {
            append("<tr>")
            for (tc in tr.children().filter { it.tagName() == "w:tc" }) {
                val span = tc.getElementsByTag("w:gridSpan").firstOrNull()?.attr("w:val")?.toIntOrNull()?.takeIf { it in 2..100 }
                append(if (span != null) "<td colspan=\"$span\">" else "<td>")
                for (p in tc.getElementsByTag("w:p")) {
                    val text = textOf(p)
                    if (text.isNotEmpty()) append("<p>").append(esc(text)).append("</p>")
                    imageTags(p).forEach { append("<p>").append(it).append("</p>") }
                }
                append("</td>")
            }
            append("</tr>")
        }
        append("</table>")
    }
    fun walk(parent: Element) {
        for (el in parent.children()) when (el.tagName()) {
            "w:p" -> {
                val text = textOf(el)
                if (text.isNotEmpty()) {
                    val style = el.getElementsByTag("w:pStyle").firstOrNull()?.attr("w:val").orEmpty()
                    val level = STYLE.find(style)?.let { (it.groupValues[2].toIntOrNull() ?: 1).coerceIn(1, 6) } ?: 0
                    if (level > 0) blocks += DocBlock(level, text) else for (piece in splitLong(text, 20_000)) blocks += DocBlock(0, piece)
                }
                for (tag in imageTags(el)) blocks += DocBlock(0, "", "<p>$tag</p>")
            }
            "w:tbl" -> blocks += DocBlock(0, "", table(el))
            else -> walk(el) // content controls, tracked changes and the like hold paragraphs too
        }
    }
    walk(doc)
    if (blocks.none { it.markup != null || it.text.isNotEmpty() }) corrupt("No text")
    val core = coreXml?.takeIf { it.length < 1_000_000 }?.let { Ksoup.parse(it, parser = Parser.xmlParser()) }
    val meta = plainMeta(
        id = id,
        title = core?.getElementsByTag("dc:title")?.firstOrNull()?.text()?.takeIf { it.isNotBlank() }
            ?: blocks.firstOrNull { it.level > 0 && it.text.length <= 200 && !isKeywordHeading(it.text) && !ROMAN_OR_NUMBER.matches(it.text) }?.text,
        stem = stem,
        creators = listOfNotNull(core?.getElementsByTag("dc:creator")?.firstOrNull()?.text()),
        language = core?.getElementsByTag("dc:language")?.firstOrNull()?.text(),
    )
    return blocksBook(meta, blocks, report, splitLevel = 2).also { it.resources += resources }
}
