package com.retro99.parrot

import com.retro99.books.data.LibraryBookMergerImpl
import com.retro99.books.data.transfer.BookFileTransferFileStore
import com.retro99.database.api.library.LibraryBookMergeDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.tts.PreparedAudioStorage
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** QA-BUG-0874: the app start finishes a settings move a dead process left behind. */
class BookSettingsMoveStartupTest {
    private val preferences = InMemoryPreferences()
    private val database = object : LibraryBookMergeDatabase {
        override suspend fun mergeLibraryBook(fromId: String, intoId: String): List<String> = emptyList()
        override suspend fun renameLibraryBook(fromId: String, intoId: String, firstUpsert: SyncOutboxEntry): List<String> = emptyList()
        override suspend fun libraryBookExists(libraryBookId: String) = false // the rename committed
    }
    private object NoFiles : BookFileTransferFileStore {
        override fun stagingPath(transferId: String) = error("Unused")
        override fun libraryFilePath(libraryBookId: String, mediaType: String, extension: String) = error("Unused")
        override suspend fun exists(path: String) = error("Unused")
        override suspend fun size(path: String) = error("Unused")
        override suspend fun truncate(path: String) = error("Unused")
        override suspend fun write(path: String, offset: Long, bytes: ByteArray) = error("Unused")
        override suspend fun moveToImportedStore(stagingPath: String, destinationPath: String) = error("Unused")
        override fun coverPath(libraryBookId: String) = error("Unused")
        override suspend fun writeCover(libraryBookId: String, bytes: ByteArray) = error("Unused")
        override suspend fun delete(path: String) = error("Unused")
    }
    private val audio = object : PreparedAudioStorage {
        override suspend fun totalBytes() = 0L
        override suspend fun deleteAll() = Unit
        override suspend fun renameBook(fromId: String, intoId: String) = Unit
    }
    private val registry = object : UserRegistry {
        override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()
        override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?) = error("Unused")
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = null
        override fun observeActiveProfile(): Flow<UserProfile?> = flowOf(UserProfile(PROFILE, "Rok", createdAt = 0))
        override suspend fun getActiveProfile(): UserProfile? = null
        override fun getActiveProfileId(): String = PROFILE
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles() = true
        override fun isProfileActive() = true
    }

    @Test
    fun `initialize finishes the settings move a dead process left behind`() = runBlocking {
        preferences.putString(PreferencesKey.PendingBookSettingsMoves, "from\tinto\t$PROFILE")
        preferences.putString(PreferencesKey.BookLanguageMode("from"), "sheet")
        val merger = LibraryBookMergerImpl(database, NoFiles, preferences, registry, lazyOf(audio))

        BookSettingsMoveStartup(merger, registry).initialize()

        withTimeout(10_000) { while (preferences.getStringOrNull(PreferencesKey.PendingBookSettingsMoves) != null) delay(20) }
        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("into")))
        assertNull(preferences.getStringOrNull(PreferencesKey.BookLanguageMode("from")))
    }

    private companion object { const val PROFILE = "profile-1" }
}
