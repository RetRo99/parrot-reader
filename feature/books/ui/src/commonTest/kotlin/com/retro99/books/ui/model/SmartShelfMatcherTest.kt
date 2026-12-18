package com.retro99.books.ui.model

import com.retro99.base.server.ServerType
import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.SmartField
import com.retro99.books.domain.SmartRule
import com.retro99.books.domain.SmartShelf
import com.retro99.books.domain.SmartValues
import com.retro99.books.domain.model.BookHome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmartShelfMatcherTest {

    private val now = 1_800_000_000_000L // 2027-01-15
    private val day = 24 * 60 * 60 * 1000L

    @Test
    fun `each field matches any of its values and names ignore case`() {
        // Given
        val austen = book(authors = listOf("Jane Austen"), series = listOf("Bennet"), audio = true)
        fun matches(field: SmartField, vararg values: String, tags: List<String> = emptyList(), progression: Double? = null) =
            austen.matchesSmartShelf(shelf(true, rule(field, *values)), tags, progression, now)

        // Then
        assertTrue(matches(SmartField.Author, "Brontë", "jane austen"))
        assertFalse(matches(SmartField.Author, "Brontë"))
        assertTrue(matches(SmartField.Series, "BENNET"))
        assertTrue(matches(SmartField.Tag, "Cozy", tags = listOf("cozy")))
        assertFalse(matches(SmartField.Tag, "Cozy"))
        assertTrue(matches(SmartField.Format, SmartValues.FORMAT_AUDIOBOOK))
        assertFalse(matches(SmartField.Format, SmartValues.FORMAT_READALOUD))
        assertTrue(matches(SmartField.State, SmartValues.STATE_NOT_STARTED))
        assertTrue(matches(SmartField.State, SmartValues.STATE_READING, progression = 0.4))
        assertTrue(matches(SmartField.State, SmartValues.STATE_FINISHED, progression = 0.99))
        assertFalse(matches(SmartField.State, SmartValues.STATE_FINISHED, progression = 0.5))
        assertTrue(matches(SmartField.Source, SmartValues.SOURCE_STORYTELLER))
        assertFalse(matches(SmartField.Source, SmartValues.SOURCE_DEVICE))
    }

    @Test
    fun `added matches books added within the days picked`() {
        // Given
        val recent = book(dateAdded = kotlin.time.Instant.fromEpochMilliseconds(now - 3 * day).toString())
        val old = book(dateAdded = "2020-01-01")
        val unknown = book(dateAdded = null)
        val lastWeek = shelf(true, rule(SmartField.Added, "7"))

        // Then
        assertTrue(recent.matchesSmartShelf(lastWeek, emptyList(), null, now))
        assertFalse(old.matchesSmartShelf(lastWeek, emptyList(), null, now))
        assertFalse(unknown.matchesSmartShelf(lastWeek, emptyList(), null, now))
    }

    @Test
    fun `all needs every rule but any needs one`() {
        // Given
        val book = book(authors = listOf("Jane Austen"))
        val rules = arrayOf(rule(SmartField.Author, "Jane Austen"), rule(SmartField.Format, SmartValues.FORMAT_AUDIOBOOK))

        // Then
        assertFalse(book.matchesSmartShelf(shelf(true, *rules), emptyList(), null, now))
        assertTrue(book.matchesSmartShelf(shelf(false, *rules), emptyList(), null, now))
    }

    @Test
    fun `a shelf with no rules this app knows matches nothing`() {
        // Given
        val book = book(authors = listOf("Jane Austen"))
        val unknown = shelf(false, SmartRule("rating", listOf("5")))

        // Then
        assertFalse(book.matchesSmartShelf(unknown, emptyList(), null, now))
        assertFalse(book.matchesSmartShelf(shelf(true), emptyList(), null, now))
        assertEquals(SmartValues.STATE_NOT_STARTED, readingState(0.0))
    }

    @Test
    fun `the state rule follows hand marks and an opened book`() {
        val book = book(authors = listOf("Jane Austen"))
        fun state(progression: Double?, mark: BookFinishMark?, opened: Boolean) =
            book.matchesSmartShelf(shelf(true, rule(SmartField.State, SmartValues.STATE_FINISHED)), emptyList(), progression, now, mark, opened)
        assertTrue(state(0.1, BookFinishMark(true, 5), opened = true))
        assertFalse(state(1.0, BookFinishMark(false, 5), opened = true))
        assertTrue(state(0.98, null, opened = true))
        assertEquals(SmartValues.STATE_NOT_STARTED, readingState(0.0, null, opened = true))
        assertEquals(SmartValues.STATE_READING, readingState(1.0, BookFinishMark(false, 5), opened = true))
        assertEquals(SmartValues.STATE_NOT_STARTED, readingState(null, null, opened = false))
    }

    private fun rule(field: SmartField, vararg values: String) = SmartRule(field.id, values.toList())

    private fun shelf(all: Boolean, vararg rules: SmartRule) = SmartShelf("s", "Shelf", all, rules.toList())

    private fun book(
        authors: List<String> = emptyList(),
        series: List<String> = emptyList(),
        audio: Boolean = false,
        dateAdded: String? = null,
    ) = BookUiModel.StorytellerBook(
        uuid = "b",
        serverId = "server",
        serverType = ServerType.Storyteller,
        title = "Book",
        description = null,
        coverUrl = null,
        subtitle = null,
        authors = authors,
        series = series.map { SeriesUiModel(it, it, null) },
        tags = emptyList(),
        statusName = null,
        rating = null,
        publicationDate = null,
        dateAdded = dateAdded,
        hasEbook = true,
        hasAudiobook = audio,
        hasReadaloud = false,
        ebookFilepath = null,
        audiobookFilepath = null,
        readaloudFilepath = null,
    )
}
