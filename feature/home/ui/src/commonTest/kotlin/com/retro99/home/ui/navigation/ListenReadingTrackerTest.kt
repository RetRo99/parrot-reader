package com.retro99.home.ui.navigation

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.statistics.domain.StatisticsSessionCalendar
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Round 8, item 6 (QA-BUG-1021): the Listen's reading time follows the playback by itself, with no ViewModel. Time is virtual: the
 * wall clock is a start plus the test clock.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ListenReadingTrackerTest {
    private val day = 86_400_000L
    private val book = "book-1"

    private class Fixture(val scope: TestScope, startWall: Long) {
        val info = MutableStateFlow<NowPlayingInfo?>(null)
        var sessionPlaying = false
        val visible = MutableStateFlow<Set<String>>(emptySet())
        var checkpoints = 0
        val opened = mutableListOf<() -> ReadingSessionDomainModel?>()
        val closed = mutableListOf<ReadingSessionDomainModel>()
        private val now get() = scope.testScheduler.currentTime
        private val sessions = object : ListenReadingTime.Sessions {
            override fun open(sessionSoFar: () -> ReadingSessionDomainModel?): String = "s${opened.size}".also { opened += sessionSoFar }
            override fun close(id: String, session: ReadingSessionDomainModel?) { session?.let { closed += it } }
        }
        val tracker = ListenReadingTracker(
            time = ListenReadingTime(sessions, wallClock = { startWall + now }, elapsed = { now }, dayOf = { it / 86_400_000L }),
            scope = scope.backgroundScope,
            nowPlayingInfo = info,
            sessionPlaying = { sessionPlaying },
            visibleReaders = visible,
            checkpoint = { checkpoints++ },
        )
        fun showBook(book: String) { info.value = NowPlayingInfo("s", book, BookType.EBOOK, "Title", null) }
        fun soFar(): Long = opened.lastOrNull()?.invoke()?.durationMs ?: 0L
    }

    private fun TestScope.fixture(startWall: Long = 10 * 86_400_000L) = Fixture(this, startWall)

    private fun Fixture.start() {
        showBook(book)
        tracker.voiceStarted(book, "Title", BookType.EBOOK)
        scope.runCurrent()
    }

    @Test fun `the silent gaps between sentences count because the session plays`() = runTest {
        val f = fixture()
        f.sessionPlaying = true // the player's own isPlaying is false in a gap; the session's state is what counts
        f.start()
        advanceTimeBy(60_000)
        assertEquals(60_000L, f.soFar(), "the gaps between sentences were not counted")
    }

    @Test fun `a pause stops the count and a play starts it again`() = runTest {
        val f = fixture()
        f.sessionPlaying = true
        f.start()
        advanceTimeBy(10_000)
        f.sessionPlaying = false
        advanceTimeBy(20_000)
        f.sessionPlaying = true
        advanceTimeBy(5_000)
        assertTrue(f.soFar() in 14_000L..16_000L, "counted ${f.soFar()} ms for 10 s of voice, 20 s of pause, 5 s of voice")
    }

    @Test fun `a visible reader that closes while the voice plays on gives the count back to the Listen`() = runTest {
        val f = fixture()
        f.sessionPlaying = true
        f.start()
        advanceTimeBy(12_000)
        f.visible.value = setOf(book)
        advanceTimeBy(40_000)
        f.visible.value = emptySet()
        advanceTimeBy(20_000)
        assertEquals(32_000L, f.soFar(), "the Listen did not count again after the visible reader closed")
    }

    @Test fun `the session ends when the playback ends with nothing else to end it`() = runTest {
        val f = fixture()
        f.sessionPlaying = true
        f.start()
        advanceTimeBy(45_000)
        f.info.value = null // the mini-player closed
        advanceTimeBy(2_000)
        assertEquals(listOf(45_000L), f.closed.map { it.durationMs })
    }

    @Test fun `the open session is checkpointed every 30 seconds and not after it ended`() = runTest {
        val f = fixture()
        f.sessionPlaying = true
        f.start()
        advanceTimeBy(95_000)
        assertEquals(3, f.checkpoints, "checkpoints in 95 s")
        f.info.value = null
        advanceTimeBy(1_500)
        val before = f.checkpoints
        advanceTimeBy(120_000)
        assertEquals(before, f.checkpoints, "checkpoints went on after the session ended")
    }

    @Test fun `a voice playing across midnight counts for both days and the streak grows`() = runTest {
        val f = fixture(startWall = 20 * day - 30_000L) // 30 s before midnight
        f.sessionPlaying = true
        f.start()
        advanceTimeBy(80_000)
        f.info.value = null
        advanceTimeBy(2_000)
        assertEquals(listOf(30_000L, 50_000L), f.closed.map { it.durationMs }, "the session was not cut at midnight")
        val streak = StatisticsSessionCalendar.streak(f.closed, LocalDate.fromEpochDays(20), TimeZone.UTC)
        assertEquals(2, streak.currentStreak)
        assertEquals(LocalDate.fromEpochDays(19).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds() / day, f.closed.first().startTime / day)
    }

    @Test fun `a second start for the book already counted does not open a second session`() = runTest {
        val f = fixture()
        f.sessionPlaying = true
        f.start()
        advanceTimeBy(5_000)
        f.tracker.voiceStarted(book, "Title", BookType.EBOOK)
        advanceTimeBy(5_000)
        assertEquals(1, f.opened.size)
        assertEquals(10_000L, f.soFar())
    }
}
