package com.retro99.home.ui.navigation

import com.retro99.books.domain.model.BookType
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** QA-BUG-1021: Home's Listen counts the time its voice plays, once. */
class ListenReadingTimeTest {
    private var clock = 1_000_000L
    private val opened = mutableListOf<String>()
    private val closed = mutableListOf<Pair<String, ReadingSessionDomainModel?>>()
    private val store = object : ListenReadingTime.Sessions {
        override fun open(sessionSoFar: () -> ReadingSessionDomainModel?): String = "s${opened.size}".also { opened += it }
        override fun close(id: String, session: ReadingSessionDomainModel?) { closed += id to session }
    }
    private val time = ListenReadingTime(store, wallClock = { clock }, elapsed = { clock })
    private val book = "book-1"

    private fun start() = time.voiceStarted(book, "Parrot Smoke Book", BookType.EBOOK)
    private fun playing(visible: Set<String> = emptySet()) = time.update(book, true, visible)
    private fun paused(visible: Set<String> = emptySet()) = time.update(book, false, visible)
    private fun recorded() = closed.mapNotNull { it.second }

    @Test fun `a hidden Listen playing 30 seconds records 30 seconds for its book`() {
        start(); playing(); clock += 30_000; paused(); time.finish()
        assertEquals(1, recorded().size, "one session is saved")
        val session = recorded().first()
        assertEquals(30_000L, session.durationMs)
        assertEquals(book, session.bookUuid)
        assertEquals("Parrot Smoke Book", session.bookTitle)
        assertEquals(BookType.EBOOK, session.bookType)
    }

    @Test fun `time while loading and while paused is not counted`() {
        start(); paused(); clock += 5_000
        playing(); clock += 10_000
        paused(); clock += 20_000
        playing(); clock += 7_000
        time.finish()
        assertEquals(listOf(17_000L), recorded().map { it.durationMs })
    }

    @Test fun `a Listen that never started its voice records nothing`() {
        playing(); clock += 30_000; paused(); time.finish()
        assertTrue(recorded().isEmpty())
    }

    // Round 8, item 6a (meaning changed: round 7 ended the Listen's session for good when a visible reader opened).
    @Test fun `a visible reader takes over while it is open and the Listen counts again when it closes`() {
        start(); playing(); clock += 12_000
        time.update(book, true, setOf(book)) // Continue reading opened the reader, which counts its own time from here
        clock += 40_000
        time.update(book, true, emptySet()) // the reader closed while the voice goes on
        clock += 20_000
        time.finish()
        assertEquals(listOf(32_000L), recorded().map { it.durationMs }, "the 40 s of the visible reader were counted here too, or the 20 s after it were lost")
        assertEquals(1, opened.size, "one session, kept across the visible reader")
    }

    @Test fun `a visible reader open while the voice stops ends the session with what was counted`() {
        start(); playing(); clock += 10_000
        time.update(book, true, setOf(book))
        clock += 5_000
        time.update(null, false, setOf(book))
        assertEquals(listOf(10_000L), recorded().map { it.durationMs })
    }

    // Round 8, item 6: a session open at midnight belongs to the day it started; the time after it goes to the next day.
    @Test fun `a session that goes on past midnight is cut there so the streak counts both days`() {
        val day = 86_400_000L
        val cut = ListenReadingTime(store, wallClock = { clock }, elapsed = { clock }, dayOf = { it / day })
        clock = 3 * day - 40_000L
        cut.voiceStarted(book, "Parrot Smoke Book", BookType.EBOOK)
        cut.update(book, true, emptySet())
        clock += 70_000 // 30 s into the next day
        cut.tick()
        clock += 10_000
        cut.finish()
        val sessions = recorded()
        assertEquals(listOf(70_000L, 10_000L), sessions.map { it.durationMs }, "the sessions were not cut at midnight")
        assertEquals(listOf(2L, 3L), sessions.map { it.startTime / day })
    }

    @Test fun `another book playing ends the session with what the Listen played`() {
        start(); playing(); clock += 9_000
        time.update("other-book", true, emptySet())
        clock += 50_000
        time.finish()
        assertEquals(listOf(9_000L), recorded().map { it.durationMs })
    }

    @Test fun `the player stopping after the voice played ends the session but a not yet showing player does not`() {
        start(); time.update(null, false, emptySet()); clock += 2_000 // the mini-player has not shown the book yet
        playing(); clock += 6_000
        time.update(null, false, emptySet()) // the mini-player was closed
        assertEquals(listOf(6_000L), recorded().map { it.durationMs })
    }

    // Found on the emulator (round 7): the player already showed the book playing when the hidden reader's start signal came.
    @Test fun `a voice already playing when the start signal comes is counted from then on`() {
        playing(); clock += 3_000
        start(); clock += 10_000
        time.finish()
        assertEquals(listOf(10_000L), recorded().map { it.durationMs })
    }
}
