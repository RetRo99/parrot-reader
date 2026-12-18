package com.retro99.saved.domain

import com.retro99.base.progressPercentOf
import com.retro99.base.formatClockTime
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType

/**
 * Exports of saved items, for one book or several in one file: plain text, Markdown (YAML front
 * matter and a stable block id per item, for Obsidian), CSV (RFC 4180, one row per item) and a
 * self-contained HTML page. Each book's items stay in the order given (book order), under
 * chapter headings, each with its quote (or a bookmark's sentence), note and position.
 */
/** The export sheet's formats; [SavedItemsExport.html] is kept but not offered there. */
enum class HighlightExportFormat(val extension: String, val mimeType: String) {
    Markdown("md", "text/markdown"),
    PlainText("txt", "text/plain"),
    ReadwiseCsv("csv", "text/csv"),
    /** Saved words only, as the tab-separated text file Anki imports (File > Import). */
    AnkiTsv("txt", "text/plain"),
    /** Saved words with their sentences spoken: an Anki package (.apkg), made by an [com.retro99.saved.domain.anki.AnkiDeckMaker]. */
    AnkiDeck("apkg", "application/apkg"),
}

object SavedItemsExport {

    /** Book order: where each item sits in the book, then when it was made. */
    val BOOK_ORDER: Comparator<SavedItem> = compareBy<SavedItem> { item -> item.location.totalProgression ?: Double.MAX_VALUE }
        .thenBy { item -> item.location.href }
        .thenBy { item -> item.location.progression ?: 0.0 }
        .thenBy { item -> item.createdAt }

    /** Translated words the export uses. */
    data class Labels(
        val bookmark: String,
        val highlight: String,
        val note: String,
        /** "listening, %s" with the audio time. */
        val listeningFormat: String,
        val untitledChapter: String,
        val word: String = "Word",
        /** Names a file that holds several books. */
        val allBooks: String = "Saved",
        /** Starts the tag line: "Tags:" in English. */
        val tags: String = "Tags:",
    )

    /** One book's items, in book order. */
    data class BookNotes(
        val title: String,
        val author: String?,
        val items: List<SavedItem>,
        val isbn: String? = null,
        /** The book's BCP 47 language when known; says what language an Anki deck's sentences are spoken in. */
        val language: String? = null,
        /** The book's file on this phone when it has one: its language is read from it when [language] is not known. */
        val filePath: String? = null,
    )

    fun plainText(
        bookTitle: String,
        bookAuthor: String?,
        items: List<SavedItem>,
        labels: Labels,
    ): String = plainText(listOf(BookNotes(bookTitle, bookAuthor, items)), labels)

    fun plainText(books: List<BookNotes>, labels: Labels): String = buildString {
        books.forEachIndexed { index, book ->
            if (index > 0) appendLine()
            append(book.title)
            if (!book.author.isNullOrBlank()) append(" — ").append(book.author)
            appendLine()
            groupByChapter(book.items, labels).forEach { (chapter, chapterItems) ->
                appendLine()
                appendLine(chapter)
                chapterItems.forEach { item ->
                    appendLine()
                    if (item.word != null) appendLine("${item.word.headword} — ${item.word.gloss}")
                    else item.text?.let { text -> appendLine("“$text”") }
                    if (item.hasNote) appendLine("${labels.note}: ${item.note!!.trim()}")
                    if (item.tags.isNotEmpty()) appendLine("${labels.tags} ${item.tags.joinToString(", ")}")
                    appendLine(item.meta(labels))
                }
            }
        }
        if (books.hasWords()) appendLine("\n$DICTIONARY_CREDIT")
    }.trimEnd() + "\n"

    fun markdown(
        bookTitle: String,
        bookAuthor: String?,
        items: List<SavedItem>,
        labels: Labels,
        isbn: String? = null,
    ): String = markdown(listOf(BookNotes(bookTitle, bookAuthor, items, isbn)), labels)

