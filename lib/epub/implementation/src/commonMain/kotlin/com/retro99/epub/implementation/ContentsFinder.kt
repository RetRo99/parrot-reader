package com.retro99.epub.implementation

import com.retro99.epub.api.FoundChapter
import com.retro99.epub.api.FoundContents
import com.retro99.epub.api.FoundContentsMethod
import com.retro99.epub.api.foundAnchorId
import com.retro99.epub.implementation.text.MarkupElement
import com.retro99.epub.implementation.text.markupTree

/** One reading-order file for [ContentsFinder]: its path in the EPUB and its markup. */
internal class ContentsFile(val href: String, val markup: String)

/**
 * toc-fallback: the chapters of a book whose own table of contents is useless, from its files
 * alone. Steps 2 to 5 of the cascade in docs/toc-fallback-plan.md, first sensible list wins:
 * headings h1-h3, chapter-like lines, title-styled lines, one entry per file.
 */
internal object ContentsFinder {

    private const val MAX_TITLE = 80
    private const val MAX_JOINED = 120
    private const val MAX_LINES = 4
    private const val QUOTE = 40
    private const val HIGHLIGHT = 60
    private const val MIN_BODY_BETWEEN_TITLES = 3
    private const val BODY_PER_TITLE = 20
    private const val FRONT_TEXT = 500

    private val BLOCK_TAGS = setOf("p", "h1", "h2", "h3", "h4", "h5", "h6")
    private val HEADINGS = mapOf("h1" to 1, "h2" to 2, "h3" to 3)
    private val BOLD_TAGS = setOf("b", "strong", "h1", "h2", "h3", "h4", "h5", "h6")
    private val BOLD_WEIGHT = Regex("""font-weight\s*:\s*(bold|bolder|[6-9]00)""", RegexOption.IGNORE_CASE)
    private val BOLD_NAME = Regex("bold|strong", RegexOption.IGNORE_CASE)
    private val SPACE = Regex("""[\s  -​　]+""")

    private const val RANK_FRONT = -1
    private val KEYWORD_RANK = mapOf("book" to 0, "part" to 1, "chapter" to 2, "section" to 3)
    private const val RANK_NUMBERED = 2
    private val FRONT_WORDS = setOf("prologue", "epilogue", "introduction", "preface", "foreword", "afterword")
    private val UNITS = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
    private val NUMBER_WORDS: Set<String> = buildSet {
        addAll(UNITS)
        addAll(listOf("ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"))
        addAll(listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth"))
        listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety").forEach { tens ->
            add(tens)
            UNITS.forEach { add("$tens-$it") }
        }
    }
    private val KEYWORD_LINE = Regex("""^(part|chapter|book|section)\s+([\p{L}\d-]+)(?:[\s.:,;—–-]+(.*))?$""", RegexOption.IGNORE_CASE)
    private val SMALL_WORDS = setOf("a", "an", "the", "and", "but", "or", "nor", "for", "of", "in", "on", "at", "to", "by", "as", "with", "from", "vs")

    private class Block(
        val tag: String,
        val index: Int,
        val id: String?,
        val raw: String,
        val clean: String,
        val bold: Boolean,
        val signature: String,
        val start: Int,
    ) {
        val empty get() = clean.isEmpty()
    }

    private class FileText(val href: String, val text: String, val blocks: List<Block>)

    fun find(files: List<ContentsFile>, stylesheets: List<String> = emptyList()): FoundContents? {
        val boldClasses = boldClasses(stylesheets)
        val parsed = files.map { parse(it, boldClasses) }
        var skip = 0
        while (skip < minOf(2, parsed.size - 1) && isFrontFile(parsed[skip])) skip++
        val content = parsed.drop(skip)
        if (content.isEmpty()) return null
        return headings(content) ?: chapterLines(content) ?: titleLines(content) ?: perFile(content)
    }

