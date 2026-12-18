package com.retro99.database.implementation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.database.implementation.dao.favorites.FavoritesSqlDelightDao
import com.retro99.database.implementation.dao.library.LibraryBooksDatabaseImpl
import com.retro99.database.implementation.dao.library.LibraryBooksSqlDelightDao
import com.retro99.database.implementation.dao.reader.ReaderSettingsDatabaseImpl
import com.retro99.database.implementation.dao.reader.ReaderSettingsSqlDelightDao
import com.retro99.database.implementation.dao.tts.PrepareActivityDatabaseImpl
import com.retro99.database.implementation.dao.tts.PrepareActivitySqlDelightDao
import com.retro99.database.implementation.dao.tts.TtsAutomaticPreparationDatabaseImpl
import com.retro99.database.implementation.dao.tts.TtsAutomaticPreparationSqlDelightDao
import com.retro99.database.implementation.dao.tts.TtsPreparationJobDatabaseImpl
import com.retro99.database.implementation.dao.tts.TtsPreparationJobSqlDelightDao
import com.retro99.database.implementation.dao.recap.SessionRecapSqlDelightDao
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Adding a profile in Settings makes it active at once, and the Books list asks for the
 * library again while the manager is still opening the new profile's database. That used
 * to throw "No active user profile" and close the app.
 */
class DatabaseManagerProfileSwitchTest {

    private val activeProfileId = MutableStateFlow<String?>("first")
    private val newProfileOpening = CompletableDeferred<Unit>()
    private val finishOpening = CountDownLatch(1)
    private val drivers = mapOf("first" to newDriver(), "second" to newDriver())

    private val driverFactory = object : SqlDriverFactory {
        override fun createDriver(userId: String): SqlDriver {
            if (userId == "second") {
                newProfileOpening.complete(Unit)
                finishOpening.await()
            }
            return drivers.getValue(userId)
        }

        override fun deleteUserDatabase(userId: String): Boolean = true
    }
    private val manager = DatabaseManager(userRegistry = ActiveProfileOnly(activeProfileId), driverFactory = driverFactory)

    @AfterTest
    fun tearDown() {
        finishOpening.countDown()
        runBlocking { manager.close() }
    }

    /** QA-BUG-0556: where a book's id went belongs to one profile's database. */
    @Test
    fun switchingProfilesForgetsWhereRenamedBooksWent() = runBlocking {
        withTimeout(5_000) { while (!manager.isDatabaseAvailable()) delay(10) }
        LibraryBookRedirects.record("old-book", "new-book")

        activeProfileId.value = "second"
        newProfileOpening.await()
        finishOpening.countDown()
        withTimeout(5_000) { while (manager.getCurrentUserId() != "second") delay(10) }

        assertNull(LibraryBookRedirects.target("old-book"))
    }

    @Test
    fun openingAProfileAfterNoneForgetsWhereRenamedBooksWent() = runBlocking {
        withTimeout(5_000) { while (!manager.isDatabaseAvailable()) delay(10) }
        activeProfileId.value = null
        withTimeout(5_000) { while (manager.getCurrentUserId() != null) delay(10) }
        LibraryBookRedirects.record("old-book", "new-book")

        activeProfileId.value = "second"
        newProfileOpening.await()
        finishOpening.countDown()
        withTimeout(5_000) { while (manager.getCurrentUserId() != "second") delay(10) }

        assertNull(LibraryBookRedirects.target("old-book"))
    }

    @Test
    fun theLibraryObservedWhileANewProfileOpensShowsThatProfilesBooks() = runBlocking {
        drivers.getValue("second").execute(
            null,
            "INSERT INTO library_books(library_book_id, title, added_at) VALUES ('second-book', 'B', '2026-10-14')",
            0,
        )
        withTimeout(5_000) { while (!manager.isDatabaseAvailable()) delay(10) }

        activeProfileId.value = "second"
        newProfileOpening.await()
        val library = LibraryBooksDatabaseImpl(LibraryBooksSqlDelightDao(manager)).observeLibraryBooks()
        finishOpening.countDown()

        val books = withTimeout(5_000) { library.first() }
        assertEquals(listOf("second-book"), books.map { it.libraryBookId })
    }

