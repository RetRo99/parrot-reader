package com.retro99.reader.ui.reader.saved

import com.retro99.reader.ui.navigator.PageText
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.model.TextAnchor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * QA-BUG-0168 (not reproduced on the Fold 3): what highlighting next to highlights saves, from the
 * page script's answer to the merger. No annotated highlight may lose its note.
 */
class MergeSelectionTest {
    private val now = Instant.parse("2026-11-12T12:00:00Z")

    private fun item(id: String, quote: String, note: String? = null, created: String = "2026-11-12T10:00:00Z") = SavedItem(
        id = id,
        book = SavedBookRef(key = "library:b", uuid = "b", title = "Frankenstein", author = "M. Shelley"),
        type = SavedItemType.Highlight,
        location = SavedLocation(href = "c2.xhtml", mediaType = "application/xhtml+xml", progression = 0.09, totalProgression = 0.18, position = null, chapterTitle = "Chapter II"),
        anchor = TextAnchor(before = null, quote = quote, after = null),
        color = HighlightColor.Rose,
        note = note,
        audio = null,
        snippetPending = false,
        createdAt = Instant.parse(created),
        updatedAt = Instant.parse(created),
        remoteRevision = null,
    )

    private val fresh = item("new", "the")
    private fun range(vararg ids: String) = PageText(quote = "the hidden laws", before = "learn ", after = " of nature", progression = 0.09, ids = ids.toList())

    @Test
    fun `an annotated highlight next to the selection keeps its note when the selection joins it`() {
        val hidden = item("hidden", "hidden", note = "QA_note_two")

        val result = mergeSelection(listOf(hidden), range("hidden"), fresh, fresh.location, HighlightColor.Amber, now)

        assertEquals("hidden", result.survivor.id)
        assertEquals("QA_note_two", result.survivor.note)
        assertEquals("the hidden laws", result.survivor.anchor?.quote)
        assertEquals(emptyList(), result.absorbedIds)
    }

    @Test
    fun `two annotated highlights joined by the selection keep both notes and the older id`() {
        val older = item("a", "the", note = "first", created = "2026-11-12T09:00:00Z")
        val newer = item("b", "laws", note = "second", created = "2026-11-12T10:00:00Z")
        val untouched = item("c", "gladness", note = "elsewhere")

        val result = mergeSelection(listOf(newer, untouched, older), range("a", "b"), fresh, fresh.location, HighlightColor.Amber, now)

        assertEquals("a", result.survivor.id)
        assertEquals("first\n\nsecond", result.survivor.note)
        assertEquals(listOf("b"), result.absorbedIds)
    }

    @Test
    fun `a selection that touches nothing saves only the new highlight`() {
        val far = item("far", "gladness", note = "keep me")

        val result = mergeSelection(listOf(far), range(), fresh, fresh.location, HighlightColor.Amber, now)

        assertEquals("new", result.survivor.id)
        assertEquals(emptyList(), result.absorbedIds)
    }
}
