package com.retro99.reader.ui.tts

import com.retro99.database.api.tts.PrepareActivityEntry
import kotlin.test.Test
import kotlin.test.assertEquals

/** docs/prepare-smart-plan.md, B2: every row of the worked table. */
class PrepareActivityPaceTest {
    private val now = 30L * DAY
    private val order = (1..20).map { "c$it.xhtml" }

    /** [count] distinct files, the first [firstAgoMs] ago, the rest spread after it. */
    private fun ahead(count: Int, firstAgoMs: Long, listened: Boolean = true, readingOrder: List<String> = order): Int {
        val entries = (0 until count).map { i ->
            PrepareActivityEntry("c${i + 2}.xhtml", now - firstAgoMs + i * (firstAgoMs / (count + 1)))
        }
        return chaptersAhead(book(entries, listened), readingOrder, now)
    }

    private fun book(entries: List<PrepareActivityEntry>, listened: Boolean) =
        TtsActiveBook("book", "server", "c1.xhtml", now, listened, entries, latestEntryAtMs = 0)

    @Test fun `fast listener - the worked example rounds 4 point 8 up to 5`() =
        assertEquals(5, ahead(6, firstAgoMs = 5 * DAY / 2))

    @Test fun `very fast is capped at 5`() = assertEquals(5, ahead(9, firstAgoMs = 3 * DAY / 2))

    @Test fun `slow reader gets 1`() = assertEquals(1, ahead(2, firstAgoMs = 13 * DAY / 2, listened = false))

    @Test fun `one evening uses the one-day floor`() = assertEquals(4, ahead(2, firstAgoMs = 3 * HOUR))

    @Test fun `steady gets 2`() = assertEquals(2, ahead(3, firstAgoMs = 4 * DAY))

    @Test fun `D is clamped at seven days`() {
        // An entry exactly on the window edge: D = 7, 2 * 2 / 7 = 0.57, at least 1.
        assertEquals(1, ahead(2, firstAgoMs = 7 * DAY))
        // 14 files over 7 days: 2 a day, 4 for two days.
        assertEquals(4, ahead(14, firstAgoMs = 7 * DAY))
    }

    @Test fun `one file is unknown pace - 3 when listened - 1 when only read`() {
        assertEquals(3, ahead(1, firstAgoMs = DAY, listened = true))
        assertEquals(1, ahead(1, firstAgoMs = DAY, listened = false))
    }

    @Test fun `no files is unknown pace - 3 when listened - 1 when only read`() {
        assertEquals(3, ahead(0, firstAgoMs = DAY, listened = true))
        assertEquals(1, ahead(0, firstAgoMs = DAY, listened = false))
    }

    @Test fun `entries older than seven days do not count`() {
        val entries = listOf(
            PrepareActivityEntry("c2.xhtml", now - 8 * DAY),
            PrepareActivityEntry("c3.xhtml", now - 9 * DAY),
            PrepareActivityEntry("c4.xhtml", now - DAY),
        )
        assertEquals(3, chaptersAhead(book(entries, listened = true), order, now))
    }

    @Test fun `files not in this phone's reading order are ignored`() {
        val entries = listOf(PrepareActivityEntry("gone.xhtml", now - DAY), PrepareActivityEntry("c2.xhtml", now - DAY / 2))
        assertEquals(1, chaptersAhead(book(entries, listened = false), order, now))
    }

    @Test fun `the same file entered on two phones counts once`() {
        val entries = listOf(
            PrepareActivityEntry("c2.xhtml", now - 2 * DAY),
            PrepareActivityEntry("c2.xhtml", now - DAY),
        )
        assertEquals(1, chaptersAhead(book(entries, listened = false), order, now))
    }

    @Test fun `hrefs match by resource file`() {
        val entries = listOf(PrepareActivityEntry("/c2.xhtml#x", now - 3 * HOUR), PrepareActivityEntry("c3.xhtml", now - HOUR))
        assertEquals(4, chaptersAhead(book(entries, listened = false), order, now))
    }

    private companion object {
        const val HOUR = 60L * 60 * 1_000
        const val DAY = 24 * HOUR
    }
}
