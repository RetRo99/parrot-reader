package com.retro99.statistics.domain

import com.retro99.books.domain.model.BookType
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import kotlin.time.Clock

/** Keeps a session while it is open and saves it when it closes: OpenReadingSession in the app. */
interface OpenSessionKeeper {
    fun open(sessionSoFar: () -> ReadingSessionDomainModel?): String
    fun close(id: String, session: ReadingSessionDomainModel?)
}

/**
 * Owned by playback, not the screen, so notification and background listening count too.
 *
 * Pauses shorter than [mergePauseMs] (a dictionary "speak word" interruption, a quick stop)
 * continue the same session instead of splitting Statistics in two; longer pauses end it.
 * The session is written at [finish] (pause beyond the grace, book change or service
 * teardown), so the common stop path saves exactly one session per listening stretch.
 * [progression] is the player's share of the book (null while unknown): read at the start and
 * at the pause or finish, so a listen to the end counts as a finish.
 *
 * With a [keeper] the open session is also kept while it runs (its checkpoint reads
 * [sessionSoFar]), so an iPhone or web kill loses only the time since the last checkpoint. The
 * keeper then saves the final session instead of [saveSession] and drops the kept one, so time
 * is never counted twice.
 * shortcut: a kept session has no start progression and misses the time after the last checkpoint.
 */
class AudiobookSessionTracker(
    private val saveSession: (ReadingSessionDomainModel) -> Unit,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val createTimer: () -> ActiveSessionTimer = { ActiveSessionTimer() },
    private val mergePauseMs: Long = DEFAULT_MERGE_PAUSE_MS,
    private val progression: () -> Double? = { null },
    private val keeper: OpenSessionKeeper? = null,
) {
    private var bookUuid: String? = null
    private var bookTitle = ""
    private var timer: ActiveSessionTimer? = null
    private var startTime = 0L
    private var pausedAt: Long? = null
    private var startProgression: Double? = null
    private var pausedProgression: Double? = null
    private var keptId: String? = null

    /** A session is open (playing, or paused within the grace). */
    val isOpen: Boolean get() = timer != null

    fun setBook(uuid: String?, title: String) {
        if (uuid != bookUuid) finish()
        bookUuid = uuid
        bookTitle = title
    }

    fun setPlaying(playing: Boolean) {
        val activeTimer = timer
        if (playing) {
            if (activeTimer != null && pausedAt == null) return
            val pauseStartedAt = pausedAt
            if (activeTimer != null && pauseStartedAt != null && nowMillis() - pauseStartedAt <= mergePauseMs) {
                // A short pause resumes the same session.
                pausedAt = null
                activeTimer.setActive(true)
                return
            }
            finish()
            if (bookUuid != null) {
                startTime = nowMillis()
                pausedAt = null
                startProgression = progression()
                timer = createTimer().also { it.setActive(true) }
                keptId = keeper?.open(::sessionSoFar)
            }
        } else {
            if (activeTimer == null || pausedAt != null) return
            pausedAt = nowMillis()
            // Read now: by the finish the player may hold the next book.
            pausedProgression = progression()
            activeTimer.setActive(false)
        }
    }

    fun finish() {
        val duration = timer?.finish() ?: return
        timer = null
        val id = keptId
        keptId = null
        val session = build(duration)
        pausedAt = null
        if (keeper != null && id != null) keeper.close(id, session) else session?.let(saveSession)
    }

    /** What a checkpoint keeps: the session as if it ended now (or at its pause). */
    private fun sessionSoFar(): ReadingSessionDomainModel? = build(timer?.elapsedMs() ?: return null)

    private fun build(duration: Long): ReadingSessionDomainModel? {
        val uuid = bookUuid ?: return null
        if (duration <= 0L) return null
        return ReadingSessionDomainModel(
            id = 0,
            bookUuid = uuid,
            bookTitle = bookTitle,
            bookType = BookType.AUDIOBOOK,
            startTime = startTime,
            endTime = pausedAt ?: nowMillis(),
            durationMs = duration,
            pagesRead = null,
            startProgression = startProgression,
            endProgression = if (pausedAt != null) pausedProgression else progression(),
            readingSpeedWpm = null,
        )
    }

    companion object {
        /** Comfortably longer than a spoken word (a few seconds), shorter than a real stop. */
        const val DEFAULT_MERGE_PAUSE_MS = 10_000L
    }
}
