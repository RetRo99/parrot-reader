package com.retro99.saved.ui.library

import com.retro99.reader.domain.usecase.SavedBookInfo
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedFilter
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.model.TextAnchor
import kotlin.test.Test
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.model.SavedWord
import kotlin.test.assertTrue
import kotlin.test.assertEquals
import kotlin.time.Instant

class NotesHighlightsViewStateTest {
    @Test
    fun savedShowsEveryItemWithoutRequiringSearch() {
        val items = (1..25).map { item(it.toString()) }
        assertEquals(25, NotesHighlightsViewState(items = items).latest.size)
        assertEquals(25, NotesHighlightsViewState(items = items, query = "QUOTE").latest.size)
    }

    @Test
    fun searchIgnoresSpacesAroundTheQueryAndAccents() {
        val items = listOf(item("1", note = "Café on the corner"), item("2"))
        assertEquals(listOf("1"), NotesHighlightsViewState(items = items, query = " cafe ").latest.map { it.id })
    }

    @Test
    fun largeBookKeepsEveryItemAndFullCounts() {
        val items = (1..550).map { item(it.toString(), progress = it / 550.0) }
        val state = NotesHighlightsViewState(items = items.reversed(), bookKey = "library:book")
        assertEquals(550, state.latest.size)
        assertEquals(550, state.byBook.single().counts.total)
        assertEquals(items.map { it.id }, state.bookItems.map { it.id })
    }

    @Test
    fun filtersAndSearchApplyToBookCounts() {
        val state = NotesHighlightsViewState(
            items = listOf(item("1", note = "Remember this"), item("2"), item("3", key = "other")),
            filter = SavedFilter.Notes,
            query = "remember",
        )
        assertEquals(listOf("1"), state.latest.map { it.id })
        assertEquals(1, state.byBook.size)
        assertEquals(1, state.byBook.single().counts.total)
        assertEquals(1, state.byBook.single().counts.notes)
    }

    @Test
    fun bookListIsOrderedAndSearchDoesNotChangeExportItems() {
        val state = NotesHighlightsViewState(
            items = listOf(item("late", progress = 0.8), item("other", key = "other"),
                item("early", progress = 0.1, note = "Remember this")),
            bookKey = "library:book",
            query = "remember",
        )
        assertEquals(listOf("early", "late"), state.bookItems.map { it.id })
        assertEquals(listOf("early"), state.latest.map { it.id })
    }

    @Test
    fun exportWithNoBookOpenHoldsEveryBookInBookOrderIgnoringSearch() {
        val state = NotesHighlightsViewState(
            // Most recently changed first, as the repository gives them.
            items = listOf(item("b-late", key = "b", progress = 0.9), item("a", key = "a"), item("b-early", key = "b", progress = 0.2)),
            books = mapOf("b" to SavedBookInfo("b", "Book B", null, isbn = "978-1")),
            query = "nothing matches",
        )
        assertEquals(listOf("Book B", "Title"), state.exportBooks.map { it.title })
        assertEquals("978-1", state.exportBooks.first().isbn)
        assertEquals(listOf(listOf("b-early", "b-late"), listOf("a")), state.exportBooks.map { book -> book.items.map { it.id } })
        assertEquals(listOf("a"), state.copy(bookKey = "a").exportBook!!.items.map { it.id })
    }

    @Test
    fun theExportCarriesTheLanguageAndTheFileOfEachBook() {
        val state = NotesHighlightsViewState(
            items = listOf(item("x", key = "a"), item("y", key = "b")),
            books = mapOf(
                "a" to SavedBookInfo("a", "Book A", null, language = "de"),
                "b" to SavedBookInfo("b", "Book B", null, filePath = "/books/b.epub"),
            ),
        )
        val books = state.exportBooks.associateBy { it.title }
        assertEquals("de", books.getValue("Book A").language)
        assertEquals(null, books.getValue("Book A").filePath)
        assertEquals("/books/b.epub", books.getValue("Book B").filePath)
        assertEquals("/books/b.epub", state.copy(bookKey = "b").exportBook!!.filePath)
    }

