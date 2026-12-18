package com.retro99.books.ui.detail

import com.retro99.books.domain.BookFinishMark
import com.retro99.books.ui.model.BookProgressInfoUiModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The book page says Finished by the shared rule: the hand mark, else 98%. */
class BookDetailFinishStateTest {
    private fun at(progress: Double?, mark: BookFinishMark?) = BookDetailViewState(
        progressInfo = progress?.let { BookProgressInfoUiModel("b", it, null, hasAnyCached = false) },
        finishMark = mark,
    ).withFinishState()

    @Test
    fun finishedAt98PercentWithNoMarkAndNoDate() {
        val state = at(0.98, null)
        assertTrue(state.isFinished)
        assertNull(state.finishedAtMillis)
        assertFalse(at(0.979, null).isFinished)
    }

    @Test
    fun theHandMarkDecidesWhateverTheProgress() {
        val marked = at(0.1, BookFinishMark(true, 5))
        assertTrue(marked.isFinished)
        assertEquals(5L, marked.finishedAtMillis)
        val unread = at(1.0, BookFinishMark(false, 9))
        assertFalse(unread.isFinished)
        assertNull(unread.finishedAtMillis)
    }
}
