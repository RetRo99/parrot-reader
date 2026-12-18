package com.retro99.books.ui.model

import com.retro99.books.domain.model.BookProgressInfoDomainModel
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The list row and the book details screen show this percent. It must be the shared
 * [com.retro99.books.domain.BookFinish.shownPercent], so no surface can round a fraction differently from the others.
 */
class BookProgressInfoUiModelTest {

    @Test
    fun theUiPercentIsTheDomainPercent() {
        val domain = BookProgressInfoDomainModel(
            bookUuid = "book-1",
            localProgression = 0.869,
            remoteProgression = 0.79,
            isEbookCached = true,
            isAudiobookCached = false,
            isReadaloudCached = false,
        )

        val uiModel = domain.toUiModel()

        assertEquals(com.retro99.books.domain.BookFinish.shownPercent(domain.displayProgression, null), uiModel.progressPercent)
        assertEquals(86, uiModel.localProgressPercent)
        assertEquals(79, uiModel.remoteProgressPercent)
        assertEquals(86, uiModel.progressPercent)
    }
}

/** Item 3: the shown percent is the story's, with the stored Gutenberg licence left out. */
class ShownStoryPercentTest {
    private val magi = com.retro99.books.domain.BookLength(words = 5_115, backMatterWords = 2_908)

    private fun info(progression: Double?, length: com.retro99.books.domain.BookLength?, remote: Double? = null) =
        BookProgressInfoUiModel("b", progression, remote, hasAnyCached = true, length = length)

    @Test
    fun theLastStoryPageShows100() {
        val atStoryEnd = info(2_207.0 / 5_115, magi)
        assertEquals(100, atStoryEnd.progressPercent)
        assertEquals(1.0, atStoryEnd.shownProgression!!, 1e-9)
        // The raw value stays for the finished rule.
        assertEquals(2_207.0 / 5_115, atStoryEnd.displayProgression!!, 1e-12)
    }

    @Test
    fun halfTheStoryShowsAbout50() {
        val half = info(0.5 * 2_207 / 5_115, magi)
        assertEquals(true, half.progressPercent in 49..50, "was ${half.progressPercent}")
    }

    @Test
    fun theConflictLinesShowTheStoryPercentToo() {
        val both = info(2_207.0 / 5_115, magi, remote = 0.5 * 2_207 / 5_115)
        assertEquals(100, both.localProgressPercent)
        assertEquals(true, both.remoteProgressPercent in 49..50)
        assertEquals(1.0, both.shownLocalProgression!!, 1e-9)
    }

    @Test
    fun aBookWithNoLengthShowsTheRawPercent() {
        val raw = info(0.431, null)
        assertEquals(43, raw.progressPercent)
        assertEquals(0.431, raw.shownProgression)
    }
}
