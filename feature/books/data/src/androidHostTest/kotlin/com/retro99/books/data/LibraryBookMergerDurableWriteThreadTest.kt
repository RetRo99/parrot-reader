package com.retro99.books.data

import com.retro99.database.api.library.LibraryBookMergeDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.tts.PreparedAudioStorage
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Round 5 item 4: the durable write (Keystore crypto and a disk commit on Android) must not run on the caller's thread. */
class LibraryBookMergerDurableWriteThreadTest {
    private val writeThreads = mutableListOf<String>()
    private val preferences = object : Preferences by InMemoryPreferences() {
        override fun putStringDurably(key: PreferencesKey, value: String) { writeThreads += Thread.currentThread().name }
    }
    private val database = object : LibraryBookMergeDatabase {
        override suspend fun mergeLibraryBook(fromId: String, intoId: String) = emptyList<String>()
        override suspend fun renameLibraryBook(fromId: String, intoId: String, firstUpsert: SyncOutboxEntry) = emptyList<String>()
    }
    private val merger = LibraryBookMergerImpl(
        mergeDatabase = database,
        fileStore = InMemoryFileStore(),
        preferences = preferences,
        userRegistry = object : UserRegistry {
            override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()
            override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
            override suspend fun createProfile(id: String?, name: String, avatarId: Int?) = error("Unused")
            override suspend fun updateProfile(profile: UserProfile) = Unit
            override suspend fun deleteProfile(profileId: String) = Unit
            override suspend fun getProfile(profileId: String): UserProfile? = null
            override fun observeActiveProfile(): Flow<UserProfile?> = emptyFlow()
            override suspend fun getActiveProfile(): UserProfile? = null
            override fun getActiveProfileId(): String = "profile-1"
            override suspend fun setActiveProfile(profileId: String) = Unit
            override suspend fun clearActiveProfile() = Unit
            override suspend fun hasProfiles() = true
            override fun isProfileActive() = true
        },
        preparedAudio = lazyOf(object : PreparedAudioStorage {
            override suspend fun totalBytes() = 0L
            override suspend fun deleteAll() = Unit
        }),
    )

    @Test fun `a rename and a merge write the move record off the caller's thread`() {
        val executor = Executors.newSingleThreadExecutor { task -> Thread(task, "caller-thread") }
        try {
            runBlocking {
                withContext(executor.asCoroutineDispatcher()) {
                    merger.rename("a", "b", SyncOutboxEntry.new("library_book", "b", "upsert", "{}"))
                    merger.merge("c", "d")
                }
            }
        } finally {
            executor.shutdown()
        }
        assertEquals(2, writeThreads.size)
        writeThreads.forEach { assertFalse(it.startsWith("caller-thread"), it) } // debug mode appends " @coroutine#n" to the name
    }
}