    /** Switching back to a profile closed the app: a query still ran on the closed database. */
    @Test
    fun aQueryOnTheClosedDatabaseDoesNotEndTheLibraryFlow() = runBlocking {
        drivers.getValue("second").execute(
            null,
            "INSERT INTO library_books(library_book_id, title, added_at) VALUES ('second-book', 'B', '2026-10-14')",
            0,
        )
        val library = LibraryBooksDatabaseImpl(LibraryBooksSqlDelightDao(manager)).observeLibraryBooks()
        val emissions = Channel<List<String>>(Channel.UNLIMITED)
        val collecting = launch(Dispatchers.Default) {
            library.collect { books -> emissions.send(books.map { it.libraryBookId }) }
        }
        assertEquals(emptyList(), withTimeout(5_000) { emissions.receive() })

        activeProfileId.value = "second"
        newProfileOpening.await()
        drivers.getValue("first").notifyListeners("library_books")
        finishOpening.countDown()

        assertEquals(listOf("second-book"), withTimeout(5_000) { emissions.receive() })
        collecting.cancel()
    }

    /**
     * Switching profiles closed the app on Parrot_B (1 in 25 and 1 in 38 switches): the
     * read-aloud skips flow kept re-querying the database the switch had closed.
     */
    @Test
    fun theReadAloudSkipsFlowMovesToTheNewProfilesDatabase() = runBlocking {
        drivers.getValue("second").execute(
            null,
            "INSERT INTO tts_auto_prepare_skips(book_id, server_id, chapter_href, checkpoint_at) VALUES ('b', 's', 'c', 1)",
            0,
        )
        withTimeout(5_000) { while (!manager.isDatabaseAvailable()) delay(10) }
        val skips = TtsAutomaticPreparationDatabaseImpl(TtsAutomaticPreparationSqlDelightDao(manager)).observeSkips()
        val emissions = Channel<List<String>>(Channel.UNLIMITED)
        val failure = CompletableDeferred<Throwable?>()
        val collecting = launch(Dispatchers.Default) {
            try {
                skips.collect { rows -> emissions.send(rows.map { it.bookId }) }
            } catch (error: Throwable) {
                failure.complete(error)
                throw error
            }
        }
        assertEquals(emptyList(), withTimeout(5_000) { emissions.receive() })

        activeProfileId.value = "second"
        newProfileOpening.await()
        drivers.getValue("first").notifyListeners("tts_auto_prepare_skips")
        finishOpening.countDown()

        assertEquals(listOf("b"), withTimeout(5_000) { emissions.receive() }, "failure: ${failure.takeIf { it.isCompleted }?.getCompleted()}")
        collecting.cancel()
    }

    /** A fresh install closed on its first start: reader settings were read while the database opened. */
    @Test
    fun readerSettingsReadWhileTheProfilesDatabaseOpensWaitForIt() = runBlocking {
        drivers.getValue("second").execute(
            null,
            "INSERT INTO reader_settings(setting_key, setting_value) VALUES ('fontSize', '20')",
            0,
        )
        withTimeout(5_000) { while (!manager.isDatabaseAvailable()) delay(10) }
        activeProfileId.value = "second"
        newProfileOpening.await()

        val settings = async(Dispatchers.Default) {
            ReaderSettingsDatabaseImpl(ReaderSettingsSqlDelightDao(manager)).getAll()
        }
        delay(100)
        finishOpening.countDown()

        assertEquals(listOf("fontSize"), withTimeout(5_000) { settings.await() }.map { it.key })
    }

    /**
     * Parrot_B closed again after the first fix (cloud transfers flow): a database operation
     * opened the new profile's database, then the manager's own switch for the same profile
     * closed it and opened it again under the flow that had just started on it.
     */
    @Test
    fun aProfileOpenedByAnOperationIsNotClosedAgainByTheSwitchForTheSameProfile() = runBlocking {
        val observedId = MutableStateFlow<String?>("first")
        var idNow: String? = "first"
        val switching = DatabaseManager(
            userRegistry = ActiveProfileOnly(observedId) { idNow },
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver = newDriver()
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        withTimeout(5_000) { while (!switching.isDatabaseAvailable()) delay(10) }
        val gate = CompletableDeferred<Unit>()
        val holding = async(Dispatchers.Default) { runCatching { switching.withProfile("first") { gate.await() } } }
        delay(100)
        idNow = "second"
        val opened = async(Dispatchers.Default) { switching.withProfile("second") { switching.getDatabase() } }
        delay(100)
        observedId.value = "second"
        delay(100)
        gate.complete(Unit)
        holding.await()
        val database = withTimeout(5_000) { opened.await() }
        delay(200)

        assertSame(database, switching.getDatabase())
        switching.close()
    }

    /**
     * QA-BUG-0625: a sync pass holds the profile session (the manager's lock) and cancels a file
     * download with cancelAndJoin. The download job runs outside the session, and its reads and
     * writes take no lock, so even a clean-up that writes the database after the cancel ends.
     */
    @Test
    fun aCancelledJobWhoseCleanUpWritesTheDatabaseEndsWhileTheSessionIsHeld() = runBlocking {
        withTimeout(5_000) { while (!manager.isDatabaseAvailable()) delay(10) }
        val running = CompletableDeferred<Unit>()
        var cleanedUp = false
        val job = launch(Dispatchers.Default) {
            try {
                running.complete(Unit)
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    manager.write { cleanedUp = true }
                    manager.read { }
                }
            }
        }
        running.await()
        withTimeout(5_000) {
            manager.withProfile("first") { job.cancelAndJoin() }
        }
        assertTrue(cleanedUp)
    }