    /**
     * Front matter (title, and author and isbn for one book), then each book under its own
     * heading. Every item ends with `^parrot-<id>`, an Obsidian block id that stays the same
     * on every export, so links to it survive a re-import.
     */
    fun markdown(books: List<BookNotes>, labels: Labels): String = buildString {
        val single = books.singleOrNull()
        val title = fileTitle(books, labels)
        appendLine("---")
        appendLine("title: ${title.yamlString()}")
        single?.author?.takeIf { it.isNotBlank() }?.let { author -> appendLine("author: ${author.yamlString()}") }
        single?.isbn?.takeIf { it.isNotBlank() }?.let { isbn -> appendLine("isbn: ${isbn.yamlString()}") }
        appendLine("---")
        // Several books: the file's title on top, each book one level down.
        val depth = if (single == null) 1 else 0
        if (single == null) appendLine("# ${title.escapeMarkdownLine()}")
        books.forEachIndexed { index, book ->
            if (index > 0 || single == null) appendLine()
            appendLine("${"#".repeat(1 + depth)} ${book.title.escapeMarkdownLine()}")
            if (!book.author.isNullOrBlank()) {
                appendLine()
                appendLine("_${book.author.escapeMarkdownLine()}_")
            }
            groupByChapter(book.items, labels).forEach { (chapter, chapterItems) ->
                appendLine()
                appendLine("${"#".repeat(2 + depth)} ${chapter.escapeMarkdownLine()}")
                chapterItems.forEach { item ->
                    appendLine()
                    if (item.word != null) appendLine("${item.word.headword.escapeMarkdownLine()} — ${item.word.gloss.escapeMarkdownLine()}")
                    else item.text?.let { text ->
                        text.lines().forEach { line -> appendLine("> $line") }
                        appendLine()
                    }
                    if (item.hasNote) {
                        appendLine("**${labels.note}:** ${item.note!!.trim().replace("\n", "  \n")}")
                        appendLine()
                    }
                    if (item.tags.isNotEmpty()) appendLine("${labels.tags} ${item.tags.joinToString(" ") { it.markdownTag() }}")
                    appendLine("*${item.meta(labels)}* ^${item.blockId()}")
                }
            }
        }
        if (books.hasWords()) appendLine("\n$DICTIONARY_CREDIT")
    }.trimEnd() + "\n"

    /**
     * Readwise's CSV import template (Highlight, Title, Author, URL, Note, Location, Date): one row
     * per item that has text, RFC 4180 with CRLF line ends. Location is the item's place in its
     * book (1, 2, 3...); Date is UTC "yyyy-MM-dd HH:mm:ss".
     */
    fun csv(books: List<BookNotes>): String = buildString {
        // Excel reads a file without the byte-order mark as the local code page, garbling “ ” and —.
        append('﻿')
        val header = listOf("Highlight", "Title", "Author", "URL", "Note", "Location", "Date")
        val rows = books.flatMap { book ->
            book.items.mapIndexedNotNull { index, item ->
                // Readwise refuses a row with no highlight; an empty bookmark has nothing to import.
                val highlight = item.word?.let { word -> "${word.headword} — ${word.gloss}" } ?: item.text ?: return@mapIndexedNotNull null
                listOf(
                    highlight,
                    book.title,
                    book.author.orEmpty(),
                    "",
                    readwiseNote(item).orEmpty(),
                    (index + 1).toString(),
                    item.createdAt.toString().substringBefore('.').removeSuffix("Z").replace('T', ' '),
                )
            }
        }
        (listOf(header) + rows).forEach { row -> append(row.joinToString(",") { field -> field.csvField() }).append("\r\n") }
    }

    /** What the export sheet writes in [format]. */
    fun render(format: HighlightExportFormat, books: List<BookNotes>, labels: Labels): String = when (format) {
        HighlightExportFormat.Markdown -> markdown(books, labels)
        HighlightExportFormat.PlainText -> plainText(books, labels)
        HighlightExportFormat.ReadwiseCsv -> csv(books)
        HighlightExportFormat.AnkiTsv -> anki(books)
        // A package is binary and made by an AnkiDeckMaker; it has no text.
        HighlightExportFormat.AnkiDeck -> ""
    }

    /** One saved word as the five things an Anki card shows; every field is already HTML (see [ankiField]). */
    data class AnkiWord(
        val itemId: String,
        val book: BookNotes,
        val headword: String,
        val front: String,
        val back: String,
        val sentence: String,
        /** The sentence as plain text, what is spoken; blank when the word was saved without one. */
        val sentenceText: String,
        val bookTitle: String,
        /** The book's own key, so two books with one title stay two books: the key of its items. */
        val bookId: String,
    )

    /** Every saved word of [books], in the order given; items that are not words and books without words add nothing. */
    fun ankiWords(books: List<BookNotes>): List<AnkiWord> = books.flatMap { book ->
        book.items.mapNotNull { item ->
            val word = item.word ?: return@mapNotNull null
            val back = listOfNotNull(word.partOfSpeech?.takeIf { it.isNotBlank() }?.let { "($it)" }, word.gloss.takeIf { it.isNotBlank() })
                .joinToString(" ")
            AnkiWord(
                itemId = item.id,
                book = book,
                headword = word.headword,
                front = ankiField(word.headword),
                back = ankiField(back),
                sentence = ankiField(item.text.orEmpty()),
                sentenceText = item.text.orEmpty().trim(),
                bookTitle = ankiField(book.title),
                bookId = item.book.key,
            )
        }
    }

    /**
     * Anki 2.1.55+ text import: header lines, then one note per saved word with the columns
     * Front (the word), Back (part of speech and definition), Sentence (where it was saved) and
     * Book. Every field is HTML-escaped (`#html:true`), tabs become spaces and line breaks
     * `<br>`, so no field can break the row or start a quoted CSV field. Items that are not
     * words are left out; books without words add nothing.
     */
    fun anki(books: List<BookNotes>): String = buildString {
        append("#separator:tab\n#html:true\n#columns:Front\tBack\tSentence\tBook\n")
        ankiWords(books).forEach { word ->
            // A row starting with # is a comment to Anki; the entity renders as # (html:true).
            val front = word.front.replace(Regex("^#"), "&#35;")
            append(listOf(front, word.back, word.sentence, word.bookTitle).joinToString("\t")).append('\n')
        }
    }

    /** One Anki field's text: HTML-escaped, tabs as spaces, line breaks as `<br>` (the `#html:true` of the text file and a note's field alike). */
    fun ankiField(text: String): String =
        text.trim().replace('\t', ' ').replace(Regex("\r\n|\r"), "\n").html().replace("\n", "<br>")

    /** A page that opens in any browser with nothing else beside it: styles inline, no scripts. */
    fun html(books: List<BookNotes>, labels: Labels): String = buildString {
        val title = fileTitle(books, labels)
        val depth = if (books.size > 1) 1 else 0
        append("<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"utf-8\">\n")
        append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        append("<title>").append(title.html()).append("</title>\n")
        append("<style>").append(HTML_STYLE).append("</style>\n</head>\n<body>\n")
        if (depth == 1) append("<h1>").append(title.html()).append("</h1>\n")
        books.forEach { book ->
            append("<section>\n<h${1 + depth}>").append(book.title.html()).append("</h${1 + depth}>\n")
            if (!book.author.isNullOrBlank()) append("<p class=\"author\">").append(book.author.html()).append("</p>\n")
            groupByChapter(book.items, labels).forEach { (chapter, chapterItems) ->
                append("<h${2 + depth}>").append(chapter.html()).append("</h${2 + depth}>\n")
                chapterItems.forEach { item ->
                    append("<article id=\"").append(item.blockId()).append("\">\n")
                    if (item.word != null) {
                        append("<p><b>").append(item.word.headword.html()).append("</b> — ").append(item.word.gloss.html()).append("</p>\n")
                    } else {
                        item.text?.let { text -> append("<blockquote>").append(text.htmlLines()).append("</blockquote>\n") }
                    }
                    if (item.hasNote) {
                        append("<p class=\"note\"><b>").append(labels.note.html()).append(":</b> ")
                            .append(item.note!!.trim().htmlLines()).append("</p>\n")
                    }
                    if (item.tags.isNotEmpty()) {
                        append("<p class=\"tags\">").append(labels.tags.html()).append(' ')
                            .append(item.tags.joinToString(", ").html()).append("</p>\n")
                    }
                    append("<p class=\"meta\">").append(item.meta(labels).html()).append("</p>\n</article>\n")
                }
            }
            append("</section>\n")
        }
        if (books.hasWords()) append("<footer>").append(DICTIONARY_CREDIT.html()).append("</footer>\n")
        append("</body>\n</html>\n")
    }

    /**
     * The note Readwise gets: inline tags first (".wit .first-lines", Readwise's inline tagging: a
     * period, one word, no spaces), then the note on the next line, as Readwise's guide shows.
     */
    fun readwiseNote(item: SavedItem): String? {
        val note = item.note?.trim()?.takeIf { it.isNotEmpty() }
        val tags = item.tags.map { tag -> "." + tag.trim().replace(Regex("\\s+"), "-") }.takeIf { it.isNotEmpty() }
            ?.joinToString(" ") ?: return note
        return if (note == null) tags else "$tags\n$note"
    }

    /** Obsidian tag: spaces become "-"; a tag of only digits is not a tag there, so it goes without "#". */
    private fun String.markdownTag(): String {
        val word = trim().replace(Regex("\\s+"), "-")
        return if (word.all { it.isDigit() }) word else "#$word"
    }

    /** Consecutive items of one chapter, in the order given (book order). */
    fun groupByChapter(items: List<SavedItem>, labels: Labels): List<Pair<String, List<SavedItem>>> {
        val groups = mutableListOf<Pair<String, MutableList<SavedItem>>>()
        items.forEach { item ->
            val chapter = item.location.chapterTitle?.takeIf { title -> title.isNotBlank() }
                ?: labels.untitledChapter
            val last = groups.lastOrNull()
            if (last != null && last.first == chapter) {
                last.second += item
            } else {
                groups += chapter to mutableListOf(item)
            }
        }
        return groups
    }

    private const val DICTIONARY_CREDIT = "Dictionary excerpts adapted by Parrot from Open English WordNet Plus and Open English Namenet (https://en-word.net), based on Princeton WordNet (https://wordnet.princeton.edu/license-and-commercial-use), and GeoNames (https://www.geonames.org) under CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). People data is from Wikidata under CC0 (https://www.wikidata.org/wiki/Wikidata:Licensing)."

    private const val HTML_STYLE = "body{font-family:Georgia,serif;max-width:40em;margin:2em auto;padding:0 1em;line-height:1.5;color:#222;background:#fff}" +
        "h1,h2,h3,h4{font-family:system-ui,sans-serif}.author{font-style:italic}" +
        "article{margin:1.2em 0}blockquote{margin:0;padding-left:1em;border-left:4px solid #d9a441}" +
        ".meta{font-family:system-ui,sans-serif;font-size:.85em;color:#666}footer{margin-top:3em;font-size:.8em;color:#666}"

    /** The book's title, or [Labels.allBooks] for several. */
    fun fileTitle(books: List<BookNotes>, labels: Labels): String = books.singleOrNull()?.title ?: labels.allBooks

    private fun List<BookNotes>.hasWords(): Boolean = any { book -> book.items.any { item -> item.word != null } }

    private fun SavedItem.kind(labels: Labels): String = when (type) {
        SavedItemType.Highlight -> labels.highlight
        SavedItemType.Bookmark -> labels.bookmark
        SavedItemType.Word -> labels.word
    }

    private fun SavedItem.where(labels: Labels): String? = audio?.let { position ->
        labels.listeningFormat.replace("%s", formatClockTime(position.offsetMs))
    } ?: location.totalProgression?.let { progression -> "${progressPercentOf(progression)}%" }

    private fun SavedItem.meta(labels: Labels): String = listOfNotNull(kind(labels), where(labels)).joinToString(" · ")

    /** Obsidian block ids allow only Latin letters, digits and dashes. */
    private fun SavedItem.blockId(): String = "parrot-" + id.replace(Regex("[^A-Za-z0-9-]"), "-")

    private fun String.escapeMarkdownLine(): String = replace("\n", " ").trim()

    private fun String.yamlString(): String =
        "\"" + replace("\\", "\\\\").replace("\"", "\\\"").replace(Regex("\\s+"), " ").trim() + "\""

    private fun String.csvField(): String {
        // A cell starting with = + - @ runs as a formula in spreadsheets (CSV injection); a leading ' keeps it text.
        val safe = if (isNotEmpty() && first() in "=+-@\t\r") "'$this" else this
        return if (safe.any { char -> char == ',' || char == '"' || char == '\n' || char == '\r' }) {
            "\"" + safe.replace("\"", "\"\"") + "\""
        } else {
            safe
        }
    }

    private fun String.html(): String =
        replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    private fun String.htmlLines(): String = html().replace("\n", "<br>\n")
}
