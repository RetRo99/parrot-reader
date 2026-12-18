package com.retro99.reader.ui.reader.saved

import com.retro99.reader.domain.usecase.SavedBookIdentity
import kotlin.test.Test
import kotlin.test.assertEquals

class LanguageModeBookTest {
    private fun identity(self: String, vararg copies: Pair<String, String>) = SavedBookIdentity(
        selfKey = copies.first { it.second == self }.first,
        selfUuid = self,
        keys = copies.mapTo(linkedSetOf()) { it.first },
        uuids = copies.mapTo(linkedSetOf()) { it.second },
    )

    private val library = "library:lib-1" to "lib-1"
    private val server = "audiobookshelf:abs-1" to "abs-1"
    private val storyteller = "storyteller:st-1" to "st-1"

    @Test fun `the library copy is read first and the others follow by id`() {
        assertEquals(listOf("lib-1", "abs-1", "st-1"), languageModeIds(identity("st-1", storyteller, server, library)))
    }

    @Test fun `the order is the same whichever copy is open`() {
        assertEquals(languageModeIds(identity("abs-1", server, library, storyteller)), languageModeIds(identity("lib-1", library, storyteller, server)))
    }

    @Test fun `a book with no library copy lists its copies by id`() {
        assertEquals(listOf("abs-1", "st-1"), languageModeIds(identity("st-1", storyteller, server)))
        assertEquals(listOf("abs-1"), languageModeIds(identity("abs-1", server)))
    }
}
