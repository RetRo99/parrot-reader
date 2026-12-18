package com.retro99.home.ui.navigation

import com.retro99.books.domain.model.BookType
import com.retro99.statistics.domain.ActiveSessionTimer
import com.retro99.statistics.domain.model.ReadingSessionDomainModel

/**
 * QA-BUG-1021 (owner decision 2026-11-18): a Listen from Home counts reading time and the streak as normal read aloud does in the
 * visible reader. The hidden reader is gone once its voice plays, so [ListenReadingTracker] keeps the session: it counts only the time the
 * voice plays for the Listen's book, never while loading, never for a Listen that was cancelled or failed (those never call [voiceStarted]),
 * and not while a visible reader of that book is open (that reader counts its own time, so nothing is counted twice) but again
 * when it closes while the voice plays on (round 8, item 6a). A session open at midnight is cut there (a session belongs to the day it starts).
 */
internal class ListenReadingTime(
    private val sessions: Sessions,
    private val wallClock: () -> Long,
    private val elapsed: () -> Long,
    /** The calendar day of a wall-clock time, as a number: a session belongs to the day it starts, so one that goes on past midnight is cut there. */
    private val dayOf: (Long) -> Long = { it / 86_400_000L },
) {
    /** Where a session goes: [open] keeps it as left-over if the app dies, [close] saves it (null: nothing to save). */
    interface Sessions {
        fun open(sessionSoFar: () -> ReadingSessionDomainModel?): String
        fun close(id: String, session: ReadingSessionDomainModel?)
    }

    private var timer = newTimer()
    private var sessionId: String? = null
    private var startTime = 0L
    private var counting = false

    private fun newTimer() = ActiveSessionTimer(elapsed)

    private var bookUuid: String? = null
    private var title = ""
    private var type = BookType.EBOOK
    private var shown = false

    private class Player(val book: String?, val playing: Boolean, val visible: Set<String>, val title: String?)
    private var last = Player(null, false, emptySet(), null)

    /** The hidden reader's voice for [bookUuid] played: from now on its playing time counts. */
    fun voiceStarted(bookUuid: String, bookTitle: String, bookType: BookType) {
        if (this.bookUuid == bookUuid) return
        end()
        this.bookUuid = bookUuid
        title = bookTitle
        type = bookType
        shown = false
        timer = newTimer()
        // The player usually showed the book playing before this start signal came: take that state up now, not at its next change.
        update(last.book, last.playing, last.visible, last.title)
    }

    /** What the player does now ([sessionPlaying]: the session plays, gaps between sentences included), and which books have a visible reader open. */
    fun update(playingBookUuid: String?, sessionPlaying: Boolean, visibleReaders: Set<String>, playingTitle: String? = null) {
        last = Player(playingBookUuid, sessionPlaying, visibleReaders, playingTitle)
        val book = bookUuid ?: return
        if (playingBookUuid == book) {
            shown = true
            playingTitle?.takeIf { it.isNotBlank() }?.let { title = it }
        }
        // Another book, or no player any more once the book had shown there: the Listen is over. Before it shows, wait.
        else if (playingBookUuid != null || shown) return end()
        // A visible reader of the book counts its own time while it is open: this one waits, and counts again when it closes.
        val active = playingBookUuid == book && sessionPlaying && book !in visibleReaders
        rollDay()
        if (active && sessionId == null) {
            startTime = wallClock()
            sessionId = sessions.open(::sessionSoFar)
        }
        counting = active
        timer.setActive(active)
    }

    /** A Listen is being followed: its voice started and the player has not ended it yet. */
    val isTracking: Boolean get() = bookUuid != null

    /**
     * Time passes with no change of state: a session that is open past midnight is cut there (the streak counts both days).
     * shortcut: the time between midnight and the tick that sees it (at most the tick, 30 s) counts for the day that ended.
     */
    fun tick() = rollDay()

    private fun rollDay() {
        val id = sessionId ?: return
        if (dayOf(wallClock()) == dayOf(startTime)) return
        sessions.close(id, session(timer.finish() ?: 0L))
        timer = newTimer().also { it.setActive(counting) }
        startTime = wallClock()
        sessionId = sessions.open(::sessionSoFar)
    }

    /** What was counted is saved. */
    fun finish() = end()

    private fun sessionSoFar(): ReadingSessionDomainModel? = session(timer.elapsedMs())

    private fun session(durationMs: Long): ReadingSessionDomainModel? {
        val book = bookUuid ?: return null
        if (durationMs <= 0L) return null
        return ReadingSessionDomainModel(
            id = 0, bookUuid = book, bookTitle = title, bookType = type,
            startTime = startTime, endTime = wallClock(), durationMs = durationMs,
            pagesRead = null, startProgression = null, endProgression = null, readingSpeedWpm = null,
        )
    }

    private fun end() {
        if (bookUuid == null) return
        val duration = timer.finish() ?: 0L
        sessionId?.let { sessions.close(it, session(duration)) }
        bookUuid = null
        sessionId = null
        counting = false
        shown = false
    }
}