    /** With no profile at all, a query still fails as before (callers show an empty state). */
    @Test
    fun withNoActiveProfileTheLibraryFlowFails() = runBlocking {
        // Wait for each step the manager takes (open the first profile, then close it) instead of
        // timing the flow: both run on Dispatchers.Default and are slow on a loaded machine.
        withTimeout(60_000) { while (!manager.isDatabaseAvailable()) delay(10) }
        activeProfileId.value = null
        withTimeout(60_000) { while (manager.isDatabaseAvailable()) delay(10) }
        val library = LibraryBooksDatabaseImpl(LibraryBooksSqlDelightDao(manager)).observeLibraryBooks()

        val failure = assertFailsWith<IllegalStateException> { withTimeout(60_000) { library.first() } }
        assertEquals("No active user profile. Cannot access database.", failure.message)
    }

    /** Recap startup recovery read the capturing sessions while a switched-to profile opened. */
    @Test
    fun recapCapturingSessionsReadDuringASwitchWaitForTheNewDatabase() = runBlocking {
        drivers.getValue("second").execute(
            null,
            "INSERT INTO session_recap(session_id, server_id, book_uuid, status, created_at, updated_at) VALUES ('s2', 'srv', 'b', 'CAPTURING', 1, 1)",
            0,
        )
        val read = readDuringSwitch { SessionRecapSqlDelightDao(manager).getCapturing() }

        assertEquals(listOf("s2"), read.map { it.sessionId })
    }

    /** The read-aloud queue runner reads the queue; during a switch that threw. */
    @Test
    fun readAloudQueueReadDuringASwitchWaitsForTheNewDatabase() = runBlocking {
        drivers.getValue("second").execute(
            null,
            "INSERT INTO tts_preparation_jobs(job_id, book_id, chapter_href, rate_hundredths, pitch_hundredths, voice_kind, origin, sequence, status, extraction_version, created_at, updated_at) " +
                "VALUES ('j2', 'b', 'c', 100, 100, 'device', 'manual', 1, 'queued', 1, 1, 1)",
            0,
        )
        val read = readDuringSwitch { TtsPreparationJobDatabaseImpl(TtsPreparationJobSqlDelightDao(manager)).queue() }

        assertEquals(listOf("j2"), read.map { it.jobId })
    }

    /** The read-aloud prepare activity (TTS backup, chapter queue) is read once; during a switch that threw. */
    @Test
    fun prepareActivityReadDuringASwitchWaitsForTheNewDatabase() = runBlocking {
        drivers.getValue("second").execute(
            null,
            "INSERT INTO prepare_activity(device_id, book_id, server_id, chapter_href, last_active_at) VALUES ('d', 'b2', 's', 'c', 1)",
            0,
        )
        val dao = PrepareActivityDatabaseImpl(PrepareActivitySqlDelightDao(manager))
        val all = readDuringSwitch { dao.getAll() }

        assertEquals(listOf("b2"), all.map { it.bookId })
        assertEquals("b2", dao.get("d", "b2", "s")?.bookId)
    }

