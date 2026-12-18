package com.retro99.cloudaccount.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class ConflictBookTitlesTest {
    @Test
    fun `title list shows first five and the number remaining`() {
        assertEquals(
            listOf("Book 1", "Book 2", "Book 3", "Book 4", "Book 5") to 2,
            conflictBookTitlePreview((1..7).map { "Book $it" }),
        )
    }
}
