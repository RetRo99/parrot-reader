package com.retro99.statistics.domain

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.model.BookType
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.statistics.domain.model.BookReadingStatsDomainModel
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.statistics.domain.model.ReadingStatisticsDomainModel
import com.retro99.statistics.domain.model.ReadingStreakDomainModel
import com.retro99.statistics.domain.usecase.SaveReadingSessionUseCase
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A reader left by a reload, a closed tab or a killed app, and what the next start saves. */
class OpenReadingSessionTest {
    // What survives the process: the device's preferences and the database rows.
    private val preferences = InMemoryPreferences()
    private val rows = SavedRows()
    private val profiles = Profiles("P")

    /** A new start of the app: a new OpenReadingSession over the same preferences and rows. */
    private fun newProcess() = OpenReadingSession(preferences, SaveReadingSessionUseCase(rows), profiles)

    /** An audiobook tracker over a process, as the hosts build it; [clock] is the tracker's time. */
    private fun listening(process: OpenReadingSession, scope: CoroutineScope, clock: () -> Long) = AudiobookSessionTracker(
        saveSession = {},
        nowMillis = clock,
        createTimer = { ActiveSessionTimer(clock) },
        keeper = object : OpenSessionKeeper {
            override fun open(sessionSoFar: () -> ReadingSessionDomainModel?) = process.open(sessionSoFar)
            override fun close(id: String, session: ReadingSessionDomainModel?) {
                scope.launch(start = CoroutineStart.UNDISPATCHED) { process.close(id, session) }
            }
        },
    )

    @Test
    fun `a killed audiobook session keeps the listening until the last checkpoint`() = runTest {
        var now = 0L
        val process = newProcess()
        val tracker = listening(process, this) { now }
        tracker.setBook("a", "A")
        tracker.setPlaying(true)
        now = 90_000L
        process.checkpoint()
        now = 100_000L // Listened on after it, then the app was killed.

        newProcess().saveLeft()

        assertEquals(listOf(90_000L), rows.durations(), "the 90 seconds up to the checkpoint")
    }

    @Test
    fun `an audiobook session closed after a checkpoint is saved once with the whole time`() = runTest {
        var now = 0L
        val process = newProcess()
        val tracker = listening(process, this) { now }
        tracker.setBook("a", "A")
        tracker.setPlaying(true)
        now = 60_000L
        process.checkpoint()
        now = 120_000L
        tracker.finish()

        newProcess().saveLeft()

        assertEquals(listOf(120_000L), rows.durations(), "close replaces the kept 60 seconds")
    }

    @Test
    fun `a paused then resumed audiobook session is not counted twice by a later checkpoint`() = runTest {
        var now = 0L
        val process = newProcess()
        val tracker = listening(process, this) { now }
        tracker.setBook("a", "A")
        tracker.setPlaying(true)
        now = 40_000L
        tracker.setPlaying(false)
        process.checkpoint()
        now = 45_000L
        tracker.setPlaying(true) // Within the grace: the same session.
        now = 75_000L
        process.checkpoint()

        newProcess().saveLeft()

        assertEquals(listOf(70_000L), rows.durations(), "40 + 30 seconds of playing")
    }

    @Test
    fun readerLeftWithoutCloseKeepsTheTimeReadUntilItWasHidden() = runTest {
        val reader = Reader(newProcess())
        reader.open()
        reader.read(120_000L)
        reader.hide() // The page is hidden or the app goes to the background; then it is gone.

        newProcess().saveLeft() // The next start.

        assertEquals(listOf(120_000L), rows.durations(), "the time read before the page closed")
    }

    @Test
    fun readingOnAfterACheckpointIsNotCountedTwice() = runTest {
        val reader = Reader(newProcess())
        reader.open()
        reader.read(60_000L)
        reader.hide()
        reader.show()
        reader.read(60_000L)
        reader.hide()

        newProcess().saveLeft()

        assertEquals(listOf(120_000L), rows.durations(), "one session of both minutes, not 60 + 120")
    }

    @Test
    fun closeAfterACheckpointSavesTheRestOnce() = runTest {
        val reader = Reader(newProcess())
        reader.open()
        reader.read(60_000L)
        reader.hide()
        reader.show()
        reader.read(60_000L)
        reader.close()

        newProcess().saveLeft()

        assertEquals(listOf(120_000L), rows.durations(), "close saves the session; nothing is left to save again")
    }

