package com.retro99.statistics.ui.model

import com.retro99.base.ui.compose.TextWrapper
import com.retro99.statistics.domain.model.BookReadingStatsDomainModel
import com.retro99.translations.StringRes
import resources.translations.statistics_hours
import resources.translations.statistics_hours_minutes
import kotlin.test.Test
import kotlin.test.assertEquals

/** The book list and the overview cards both read reading time; at exactly an hour both say "1h". */
class ReadingTimeFormatTest {
    private fun bookTime(ms: Long) = BookReadingStatsDomainModel("b", "Book", null, ms, 1).toBookUiModel().totalTimeFormatted

    @Test
    fun `exactly one hour reads 1h - not 1h 0m`() {
        assertEquals(TextWrapper.Resource(StringRes.statistics_hours, 1L), bookTime(3_600_000))
    }

    @Test
    fun `an hour and minutes keeps both`() {
        assertEquals(TextWrapper.Resource(StringRes.statistics_hours_minutes, 1L, 12L), bookTime(4_320_000))
    }
}
