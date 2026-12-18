package com.retro99.user.implementation

import com.retro99.user.api.ProfileDatabaseDeleter
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** QA-BUG-0053 leftover: a failed write must not leave unsaved profile data in memory. */
class UserRegistryFailedWriteTest {
    @Test
    fun failedRenameKeepsTheSavedName() = runTest {
        val preferences = InMemoryPreferences()
        val registry = UserRegistryImpl(preferences, ProfileWorkRegistryImpl(), lazyOf(ProfileDatabaseDeleter {}))
        val profile = registry.createProfile("a", "Saved", null)

        preferences.failWritesTo = PreferencesKey.UserProfiles.name
        assertFailsWith<IllegalStateException> { registry.updateProfile(profile.copy(name = "Unsaved")) }

        assertEquals("Saved", registry.getProfile("a")?.name)
        assertEquals(listOf("Saved"), registry.observeAllProfiles().first().map { it.name })
    }

    @Test
    fun failedCreateAddsNoProfile() = runTest {
        val preferences = InMemoryPreferences().apply { failWritesTo = PreferencesKey.UserProfiles.name }
        val registry = UserRegistryImpl(preferences, ProfileWorkRegistryImpl(), lazyOf(ProfileDatabaseDeleter {}))

        assertFailsWith<IllegalStateException> { registry.createProfile("a", "New", null) }

        assertEquals(emptyList(), registry.getAllProfiles())
    }
}