    private fun isFrontFile(file: FileText): Boolean =
        file.href.substringAfterLast('/').contains(Regex("cover|title", RegexOption.IGNORE_CASE)) ||
            collapse(file.text).length < FRONT_TEXT

    // --- step 2

    private fun headings(content: List<FileText>): FoundContents? {
        val found = content.flatMap { file -> file.blocks.filter { it.tag in HEADINGS && !it.empty }.map { file to it } }
        if (found.size < 2) return null
        val levels = found.map { HEADINGS.getValue(it.second.tag) }.distinct().sorted()
        return FoundContents(
            FoundContentsMethod.HEADINGS,
            found.map { (file, block) -> entry(file, block, cleanTitle(block.raw), levels.indexOf(HEADINGS.getValue(block.tag))) },
        )
    }

    // --- step 3

    private class Hit(val file: FileText, val block: Block, val title: String, val rank: Int, val numbered: Boolean, val bodyBefore: Int)

    private class KeywordLine(val rank: Int, val label: String, val rest: String)

    private fun chapterLines(content: List<FileText>): FoundContents? {
        val hits = mutableListOf<Hit>()
        var body = 0
        var lastBare: Int? = null
        for (file in content) {
            val blocks = file.blocks
            var i = 0
            while (i < blocks.size) {
                val block = blocks[i]
                if (block.empty) { i++; continue }
                if (block.clean.length > MAX_TITLE) { body++; i++; continue }
                val keyword = keywordLine(block.clean)
                val front = frontWord(block.clean)
                val bare = bareNumber(block.clean)
                val next = blocks.getOrNull(i + 1)
                when {
                    keyword != null -> {
                        // the name may sit after one empty line ("PART FOUR", blank, "Be a Leader...")
                        val from = if (blocks.getOrNull(i + 1)?.empty == true) i + 2 else i + 1
                        val (named, end) = if (keyword.rest.isEmpty()) continuation(blocks, from, block.signature, MAX_LINES) else "" to from
                        val (joined, after) = if (named.isEmpty()) "" to i + 1 else named to end
                        val rest = keyword.rest.ifEmpty { joined }
                        hits += Hit(file, block, keyword.label + if (rest.isEmpty()) "" else ": " + cleanTitle(rest), keyword.rank, true, body)
                        if (keyword.rank < RANK_NUMBERED) lastBare = null
                        body = 0
                        i = after
                    }
                    front != null -> {
                        val (joined, after) = continuation(blocks, i + 1, block.signature, MAX_LINES - 1)
                        hits += Hit(file, block, cleanTitle(listOf(front, joined).filter { it.isNotEmpty() }.joinToString(" ")), RANK_FRONT, false, body)
                        body = 0
                        i = after
                    }
                    bare != null && next != null && isTitleStyled(next) && bareNumber(next.clean) == null &&
                        (bare.second == 1 || bare.second == (lastBare ?: -1) + 1) -> {
                        val (joined, after) = continuation(blocks, i + 1, next.signature, MAX_LINES)
                        hits += Hit(file, block, "${bare.first}. ${cleanTitle(joined)}", RANK_NUMBERED, true, body)
                        lastBare = bare.second
                        body = 0
                        i = after
                    }
                    else -> { body++; i++ }
                }
            }
        }
        val kept = withoutLists(hits)
        if (kept.count { it.numbered } < 2) return null
        val ranks = kept.map { it.rank }.filter { it != RANK_FRONT }.distinct().sorted()
        return FoundContents(
            FoundContentsMethod.CHAPTER_LINES,
            kept.map { hit -> entry(hit.file, hit.block, hit.title, if (hit.rank == RANK_FRONT) 0 else ranks.indexOf(hit.rank)) },
        )
    }

    /** Drops runs of 3 or more hits with no body between them where two share a level: an in-book contents page. */
    private fun withoutLists(hits: List<Hit>): List<Hit> {
        val kept = mutableListOf<Hit>()
        var start = 0
        while (start < hits.size) {
            var end = start + 1
            while (end < hits.size && hits[end].bodyBefore == 0) end++
            val run = hits.subList(start, end)
            val isList = run.size >= 3 && run.map { it.rank }.distinct().size < run.size
            if (!isList) kept += run
            start = end
        }
        return kept
    }