    /**
     * Web, every fresh start: the splash counted the library's device books before the
     * first profile's database had opened (check_auth_state, read_persisted_state).
     */
    @Test
    fun libraryCountReadBeforeTheFirstOpenFinishesWaitsForIt() = runBlocking {
        drivers.getValue("second").execute(
            null,
            "INSERT INTO library_books(library_book_id, title, added_at) VALUES ('second-book', 'B', '2026-10-14')",
            0,
        )
        drivers.getValue("second").execute(
            null,
            "INSERT INTO device_files(library_book_id, media_type, file_path, file_size, added_at) VALUES ('second-book', 'epub', 'p', 1, '2026-10-14')",
            0,
        )
        val starting = DatabaseManager(ActiveProfileOnly(MutableStateFlow("second")), driverFactory)
        try {
            newProfileOpening.await()
            val count = async(Dispatchers.Default) {
                LibraryBooksDatabaseImpl(LibraryBooksSqlDelightDao(starting)).countLibraryBooksWithDeviceFiles()
            }
            delay(100)
            finishOpening.countDown()

            assertEquals(1, withTimeout(5_000) { count.await() })
        } finally {
            finishOpening.countDown()
            starting.close()
        }
    }

    /** With no profile at all, a one-time read still fails at once. */
    @Test
    fun withNoActiveProfileAOneTimeReadFailsAtOnce() = runBlocking {
        activeProfileId.value = null
        withTimeout(5_000) { while (manager.isDatabaseAvailable()) delay(10) }

        val failure = assertFailsWith<IllegalStateException> {
            withTimeout(5_000) { SessionRecapSqlDelightDao(manager).getCapturing() }
        }
        assertEquals("No active user profile. Cannot access database.", failure.message)
    }

    /** Every fresh start logged "No active user profile": recap retention ran before the first database opened. */
    @Test
    fun recapRetentionAtAppStartWaitsForTheFirstDatabase() = runBlocking {
        drivers.getValue("second").execute(
            null,
            "INSERT INTO session_recap(session_id, server_id, book_uuid, status, created_at, updated_at) VALUES ('old', 'srv', 'b', 'SUCCEEDED', 1, 1)",
            0,
        )
        val starting = DatabaseManager(ActiveProfileOnly(MutableStateFlow("second")), driverFactory)
        try {
            newProfileOpening.await()
            val retention = async(Dispatchers.Default) {
                SessionRecapSqlDelightDao(starting).applyRetention(excerptCutoff = 10, rowCutoff = 10, now = 20)
            }
            delay(100)
            finishOpening.countDown()

            assertEquals(1L, withTimeout(5_000) { retention.await() })
        } finally {
            finishOpening.countDown()
            starting.close()
        }
    }

    /** A write asked while the switched-to profile's database opens waits for it, instead of throwing. */
    @Test
    fun aWriteAskedDuringASwitchWaitsForTheNewProfilesDatabase() = runBlocking {
        readDuringSwitch { FavoritesSqlDelightDao(manager).insertFavorite("b") }

        assertTrue(withTimeout(5_000) { FavoritesSqlDelightDao(manager).isFavorite("b") })
    }

    /** A write already running when a switch starts finishes on its own profile's database; the switch waits. */
    @Test
    fun aWriteRunningWhenASwitchStartsFinishesOnItsOwnProfile() = runBlocking {
        withTimeout(5_000) { while (!manager.isDatabaseAvailable()) delay(10) }
        val writing = CompletableDeferred<Unit>()
        val finishWrite = CompletableDeferred<Unit>()
        val write = async(Dispatchers.Default) {
            manager.write {
                writing.complete(Unit)
                finishWrite.await()
                manager.getDatabase().favoriteQueries.insertFavorite("b", "1")
                manager.getDatabase().favoriteQueries.isFavorite("b").executeAsOne()
            }
        }
        writing.await()
        activeProfileId.value = "second"
        delay(100)

        assertFalse(newProfileOpening.isCompleted, "the switch must wait for the running write")
        finishWrite.complete(Unit)
        assertEquals(1L, withTimeout(5_000) { write.await() })
        withTimeout(5_000) { newProfileOpening.await() }
        finishOpening.countDown()
        assertFalse(withTimeout(5_000) { FavoritesSqlDelightDao(manager).isFavorite("b") })
    }

