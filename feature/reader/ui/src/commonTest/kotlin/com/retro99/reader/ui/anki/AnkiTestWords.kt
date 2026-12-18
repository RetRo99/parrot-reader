package com.retro99.reader.ui.anki

import com.retro99.saved.domain.SavedItemsExport

/** A saved word as [SavedItemsExport.ankiWords] makes it, without a database of items. */
internal fun ankiWord(
    headword: String,
    sentence: String? = "The $headword was here.",
    book: String = "The Book",
    language: String? = null,
    back: String = "a thing",
    bookId: String = "library:$book",
    filePath: String? = null,
): SavedItemsExport.AnkiWord {
    val notes = SavedItemsExport.BookNotes(book, null, emptyList(), language = language, filePath = filePath)
    return SavedItemsExport.AnkiWord(
        itemId = "id-$headword",
        book = notes,
        headword = headword,
        front = SavedItemsExport.ankiField(headword),
        back = SavedItemsExport.ankiField(back),
        sentence = SavedItemsExport.ankiField(sentence.orEmpty()),
        sentenceText = sentence.orEmpty().trim(),
        bookTitle = SavedItemsExport.ankiField(book),
        bookId = bookId,
    )
}