    /** Lines after [from] that carry on a title: same style, short, not titles themselves; joined, and the index after them. */
    private fun continuation(blocks: List<Block>, from: Int, signature: String, maxLines: Int): Pair<String, Int> {
        val lines = mutableListOf<String>()
        var i = from
        while (i < blocks.size && lines.size < maxLines) {
            val block = blocks[i]
            if (block.empty || block.clean.length > MAX_TITLE || block.signature != signature) break
            if (keywordLine(block.clean) != null || frontWord(block.clean) != null || bareNumber(block.clean) != null) break
            if ((lines + block.clean).joinToString(" ").length > MAX_JOINED) break
            lines += block.clean
            i++
        }
        return lines.joinToString(" ") to i
    }

    private fun keywordLine(clean: String): KeywordLine? {
        val match = KEYWORD_LINE.find(undoLetterSpacing(clean)) ?: return null
        val keyword = match.groupValues[1].lowercase()
        val number = numberLabel(match.groupValues[2]) ?: return null
        val label = keyword.replaceFirstChar { it.uppercaseChar() } + " " + number
        return KeywordLine(KEYWORD_RANK.getValue(keyword), label, match.groupValues[3].trim())
    }

    private fun frontWord(clean: String): String? =
        undoLetterSpacing(clean).trimEnd('.', ':').takeIf { it.lowercase() in FRONT_WORDS }

    /** A paragraph that is only a number, as written and its value: 1 to 999 or a Roman numeral to 399. */
    private fun bareNumber(clean: String): Pair<String, Int>? {
        val text = clean.trimEnd('.')
        text.toIntOrNull()?.takeIf { text.length <= 3 && it in 1..999 }?.let { return text to it }
        return romanValue(text)?.let { text to it }
    }

    private fun numberLabel(word: String): String? = when {
        word.all { it.isDigit() } -> word.takeIf { it.length <= 3 }
        romanValue(word.uppercase()) != null && word.length <= 7 -> word.uppercase()
        word.lowercase() in NUMBER_WORDS -> word.lowercase().split('-').joinToString("-") { it.replaceFirstChar { c -> c.uppercaseChar() } }
        else -> null
    }

    private fun isTitleStyled(block: Block): Boolean =
        !block.empty && block.clean.length <= MAX_TITLE && block.clean.count { it.isLetter() } >= 2 &&
            (block.bold || isCaps(block.clean, 2))

    // --- step 4

    private fun titleLines(content: List<FileText>): FoundContents? {
        val titles = mutableListOf<Pair<FileText, Block>>()
        val texts = mutableListOf<String>()
        var totalBody = 0
        var bodySince = Int.MAX_VALUE
        for (file in content) {
            val blocks = file.blocks
            var i = 0
            while (i < blocks.size) {
                val block = blocks[i]
                if (block.empty) { i++; continue }
                if (!isTitleLine(block)) { totalBody++; if (bodySince != Int.MAX_VALUE) bodySince++; i++; continue }
                var end = i + 1
                while (end < blocks.size && isTitleLine(blocks[end]) && blocks[end].signature == block.signature) end++
                val run = blocks.subList(i, end)
                if (run.size <= MAX_LINES && bodySince >= MIN_BODY_BETWEEN_TITLES) {
                    titles += file to block
                    texts += run.joinToString(" ") { it.clean }
                    bodySince = 0
                }
                i = end
            }
        }
        if (titles.size < 2 || titles.size * BODY_PER_TITLE > totalBody) return null
        return FoundContents(
            FoundContentsMethod.TITLE_LINES,
            titles.mapIndexed { index, (file, block) -> entry(file, block, cleanTitle(texts[index]), 0) },
        )
    }