    @Test
    fun aLeftSessionFollowsTheThirtySecondRule() = runTest {
        val short = Reader(newProcess())
        short.open()
        short.read(20_000L)
        short.hide()
        newProcess().saveLeft()
        assertEquals(emptyList(), rows.durations(), "20 seconds is not a session")

        val long = Reader(newProcess())
        long.open()
        long.read(30_000L)
        long.hide()
        newProcess().saveLeft()
        assertEquals(listOf(30_000L), rows.durations(), "30 seconds is")
    }

    @Test
    fun aLeftSessionIsSavedOnceAndANewReaderCannotOverwriteIt() = runTest {
        val left = Reader(newProcess())
        left.open()
        left.read(90_000L)
        left.hide()

        val next = newProcess()
        val reader = Reader(next)
        reader.open() // Saves the left session first, as the reader does before keeping its own.
        reader.read(40_000L)
        reader.hide()
        next.saveLeft() // The start's own call, after the reader's: nothing more.

        assertEquals(listOf(90_000L), rows.durations())
        newProcess().saveLeft()
        assertEquals(listOf(90_000L, 40_000L), rows.durations())
    }

    @Test
    fun aFailedSaveIsRetriedAndNotOverwrittenByTheNextReader() = runTest {
        val left = Reader(newProcess())
        left.open()
        left.read(90_000L)
        left.hide()

        val next = newProcess()
        rows.failing = true
        next.saveLeft() // The start's save fails: the database refused the row.
        assertEquals(emptyList(), rows.durations())
        rows.failing = false

        val reader = Reader(next)
        reader.open() // Same process: the left session is tried again, not replaced.
        reader.read(40_000L)
        reader.hide()
        assertEquals(listOf(90_000L), rows.durations(), "the failed save retried in the same process")

        newProcess().saveLeft()
        assertEquals(listOf(90_000L, 40_000L), rows.durations(), "and the new reader's kept separately")
    }

    @Test
    fun closeWithAFailingRowWriteKeepsTheSession() = runTest {
        val reader = Reader(newProcess())
        reader.open()
        reader.read(60_000L)
        reader.hide()
        reader.show()
        reader.read(60_000L)
        rows.failing = true
        reader.close()
        rows.failing = false

        newProcess().saveLeft()

        assertEquals(listOf(120_000L), rows.durations(), "the whole session, saved at the next start")
    }

    @Test
    fun twoOverlappingReadersKeepBothSessionsAndSaveEachOnce() = runTest {
        val process = newProcess()
        val first = Reader(process) // Book A stays on the back stack while B opens.
        first.open()
        first.read(60_000L)
        first.hide()
        val second = Reader(process)
        second.open()
        second.read(90_000L)
        second.hide()
        first.close()
        assertEquals(listOf(60_000L), rows.durations(), "A's close saves A")

        newProcess().saveLeft() // B was left: the app was killed.
        newProcess().saveLeft()

        assertEquals(listOf(60_000L, 90_000L), rows.durations(), "B kept through A's close, saved once")
    }

    @Test
    fun twoReadersLeftAreEachSavedOnce() = runTest {
        val process = newProcess()
        val first = Reader(process)
        first.open()
        first.read(60_000L)
        first.hide()
        val second = Reader(process)
        second.open()
        second.read(90_000L)
        second.hide()

        newProcess().saveLeft()
        newProcess().saveLeft()

        assertEquals(listOf(60_000L, 90_000L), rows.durations().sorted())
    }

    @Test
    fun aSessionOfOneProfileIsSavedOnlyWhenThatProfileIsActive() = runTest {
        val reader = Reader(newProcess())
        reader.open()
        reader.read(60_000L)
        reader.hide()

        profiles.active = "Q" // Another profile is open at the next start.
        val next = newProcess()
        next.saveLeft()
        assertEquals(emptyList(), rows.durations(), "not into profile Q")

        profiles.active = "P"
        next.saveLeft()
        next.saveLeft()
        assertEquals(listOf(60_000L), rows.durations(), "into P once P is active, once")
        assertEquals(listOf("P"), rows.profiles)
    }

