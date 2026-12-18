package com.retro99.books.ui.list

import androidx.compose.ui.state.ToggleableState
import com.retro99.books.domain.UserShelf
import kotlin.test.Test
import kotlin.test.assertEquals

class BulkSheetsTest {
    private val books = setOf("a", "b", "c")

    @Test
    fun shelfCountsTheSelectedBooksAlreadyOnIt() {
        assertEquals(3, alreadyOn(UserShelf("s", "All", listOf("a", "b", "c", "d")), books))
        assertEquals(1, alreadyOn(UserShelf("s", "Some", listOf("b", "x")), books))
    }

    @Test
    fun tagRowsStartOnOffOrMixedIgnoringCase() {
        val tags = mapOf("a" to listOf("Cosy"), "b" to listOf("cosy", "Winter"), "c" to listOf("COSY"))
        assertEquals(ToggleableState.On, startingTagState("cosy", books, tags))
        assertEquals(ToggleableState.Indeterminate, startingTagState("Winter", books, tags))
        assertEquals(ToggleableState.Off, startingTagState("Summer", books, tags))
    }

    @Test
    fun mixedOnlyStartsAndOnlyChangedRowsApply() {
        assertEquals(ToggleableState.On, ToggleableState.Indeterminate.next())
        assertEquals(ToggleableState.Off, ToggleableState.On.next())
        assertEquals(ToggleableState.On, ToggleableState.Off.next())
        val start = mapOf("cosy" to ToggleableState.On, "winter" to ToggleableState.Indeterminate, "old" to ToggleableState.Off)
        val now = start + mapOf("cosy" to ToggleableState.Off, "new" to ToggleableState.On)
        assertEquals(setOf("new") to setOf("cosy"), tagChanges(start, now))
    }
}