    @Test
    fun aBookDeleteAlreadyRunningDoesNotLeaveItsMarkerInTheNextProfile() = runBlocking {
        val bookId = "qa-1147-book"
        drivers.getValue("first").execute(
            null,
            "INSERT INTO library_books(library_book_id, title, added_at) VALUES (?, 'A', '2026-11-20')",
            1,
        ) { bindString(0, bookId) }
        withTimeout(5_000) { while (!manager.isDatabaseAvailable()) delay(10) }
        val deleting = CompletableDeferred<Unit>()
        val finishDelete = CompletableDeferred<Unit>()
        val observingOldDatabase = CompletableDeferred<Unit>()
        val switchStarted = CompletableDeferred<Unit>()
        val books = LibraryBooksSqlDelightDao(manager)
        val observing = launch {
            manager.observe {
                flow<Unit> {
                    observingOldDatabase.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        switchStarted.complete(Unit)
                    }
                }
            }.collect {}
        }
        val delete = async(Dispatchers.Default) {
            manager.write {
                deleting.complete(Unit)
                finishDelete.await()
                books.deleteBookFromDevice(bookId)
                LibraryBookRedirects.wasDeleted(bookId)
            }
        }
        try {
            withTimeout(5_000) {
                deleting.await()
                observingOldDatabase.await()
            }
            activeProfileId.value = "second"
            withTimeout(5_000) { switchStarted.await() }
            assertFalse(newProfileOpening.isCompleted, "the old deletion holds its database open")
            finishDelete.complete(Unit)

            assertTrue(withTimeout(5_000) { delete.await() }, "the old database publishes its committed deletion")
            withTimeout(5_000) { newProfileOpening.await() }
            assertFalse(LibraryBookRedirects.wasDeleted(bookId), "the switch clears the marker before the next database opens")
        } finally {
            finishDelete.complete(Unit)
            finishOpening.countDown()
            observing.cancelAndJoin()
        }
    }

    /** A read inside a write uses the write's database; waiting for the next profile would deadlock with the switch. */
    @Test
    fun aReadInsideARunningWriteUsesTheWritesDatabase() = runBlocking {
        withTimeout(5_000) { while (!manager.isDatabaseAvailable()) delay(10) }
        val writing = CompletableDeferred<Unit>()
        val finishWrite = CompletableDeferred<Unit>()
        val write = async(Dispatchers.Default) {
            manager.write {
                manager.getDatabase().favoriteQueries.insertFavorite("b", "1")
                writing.complete(Unit)
                finishWrite.await()
                FavoritesSqlDelightDao(manager).isFavorite("b")
            }
        }
        writing.await()
        activeProfileId.value = "second"
        delay(100)
        finishWrite.complete(Unit)

        assertTrue(withTimeout(5_000) { write.await() })
    }

    /**
     * QA-BUG-0101: after Add profile the Books list subscribed to favorites while the new
     * profile's database was still opening, and the app closed on "No active user profile".
     */
    @Test
    fun favoritesObservedWhileANewProfileOpensWaitForItsDatabase() = runBlocking {
        drivers.getValue("second").execute(null, "INSERT INTO favorites(book_uuid, added_at) VALUES ('fav', '1')", 0)
        withTimeout(5_000) { while (!manager.isDatabaseAvailable()) delay(10) }

        activeProfileId.value = "second"
        newProfileOpening.await()
        val favorites = FavoritesSqlDelightDao(manager).observeAllFavorites()
        finishOpening.countDown()

        assertEquals(listOf("fav"), withTimeout(5_000) { favorites.first() })
    }

    /** A write asked for at start for one profile never lands in another profile whose database opened first. */
    @Test
    fun aStartupWriteFailsWhenAnotherProfilesDatabaseOpensFirst() = runBlocking {
        val observedId = MutableStateFlow<String?>(null)
        var idNow: String? = "first"
        val starting = DatabaseManager(ActiveProfileOnly(observedId) { idNow }, driverFactory)
        try {
            val write = async(Dispatchers.Default) { runCatching { FavoritesSqlDelightDao(starting).insertFavorite("b") } }
            delay(100)
            idNow = "second"
            observedId.value = "second"
            newProfileOpening.await()
            finishOpening.countDown()

            assertIs<IllegalStateException>(withTimeout(5_000) { write.await() }.exceptionOrNull())
            assertFalse(withTimeout(5_000) { FavoritesSqlDelightDao(starting).isFavorite("b") })
        } finally {
            finishOpening.countDown()
            starting.close()
        }
    }

    /** With no profile at all, a write still fails at once. */
    @Test
    fun withNoActiveProfileAWriteFailsAtOnce() = runBlocking {
        activeProfileId.value = null
        withTimeout(5_000) { while (manager.isDatabaseAvailable()) delay(10) }

        val failure = assertFailsWith<IllegalStateException> {
            withTimeout(5_000) { FavoritesSqlDelightDao(manager).insertFavorite("b") }
        }
        assertEquals("No active user profile. Cannot access database.", failure.message)
    }

    /** Review 4.2: a profile whose database cannot open (storage full) showed empty screens with no error, for good. */
    @Test
    fun aProfileWhoseDatabaseCannotOpenFailsItsQueriesInsteadOfWaiting() = runBlocking {
        val openFailure = IllegalStateException("disk full")
        val broken = DatabaseManager(
            userRegistry = ActiveProfileOnly(MutableStateFlow("broken")),
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver = throw openFailure
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        val library = LibraryBooksDatabaseImpl(LibraryBooksSqlDelightDao(broken)).observeLibraryBooks()

        // A timeout is an IllegalStateException too: the cause tells the two apart.
        assertTrue(openFailure in causes(assertFailsWith<IllegalStateException> { withTimeout(5_000) { library.first() } }))
        assertTrue(openFailure in causes(assertFailsWith<IllegalStateException> {
            withTimeout(5_000) { SessionRecapSqlDelightDao(broken).getCapturing() }
        }))
        assertTrue(openFailure in causes(assertFailsWith<IllegalStateException> {
            withTimeout(5_000) { FavoritesSqlDelightDao(broken).insertFavorite("b") }
        }))
        broken.close()
    }

    /** Review 4.2: the failure ended the profile collector (on Android it crashed the app), so no later switch opened anything. */
    @Test
    fun afterAProfileFailsToOpenTheNextSwitchesStillOpenTheirDatabases() = runBlocking {
        val active = MutableStateFlow<String?>("broken")
        var failing = true
        val manager = DatabaseManager(
            userRegistry = ActiveProfileOnly(active),
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver =
                    if (userId == "broken" && failing) error("disk full") else newDriver()
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        val favorites = FavoritesSqlDelightDao(manager)
        val failure = assertFailsWith<IllegalStateException> { withTimeout(5_000) { favorites.getAllFavorites() } }
        assertTrue(causes(failure).any { it.message == "disk full" })

        active.value = "working"
        assertEquals(emptyList<String>(), withTimeout(5_000) { favorites.getAllFavorites() })
        failing = false
        active.value = "broken"
        assertEquals(emptyList<String>(), withTimeout(5_000) { favorites.getAllFavorites() })
        manager.close()
    }

    // Coroutines' stack-trace recovery (on in tests) wraps a rethrown exception in a copy of itself.
    private fun causes(failure: Throwable) = generateSequence(failure) { it.cause }.toList()

    /** Switches to "second", starts [read] while its database is still opening, then lets it open. */
    private suspend fun <T> readDuringSwitch(read: suspend () -> T): T = coroutineScope {
        withTimeout(5_000) { while (!manager.isDatabaseAvailable()) delay(10) }
        activeProfileId.value = "second"
        newProfileOpening.await()
        val result = async(Dispatchers.Default) { read() }
        delay(100)
        finishOpening.countDown()
        withTimeout(5_000) { result.await() }
    }

    /**
     * Release 1.0.0 reported "No active user profile. Cannot access database." from getDatabase() with a
     * profile active: a write is woken the moment the database is published and its body asks
     * the manager for it again (`database.xQueries` in the DAOs), before the manager had stored it.
     * An unconfined collector is woken on the publishing thread, which is that moment.
     */
    @Test
    fun theDatabaseIsStoredBeforeItIsPublishedToWaiters() = runBlocking {
        withTimeout(5_000) { while (!manager.isDatabaseAvailable()) delay(10) }
        activeProfileId.value = "second"
        newProfileOpening.await()
        val asked = CompletableDeferred<Result<AppDatabase>>()
        val collecting = launch(Dispatchers.Unconfined) {
            manager.observe<Unit> {
                asked.complete(runCatching { manager.getDatabase() })
                emptyFlow()
            }.collect {}
        }

        finishOpening.countDown()

        val result = withTimeout(5_000) { asked.await() }
        collecting.cancel()
        assertTrue(result.isSuccess, "getDatabase() failed when the database was published: ${result.exceptionOrNull()}")
    }

    private fun newDriver() = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AppDatabase.Schema.create(it) }

    private class ActiveProfileOnly(
        private val activeId: MutableStateFlow<String?>,
        private val activeIdNow: () -> String? = { activeId.value },
    ) : UserRegistry {
        override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()
        override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = error("Not used")
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = null
        override fun observeActiveProfile(): Flow<UserProfile?> = activeId.map { id ->
            id?.let { UserProfile(id = it, name = it, avatarId = null, createdAt = 0L, lastActiveAt = null) }
        }
        override suspend fun getActiveProfile(): UserProfile? = null
        override fun getActiveProfileId(): String? = activeIdNow()
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles(): Boolean = true
        override fun isProfileActive(): Boolean = activeId.value != null
    }
}