    @Test
    fun aReaderClosedAfterAProfileSwitchSavesIntoTheProfileItOpenedIn() = runTest {
        val session = newProcess()
        val reader = Reader(session)
        reader.open()
        reader.read(60_000L)

        profiles.active = "Q" // The profile changes while the reader is still open.
        reader.close()
        assertEquals(emptyList(), rows.durations(), "not into profile Q")

        profiles.active = "P"
        session.saveLeft()
        assertEquals(listOf(60_000L), rows.durations(), "into P once P is active")
        assertEquals(listOf("P"), rows.profiles)
    }

    @Test
    fun aMalformedKeptValueIsDroppedWithoutACrash() = runTest {
        preferences.putString(PreferencesKey.OpenReadingSession, "{not json")
        newProcess().saveLeft()
        assertEquals(emptyList(), rows.durations())

        val reader = Reader(newProcess())
        reader.open()
        reader.read(60_000L)
        reader.hide()
        newProcess().saveLeft()
        assertEquals(listOf(60_000L), rows.durations(), "a reader after it keeps its own as usual")
    }

    /** What ReaderViewModel does with its session. */
    private inner class Reader(private val session: OpenReadingSession) {
        private var clock = 0L
        private val timer = ActiveSessionTimer { clock }
        private val sessionSoFar = { model(timer.elapsedMs()) }
        private var id: String? = null

        suspend fun open() {
            timer.setActive(true)
            id = session.open(sessionSoFar)
            session.saveLeft()
        }

        fun read(ms: Long) { clock += ms }

        fun hide() {
            timer.setActive(false)
            session.checkpoint()
        }

        fun show() = timer.setActive(true)

        suspend fun close() {
            session.close(id!!, model(timer.finish() ?: 0L))
        }
    }

    private fun model(durationMs: Long) = ReadingSessionDomainModel(
        id = 0,
        bookUuid = "book",
        bookTitle = "Book",
        bookType = BookType.EBOOK,
        startTime = 1_000L,
        endTime = 1_000L + durationMs,
        durationMs = durationMs,
        pagesRead = 3,
        startProgression = null,
        endProgression = 0.4,
        readingSpeedWpm = 250,
        recapSessionId = "recap",
    )

    /** The rows of the active profile's database. */
    private inner class SavedRows : StatisticsRepository {
        val saved = mutableListOf<ReadingSessionDomainModel>()
        val profiles = mutableListOf<String>()
        var failing = false
        fun durations() = saved.map { it.durationMs }

        override suspend fun saveReadingSession(session: ReadingSessionDomainModel): CompletableResult {
            if (failing) return Err(AppError.DatabaseError(IllegalStateException("refused")))
            saved += session
            profiles += this@OpenReadingSessionTest.profiles.active
            return Ok(Unit)
        }

        override suspend fun getAllSessions(): AppResult<List<ReadingSessionDomainModel>> = Ok(saved)
        override suspend fun getSessionsByBook(bookUuid: String): AppResult<List<ReadingSessionDomainModel>> = unused()
        override suspend fun getMostReadBooks(limit: Int): AppResult<List<BookReadingStatsDomainModel>> = unused()
        override suspend fun getMostReadBooksInDateRange(
            startTime: Long,
            endTime: Long,
            limit: Int,
        ): AppResult<List<BookReadingStatsDomainModel>> = unused()
        override suspend fun getReadingStreak(): AppResult<ReadingStreakDomainModel> = unused()
        override suspend fun clearAllSessions(): CompletableResult = unused()
        override suspend fun getReadingTotals(): AppResult<ReadingStatisticsDomainModel> = unused()

        private fun unused(): Nothing = error("not used here")
    }

    private class Profiles(var active: String) : UserRegistry {
        override fun getActiveProfileId(): String = active
        override fun observeActiveProfile(): Flow<UserProfile?> = unused()
        override fun observeAllProfiles(): Flow<List<UserProfile>> = unused()
        override suspend fun getAllProfiles(): List<UserProfile> = unused()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = unused()
        override suspend fun updateProfile(profile: UserProfile) = unused()
        override suspend fun deleteProfile(profileId: String) = unused()
        override suspend fun getProfile(profileId: String): UserProfile? = unused()
        override suspend fun getActiveProfile(): UserProfile? = unused()
        override suspend fun setActiveProfile(profileId: String) = unused()
        override suspend fun clearActiveProfile() = unused()
        override suspend fun hasProfiles(): Boolean = unused()
        override fun isProfileActive(): Boolean = true

        private fun unused(): Nothing = error("not used here")
    }
}
