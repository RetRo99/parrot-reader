package com.retro99.home.ui.navigation

import com.retro99.books.domain.BookLength
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.model.BookProgressInfoUiModel
import kotlin.test.Test
import kotlin.test.assertEquals

class ContinueReadingProgressTest {
    // The Gift of the Magi: 5115 words, the last 2908 the licence, so the story ends at 43% raw.
    private val magi = BookLength(words = 5115, backMatterWords = 2908)
    private val reading = CurrentlyReadingUiModel(
        serverId = "local", bookUuid = "magi", bookType = BookType.EBOOK, bookTitle = "The Gift of the Magi",
        coverUrl = null, totalProgression = 0.432,
    )

    @Test
    fun `the card shows the story's percent from the library's progress`() {
        val info = BookProgressInfoUiModel(bookUuid = "magi", localProgression = 0.432, remoteProgression = null, hasAnyCached = true, length = magi)
        assertEquals(1.0, continueProgression(info, reading))
    }

    @Test
    fun `before the library loads the card uses the length Continue carries`() {
        assertEquals(1.0, continueProgression(null, reading.copy(length = magi)))
        assertEquals(100, reading.copy(length = magi).progressPercent)
    }

    @Test
    fun `with no stored length the card shows the raw percent`() {
        assertEquals(0.432, continueProgression(null, reading))
        assertEquals(43, reading.progressPercent)
    }
}
