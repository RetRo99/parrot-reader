package com.retro99.onboarding.ui

import com.retro99.books.domain.BookExcerpt
import com.retro99.books.domain.BookExcerptReader
import com.retro99.books.domain.model.BookDomainModel.LibraryBook
import com.retro99.books.domain.model.BookType

/** What the book card shows of an added file beyond the saved [com.retro99.onboarding.domain.OwnBook]: read from the library book and the file, never saved. */
data class OwnBookPreview(val author: String? = null, val coverUrl: String? = null, val text: PreviewText = PreviewText.None)

/** The card's text block: its first lines, a wait, a scanned PDF with no text, or nothing (this platform reads no text). */
sealed interface PreviewText {
    /** The text preview is being read. */
    data object Preparing : PreviewText

    /** The book's opening; [section] names the part it comes from, when the book does. */
    data class Lines(val section: String?, val text: String) : PreviewText

    /** A PDF with no text on its first pages: scanned. */
    data object Unavailable : PreviewText

    /** No block at all. */
    data object None : PreviewText
}

/** What the reader found, as the card's block. */
fun previewTextOf(excerpt: BookExcerpt?): PreviewText = when (excerpt) {
    is BookExcerpt.Lines -> PreviewText.Lines(excerpt.section, excerpt.text)
    BookExcerpt.NoText -> PreviewText.Unavailable
    null -> PreviewText.None
}

// shortcut: the articles of the app's five other languages and English only; a title opening with another language's article keeps that article's letter.
private val ARTICLES = setOf("the", "a", "an", "der", "die", "das", "ein", "eine", "el", "la", "los", "las", "un", "una", "le", "les", "il", "lo", "gli")

/** The cover tile's letter: the first letter of the title's first significant word ("M" for "The Meditations"). */
fun coverInitial(title: String): String {
    val words = title.trim().split(Regex("\\s+")).filter { w -> w.any { it.isLetterOrDigit() } }
    val word = words.firstOrNull { it.lowercase() !in ARTICLES } ?: words.firstOrNull() ?: return ""
    return word.first { it.isLetterOrDigit() }.uppercase()
}

/** The card's author, cover and first lines for a book in the library: the lines are read from its file on this device. */
suspend fun loadOwnBookPreview(book: LibraryBook?, reader: BookExcerptReader): OwnBookPreview {
    if (book == null) return OwnBookPreview()
    val file = book.mediaResources.firstOrNull { it.mediaType == BookType.EBOOK.value && !it.localFileMissing && it.localPath != null }
    val path = file?.localPath
    val text = if (path == null) PreviewText.None
    else previewTextOf(reader.read(path, isPdf = file.kind.equals("pdf", ignoreCase = true) || path.endsWith(".pdf", ignoreCase = true)))
    return OwnBookPreview(author = book.author?.trim()?.takeIf { it.isNotEmpty() }, coverUrl = book.coverUrl, text = text)
}