    private fun isTitleLine(block: Block): Boolean =
        block.tag == "p" && !block.empty && block.clean.length <= MAX_TITLE && block.clean.count { it.isLetter() } >= 2 &&
            !block.clean.endsWith(',') && !block.clean.endsWith(';') && (block.bold || isCaps(block.clean, 4))

    // --- step 5

    private fun perFile(content: List<FileText>): FoundContents? =
        content.takeIf { it.size >= 2 }?.let { files ->
            FoundContents(FoundContentsMethod.FILES, files.map { FoundChapter(it.href, null, null, 0, 0.0) })
        }

    // --- entries

    private fun entry(file: FileText, block: Block, title: String, level: Int): FoundChapter {
        val text = file.text
        val lead = block.raw.length - block.raw.trimStart().length
        val start = block.start + lead
        val trimmed = block.raw.trim()
        val length = if (trimmed.length <= HIGHLIGHT) trimmed.length else trimmed.lastIndexOf(' ', HIGHLIGHT).takeIf { it > 0 } ?: HIGHLIGHT
        val end = start + length
        return FoundChapter(
            href = file.href,
            anchorId = block.id?.takeIf { it.isNotBlank() } ?: foundAnchorId(block.tag, block.index),
            title = title,
            level = level,
            progression = if (text.isEmpty()) 0.0 else block.start.toDouble() / text.length,
            before = text.substring(maxOf(0, start - QUOTE), start),
            highlight = text.substring(start, end),
            after = text.substring(end, minOf(text.length, end + QUOTE)),
        )
    }

    // --- parsing

    private fun parse(file: ContentsFile, boldClasses: Set<String>): FileText {
        val counters = mutableMapOf<String, Int>()
        val text = StringBuilder()
        val blocks = mutableListOf<Block>()
        fun walk(node: MarkupElement, inBody: Boolean, inBlock: Boolean) {
            for (child in node.children) {
                if (child !is MarkupElement) {
                    if (inBody) text.append(child as String)
                    continue
                }
                val index = counters[child.name] ?: 0
                counters[child.name] = index + 1
                val body = inBody || child.name == "body"
                if (body && !inBlock && child.name in BLOCK_TAGS) {
                    val start = text.length
                    walk(child, true, true)
                    val raw = text.substring(start)
                    blocks += Block(child.name, index, child.attributes["id"], raw, collapse(raw), isBold(child, boldClasses), signature(child), start)
                } else {
                    walk(child, body, inBlock)
                }
            }
        }
        walk(markupTree(file.markup), inBody = false, inBlock = false)
        return FileText(file.href, text.toString(), blocks)
    }

    private fun classes(element: MarkupElement): List<String> =
        element.attributes["class"].orEmpty().split(' ', '\t', '\n').filter { it.isNotEmpty() }

    /** Every letter or digit of [element] is bold: inside b, strong, a bold class or a bold inline style. */
    private fun isBold(element: MarkupElement, boldClasses: Set<String>): Boolean {
        var total = 0
        var bold = 0
        fun count(node: MarkupElement, inherited: Boolean) {
            val here = inherited || node.name in BOLD_TAGS ||
                classes(node).any { it in boldClasses || BOLD_NAME.containsMatchIn(it) } ||
                BOLD_WEIGHT.containsMatchIn(node.attributes["style"].orEmpty())
            for (child in node.children) {
                if (child is MarkupElement) count(child, here)
                else {
                    val n = (child as String).count { it.isLetterOrDigit() }
                    total += n
                    if (here) bold += n
                }
            }
        }
        count(element, false)
        return total > 0 && bold == total
    }

    /** The paragraph's class and the classes and inline tags of what holds its text: lines of one title share it. */
    private fun signature(element: MarkupElement): String {
        val inner = mutableSetOf<String>()
        fun visit(node: MarkupElement) {
            for (child in node.children) {
                if (child is MarkupElement) {
                    if (child.text.isNotBlank()) {
                        inner += classes(child)
                        if (child.name in setOf("b", "strong", "i", "em")) inner += child.name
                    }
                    visit(child)
                }
            }
        }
        visit(element)
        return element.name + "." + classes(element).sorted().joinToString(".") + "|" + inner.sorted().joinToString(",")
    }

