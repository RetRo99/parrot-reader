package com.retro99.saved.domain

import com.retro99.saved.domain.model.SavedFilter
import com.retro99.saved.domain.model.SavedItemType
import kotlin.test.Test
import kotlin.test.assertEquals

class SavedFilterTest {
    @Test fun withNotesSelectsEveryItemWithNoteTextWhateverItsKind() {
        val items = listOf(
            item("plain"),
            item("noted", note = "why"),
            item("bookmark-noted", type = SavedItemType.Bookmark, note = "later"),
            item("blank-note", note = "  "),
            item("bookmark", type = SavedItemType.Bookmark),
        )
        assertEquals(listOf("noted", "bookmark-noted"), items.filter { SavedFilter.Notes.matches(it) }.map { it.id })
    }
}
