package com.retro99.statistics.ui

import com.retro99.books.domain.model.BookType
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.statistics.ui.model.toSessionUiModel
import java.util.Locale
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Session start and end times follow the phone's clock style, as the reader's clock does. */
class SessionTimeFormatTest {
    private val locale = Locale.getDefault()
    private val zone = TimeZone.getDefault()

    @BeforeTest fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    @AfterTest fun restore() {
        Locale.setDefault(locale)
        TimeZone.setDefault(zone)
    }

    // 2026-10-15 14:35 UTC to 15:05 UTC.
    private fun session() = ReadingSessionDomainModel(1, "b", "Book", BookType.EBOOK, 1_792_074_900_000,
        1_792_076_700_000, 1_800_000, null, null, null, 200).toSessionUiModel()

    @Test
    fun `a 24-hour locale shows 14 35`() {
        Locale.setDefault(Locale.GERMANY)
        assertEquals("14:35", session().startTimeFormatted)
        assertEquals("15:05", session().endTimeFormatted)
    }

    @Test
    fun `a 12-hour locale shows 2 35 PM`() {
        Locale.setDefault(Locale.US)
        val start = session().startTimeFormatted
        assertTrue(start.startsWith("2:35") && start.endsWith("PM"), start)
    }
}