    private fun boldClasses(stylesheets: List<String>): Set<String> = buildSet {
        stylesheets.forEach { css ->
            val plain = css.replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            Regex("""([^{}]+)\{([^}]*)\}""").findAll(plain).forEach { rule ->
                if (!BOLD_WEIGHT.containsMatchIn(rule.groupValues[2])) return@forEach
                rule.groupValues[1].split(',').forEach { selector ->
                    val last = selector.trim().split(Regex("""[\s>+~]+""")).last()
                    Regex("""\.([A-Za-z0-9_-]+)""").findAll(last).forEach { add(it.groupValues[1]) }
                }
            }
        }
    }

    // --- text

    private fun collapse(text: String): String = text.replace(SPACE, " ").trim()

    private fun isCaps(text: String, minLetters: Int): Boolean {
        val letters = text.filter { it.isLetter() }
        return letters.length >= minLetters && letters.all { it.isUpperCase() || !it.isLowerCase() }
    }

    /** "PART O N E" -> "PART ONE", "P A R T T W O" -> "PART TWO": runs of 3 or more single letters were one word. */
    private fun undoLetterSpacing(text: String): String {
        val words = collapse(text).split(' ')
        val out = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            var end = i
            while (end < words.size && words[end].length == 1 && words[end][0].isLetter()) end++
            if (end - i >= 3) {
                out += splitKeyword(words.subList(i, end).joinToString(""))
                i = end
            } else {
                out += words[i]
                i++
            }
        }
        return out.joinToString(" ")
    }

    /** A letter-spaced "PARTONE" back into "PART ONE" when it is a keyword and a number. */
    private fun splitKeyword(word: String): List<String> {
        val keyword = KEYWORD_RANK.keys.firstOrNull { word.lowercase().startsWith(it) } ?: return listOf(word)
        val rest = word.substring(keyword.length)
        return if (rest.isNotEmpty() && numberLabel(rest) != null) listOf(word.substring(0, keyword.length), rest) else listOf(word)
    }

    /** Trimmed, white space collapsed, letter-spacing undone, ALL CAPS in title case. */
    fun cleanTitle(raw: String): String {
        val text = undoLetterSpacing(raw)
        return if (isCaps(text, 2)) titleCase(text) else text
    }

    private fun titleCase(text: String): String {
        val words = text.split(' ')
        return words.mapIndexed { index, word ->
            val core = word.trim { !it.isLetterOrDigit() }
            when {
                core.isEmpty() -> word
                romanValue(core) != null && core.length >= 2 -> word
                index != 0 && index != words.lastIndex && core.lowercase() in SMALL_WORDS -> word.lowercase()
                else -> {
                    val lower = word.lowercase()
                    val first = lower.indexOfFirst { it.isLetter() }
                    if (first < 0) lower else lower.substring(0, first) + lower[first].uppercaseChar() + lower.substring(first + 1)
                }
            }
        }.joinToString(" ")
    }

    /** The value of a canonical upper-case Roman numeral from I to CCCXCIX, else null. */
    private fun romanValue(text: String): Int? {
        if (text.isEmpty() || text.length > 9 || text.any { it !in "IVXLC" }) return null
        val values = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100)
        var total = 0
        for (i in text.indices) {
            val value = values.getValue(text[i])
            val next = text.getOrNull(i + 1)?.let(values::getValue) ?: 0
            total += if (value < next) -value else value
        }
        return total.takeIf { it in 1..399 && toRoman(it) == text }
    }

    private fun toRoman(value: Int): String {
        val parts = listOf(100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")
        var rest = value
        return buildString {
            parts.forEach { (amount, letters) -> while (rest >= amount) { append(letters); rest -= amount } }
        }
    }
}
