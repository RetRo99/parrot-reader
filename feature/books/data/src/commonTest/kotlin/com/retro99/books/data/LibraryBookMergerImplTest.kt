package com.retro99.books.data

import com.retro99.database.api.library.LibraryBookMergeDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.tts.PreparedAudioStorage
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import com.retro99.books.data.source.LibraryImportLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryBookMergerImplTest {

    private val fileStore = InMemoryFileStore()
    private val preferences = InMemoryPreferences()
    private val mergeDatabase = object : LibraryBookMergeDatabase {
        val merges = mutableListOf<Pair<String, String>>()
        val renames = mutableListOf<Pair<String, String>>()
        var failRename = false
        var failMerge = false

        override suspend fun mergeLibraryBook(fromId: String, intoId: String): List<String> {
            if (failMerge) error("disk full")
            merges += fromId to intoId
            return listOf("/library/redundant.epub")
        }

        override suspend fun renameLibraryBook(fromId: String, intoId: String, firstUpsert: SyncOutboxEntry): List<String> {
            if (failRename) error("disk full")
            renames += fromId to intoId
            return emptyList()
        }
    }
    private val preparedAudio = object : PreparedAudioStorage {
        val renames = mutableListOf<Pair<String, String>>()
        var fail = false

        override suspend fun totalBytes() = 0L
        override suspend fun deleteAll() = Unit
        override suspend fun renameBook(fromId: String, intoId: String) {
            if (fail) error("no space left")
            renames += fromId to intoId
        }
    }
    private val classUnderTest = LibraryBookMergerImpl(
        mergeDatabase = mergeDatabase,
        fileStore = fileStore,
        preferences = preferences,
        userRegistry = FixedUserRegistry,
        preparedAudio = lazyOf(preparedAudio),
    )

    @Test
    fun `merge deletes the redundant files and moves continue reading`() = runTest {
        // Given
        fileStore.files["/library/redundant.epub"] = byteArrayOf(1)
        preferences.putString(
            CURRENTLY_READING_KEY,
            """{"serverId":"local","bookUuid":"from","bookType":"ebook","bookTitle":"T"}""",
        )

        // When
        classUnderTest.merge(fromId = "from", intoId = "into")

        // Then
        assertEquals(listOf("from" to "into"), mergeDatabase.merges)
        assertTrue(fileStore.files.isEmpty())
        val stored = preferences.getStringOrNull(CURRENTLY_READING_KEY).orEmpty()
        assertTrue("\"bookUuid\":\"into\"" in stored, stored)
        assertTrue("\"bookTitle\":\"T\"" in stored, stored)
    }

    @Test
    fun `merge moves the book's own settings`() = runTest {
        preferences.putString(PreferencesKey.BookLanguageMode("from"), "sheet")

        classUnderTest.merge(fromId = "from", intoId = "into")

        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("into")))
    }

    @Test
    fun `rename asks the database to rename then moves settings and continue reading`() = runTest {
        // Given
        preferences.putString(PreferencesKey.BookLanguageMode("from"), "sheet")
        preferences.putString(
            CURRENTLY_READING_KEY,
            """{"serverId":"local","bookUuid":"from","bookType":"ebook"}""",
        )

        // When
        classUnderTest.rename(fromId = "from", intoId = "into", firstUpsert = SyncOutboxEntry.new("library_book", "into", "upsert", "{}"))

        // Then
        assertEquals(listOf("from" to "into"), mergeDatabase.renames)
        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("into")))
        assertTrue("\"bookUuid\":\"into\"" in preferences.getStringOrNull(CURRENTLY_READING_KEY).orEmpty())
    }

    @Test
    fun `a failing rename leaves the settings and the prepared audio with the book's real id`() = runTest {
        preferences.putString(PreferencesKey.BookLanguageMode("from"), "sheet")
        mergeDatabase.failRename = true

        assertFails {
            classUnderTest.rename(fromId = "from", intoId = "into", firstUpsert = SyncOutboxEntry.new("library_book", "into", "upsert", "{}"))
        }

        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("from")))
        assertNull(preferences.getStringOrNull(PreferencesKey.BookLanguageMode("into")))
        assertEquals(emptyList(), preparedAudio.renames)
    }

    @Test
    fun `a failing merge keeps both books' own settings and moves no prepared audio`() = runTest {
        preferences.putString(PreferencesKey.BookLanguageMode("from"), "sheet")
        preferences.putString(PreferencesKey.BookLanguageMode("into"), "book")
        mergeDatabase.failMerge = true

        assertFails { classUnderTest.merge(fromId = "from", intoId = "into") }

        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("from")))
        assertEquals("book", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("into")))
        assertEquals(emptyList(), preparedAudio.renames)
    }

    @Test
    fun `settings and audio move only once the database commit has succeeded`() = runTest {
        preferences.putString(PreferencesKey.BookLanguageMode("from"), "sheet")
        var atCommit: Pair<String?, List<Pair<String, String>>>? = null
        val spy = object : LibraryBookMergeDatabase by mergeDatabase {
            override suspend fun renameLibraryBook(fromId: String, intoId: String, firstUpsert: SyncOutboxEntry): List<String> {
                atCommit = preferences.getStringOrNull(PreferencesKey.BookLanguageMode("into")) to preparedAudio.renames.toList()
                return emptyList()
            }
        }
        val merger = LibraryBookMergerImpl(spy, fileStore, preferences, FixedUserRegistry, lazyOf(preparedAudio))

        merger.rename(fromId = "from", intoId = "into", firstUpsert = SyncOutboxEntry.new("library_book", "into", "upsert", "{}"))

        assertEquals(null to emptyList(), atCommit)
        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("into")))
        assertEquals(listOf("from" to "into"), preparedAudio.renames)
    }

    @Test
    fun `a rename moves the prepared read aloud audio to the new id`() = runTest {
        classUnderTest.rename(fromId = "from", intoId = "into", firstUpsert = SyncOutboxEntry.new("library_book", "into", "upsert", "{}"))

        assertEquals(listOf("from" to "into"), preparedAudio.renames)
        assertEquals(listOf("from" to "into"), mergeDatabase.renames)
    }

    @Test
    fun `a merge waits while an import holds the lock`() = runTest {
        // QA-BUG-0556 round 2: the merge path (the sync engine's duplicate answer) takes the importer's lock too.
        val run = launch(start = CoroutineStart.LAZY) { classUnderTest.merge(fromId = "from", intoId = "into") }
        LibraryImportLock.mutex.withLock {
            run.start()
            runCurrent()
            assertTrue(mergeDatabase.merges.isEmpty(), "merged while an import held the lock")
        }
        run.join()

        assertEquals(listOf("from" to "into"), mergeDatabase.merges)
    }

    @Test
    fun `a merge moves the prepared read aloud audio to the surviving id`() = runTest {
        classUnderTest.merge(fromId = "from", intoId = "into")

        assertEquals(listOf("from" to "into"), preparedAudio.renames)
    }

    @Test
    fun `audio that cannot be moved does not stop the rename`() = runTest {
        preparedAudio.fail = true

        classUnderTest.rename(fromId = "from", intoId = "into", firstUpsert = SyncOutboxEntry.new("library_book", "into", "upsert", "{}"))

        assertEquals(listOf("from" to "into"), mergeDatabase.renames)
    }

    @Test
    fun `merge leaves continue reading for another server alone`() = runTest {
        // Given
        val storyteller = """{"serverId":"server-1","bookUuid":"from","bookType":"ebook"}"""
        preferences.putString(CURRENTLY_READING_KEY, storyteller)

        // When
        classUnderTest.merge(fromId = "from", intoId = "into")

        // Then
        assertEquals(storyteller, preferences.getStringOrNull(CURRENTLY_READING_KEY))
    }

    @Test
    fun `merge renames dismissed resume prompts that name the merged book`() = runTest {
        // Given
        preferences.putString(
            DISMISSED_KEY,
            "[\"library:from|storyteller:st|2026-10-01T10:00:00Z\"," +
                "\"storyteller:st|library:from|2026-10-01T11:00:00Z\"," +
                "\"library:other|storyteller:st|2026-10-01T12:00:00Z\"]",
        )

        // When
        classUnderTest.merge(fromId = "from", intoId = "into")

        // Then
        assertEquals(
            "[\"library:into|storyteller:st|2026-10-01T10:00:00Z\"," +
                "\"storyteller:st|library:into|2026-10-01T11:00:00Z\"," +
                "\"library:other|storyteller:st|2026-10-01T12:00:00Z\"]",
            preferences.getStringOrNull(DISMISSED_KEY),
        )
    }

    // Round 4: apply() is asynchronous, and a power loss before it lands loses the record the replay depends on.
    @Test
    fun `the record of a move is written to storage before the database commit`() = runTest {
        classUnderTest.rename(fromId = "from", intoId = "into", firstUpsert = SyncOutboxEntry.new("library_book", "into", "upsert", "{}"))

        assertEquals(listOf(PENDING_KEY.name), preferences.durablePuts)
    }

    // Round 3 item 5 (QA-BUG-0874): the move is written down before the commit, so a restart can finish it.
    @Test
    fun `the move is recorded before the database commit and cleared once the settings moved`() = runTest {
        preferences.putString(PreferencesKey.BookLanguageMode("from"), "sheet")
        var atCommit: String? = null
        val spy = object : LibraryBookMergeDatabase by mergeDatabase {
            override suspend fun renameLibraryBook(fromId: String, intoId: String, firstUpsert: SyncOutboxEntry): List<String> {
                atCommit = preferences.getStringOrNull(PENDING_KEY)
                return emptyList()
            }
        }

        LibraryBookMergerImpl(spy, fileStore, preferences, FixedUserRegistry, lazyOf(preparedAudio))
            .rename(fromId = "from", intoId = "into", firstUpsert = SyncOutboxEntry.new("library_book", "into", "upsert", "{}"))

        assertEquals("from\tinto\t$PROFILE_ID", atCommit)
        assertNull(preferences.getStringOrNull(PENDING_KEY))
    }

    @Test
    fun `a restart after a crash between the commit and the settings move finishes the move`() = runTest {
        preferences.putString(PreferencesKey.BookLanguageMode("from"), "sheet")
        val committed = object : LibraryBookMergeDatabase by mergeDatabase {
            override suspend fun libraryBookExists(libraryBookId: String) = false
        }
        val dying = object : Preferences by preferences {
            override fun putString(key: PreferencesKey, value: String) {
                if (key == PreferencesKey.BookLanguageMode("into")) throw SimulatedCrash()
                preferences.putString(key, value)
            }
        }

        assertFailsWith<SimulatedCrash> {
            LibraryBookMergerImpl(committed, fileStore, dying, FixedUserRegistry, lazyOf(preparedAudio))
                .rename(fromId = "from", intoId = "into", firstUpsert = SyncOutboxEntry.new("library_book", "into", "upsert", "{}"))
        }
        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("from")))
        assertNull(preferences.getStringOrNull(PreferencesKey.BookLanguageMode("into")))

        LibraryBookMergerImpl(committed, fileStore, preferences, FixedUserRegistry, lazyOf(preparedAudio)).resumePendingMoves()

        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("into")))
        assertNull(preferences.getStringOrNull(PreferencesKey.BookLanguageMode("from")))
        assertNull(preferences.getStringOrNull(PENDING_KEY))
        assertEquals(listOf("from" to "into"), preparedAudio.renames)
    }

    @Test
    fun `a restart after a crash right after the settings moved clears the record and changes nothing`() = runTest {
        preferences.putString(PreferencesKey.BookLanguageMode("from"), "sheet")
        val committed = object : LibraryBookMergeDatabase by mergeDatabase {
            override suspend fun libraryBookExists(libraryBookId: String) = false
        }
        val dying = object : Preferences by preferences {
            override fun remove(key: PreferencesKey) {
                if (key == PENDING_KEY) throw SimulatedCrash()
                preferences.remove(key)
            }
        }
        assertFailsWith<SimulatedCrash> {
            LibraryBookMergerImpl(committed, fileStore, dying, FixedUserRegistry, lazyOf(preparedAudio))
                .rename(fromId = "from", intoId = "into", firstUpsert = SyncOutboxEntry.new("library_book", "into", "upsert", "{}"))
        }
        assertEquals("from\tinto\t$PROFILE_ID", preferences.getStringOrNull(PENDING_KEY))

        val restarted = LibraryBookMergerImpl(committed, fileStore, preferences, FixedUserRegistry, lazyOf(preparedAudio))
        restarted.resumePendingMoves()
        restarted.resumePendingMoves()

        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("into")))
        assertNull(preferences.getStringOrNull(PENDING_KEY))
    }

    @Test
    fun `a restart after a crash before the commit leaves the settings with the book and drops the record`() = runTest {
        preferences.putString(PreferencesKey.BookLanguageMode("from"), "sheet")
        preferences.putString(PENDING_KEY, "from\tinto\t$PROFILE_ID")

        classUnderTest.resumePendingMoves()

        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("from")))
        assertNull(preferences.getStringOrNull(PreferencesKey.BookLanguageMode("into")))
        assertNull(preferences.getStringOrNull(PENDING_KEY))
    }

    @Test
    fun `a record of another profile waits for that profile`() = runTest {
        preferences.putString(PreferencesKey.BookLanguageMode("from"), "sheet")
        preferences.putString(PENDING_KEY, "from\tinto\tsomeone-else")
        val committed = object : LibraryBookMergeDatabase by mergeDatabase {
            override suspend fun libraryBookExists(libraryBookId: String) = false
        }

        LibraryBookMergerImpl(committed, fileStore, preferences, FixedUserRegistry, lazyOf(preparedAudio)).resumePendingMoves()

        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("from")))
        assertEquals("from\tinto\tsomeone-else", preferences.getStringOrNull(PENDING_KEY))
    }

    // Round 3 item 6: cancelling the caller while the settings move must not be swallowed.
    @Test
    fun `cancelling while the settings move is rethrown`() = runTest {
        preferences.putString(PreferencesKey.BookLanguageMode("from"), "sheet")
        val cancelling = object : Preferences by preferences {
            override fun putString(key: PreferencesKey, value: String) {
                if (key == PreferencesKey.BookLanguageMode("into")) throw CancellationException("cancelled")
                preferences.putString(key, value)
            }
        }

        assertFailsWith<CancellationException> {
            LibraryBookMergerImpl(mergeDatabase, fileStore, cancelling, FixedUserRegistry, lazyOf(preparedAudio))
                .rename(fromId = "from", intoId = "into", firstUpsert = SyncOutboxEntry.new("library_book", "into", "upsert", "{}"))
        }
    }

    @Test
    fun `cancelling while the prepared audio moves is rethrown`() = runTest {
        val cancelling = object : PreparedAudioStorage by preparedAudio {
            override suspend fun renameBook(fromId: String, intoId: String) = throw CancellationException("cancelled")
        }

        assertFailsWith<CancellationException> {
            LibraryBookMergerImpl(mergeDatabase, fileStore, preferences, FixedUserRegistry, lazyOf(cancelling))
                .merge(fromId = "from", intoId = "into")
        }
    }

    private class SimulatedCrash : Error("process died")

    private object FixedUserRegistry : UserRegistry {
        override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()
        override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?) =
            error("Unused")
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = null
        override fun observeActiveProfile(): Flow<UserProfile?> = emptyFlow()
        override suspend fun getActiveProfile(): UserProfile? = null
        override fun getActiveProfileId(): String = PROFILE_ID
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles() = true
        override fun isProfileActive() = true
    }

    private companion object {
        const val PROFILE_ID = "profile-1"
        val CURRENTLY_READING_KEY = PreferencesKey.UserScoped(PROFILE_ID, "CurrentlyReading")
        val PENDING_KEY = PreferencesKey.PendingBookSettingsMoves
        val DISMISSED_KEY = PreferencesKey.UserScoped(PROFILE_ID, "DismissedLinkedResume")
    }
}