    @Test
    fun oneTagFiltersTheListTheCountAndTheExport() {
        val state = NotesHighlightsViewState(
            items = listOf(item("1", tags = listOf("Wit")), item("2", tags = listOf("wit", "first lines"), note = "n"), item("3", key = "other")),
            tag = "WIT",
        )
        assertEquals(listOf("1", "2"), state.latest.map { it.id })
        assertEquals(2, state.taggedCount)
        assertEquals(1, state.copy(filter = SavedFilter.Notes).taggedCount)
        assertEquals(listOf(listOf("1", "2")), state.exportBooks.map { book -> book.items.map { it.id } })
        assertEquals(listOf("first lines" to 1, "Wit" to 2), state.tagCounts)
    }

    @Test
    fun fourKindsCombineWithSearchAndBookGrouping() {
        val state = NotesHighlightsViewState(items = fourKinds())
        assertEquals(4, state.latest.size)
        assertEquals(2, state.byBook.size)
        val expected = mapOf(
            SavedFilter.Highlights to listOf("highlight", "note"),
            SavedFilter.Notes to listOf("note"),
            SavedFilter.Bookmarks to listOf("bookmark"),
            SavedFilter.Words to listOf("word"),
        )
        expected.forEach { (filter, ids) ->
            assertEquals(ids, state.copy(filter = filter).latest.map { it.id })
            assertEquals(ids.size, state.copy(filter = filter).byBook.sumOf { it.counts.total })
        }
        assertEquals(listOf("word"), state.copy(filter = SavedFilter.Words, query = "gloss").latest.map { it.id })
    }

    @Test
    fun emptyCollectionAndNoMatchesHaveNoGroupsOrRows() {
        listOf(NotesHighlightsViewState(), NotesHighlightsViewState(items = fourKinds(), query = "missing")).forEach {
            assertTrue(it.latest.isEmpty())
            assertTrue(it.byBook.isEmpty())
        }
        assertEquals(4, NotesHighlightsViewState(items = fourKinds(), query = "missing").copy(query = "").latest.size)
    }

    @Test
    fun mixedExportPreservesEveryKindWithQuotesAndNewlines() {
        val books = NotesHighlightsViewState(items = fourKinds()).exportBooks
        val labels = SavedItemsExport.Labels("Bookmark", "Highlight", "Note", "listening, %s", "Chapter")
        val text = SavedItemsExport.plainText(books, labels)
        listOf("Bookmark", "Highlight", "Word", "Note: Remember \"this\"\nTomorrow", "gloss \"quoted\"\nsecond line").forEach {
            assertTrue(text.contains(it), "Missing $it in $text")
        }
        val markdown = SavedItemsExport.markdown(books, labels)
        fourKinds().forEach { assertTrue(markdown.contains("^parrot-${it.id}")) }
        val csv = SavedItemsExport.csv(books)
        assertTrue(csv.contains("gloss \"\"quoted\"\"\nsecond line"))
        assertTrue(csv.contains("Remember \"\"this\"\"\nTomorrow"))
    }

    private fun fourKinds() = listOf(
        item("highlight").copy(type = SavedItemType.Highlight),
        item("note", note = "Remember \"this\"\nTomorrow").copy(type = SavedItemType.Highlight),
        item("bookmark", key = "other"),
        item("word", key = "other").copy(type = SavedItemType.Word,
            word = SavedWord("word", "word", "en", "gloss \"quoted\"\nsecond line", "noun")),
    )

    private fun item(
        id: String,
        key: String = "library:book",
        note: String? = null,
        progress: Double = 0.0,
        tags: List<String> = emptyList(),
    ) = SavedItem(
        id = id,
        book = SavedBookRef(key, "book", "Title", "Author"),
        type = SavedItemType.Bookmark,
        location = SavedLocation("chapter.xhtml", null, progress, progress, null, "Chapter"),
        anchor = TextAnchor(null, "Quote $id", null),
        color = null,
        note = note,
        audio = null,
        snippetPending = false,
        createdAt = Instant.parse("2026-10-04T00:00:00Z"),
        updatedAt = Instant.parse("2026-10-04T00:00:00Z"),
        remoteRevision = null,
        tags = tags,
    )
}
