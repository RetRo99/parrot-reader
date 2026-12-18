package com.retro99.user.implementation

import com.retro99.user.api.ProfileDatabaseDeleter
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.putObject
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.user.api.UserProfile
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.yield
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserRegistryDeleteProfileTest {
    @Test fun deleting_profile_removes_catalogue_sources_accounts_and_status_only_for_that_profile() = runTest {
        val preferences = InMemoryPreferences()
        val registry = UserRegistryImpl(preferences, ProfileWorkRegistryImpl(), lazyOf(ProfileDatabaseDeleter {}))
        registry.createProfile("a", "A", null)
        registry.createProfile("b", "B", null)
        registry.setActiveProfile("b")
        val keys = listOf(PreferencesKey.CatalogueSources, PreferencesKey.OpdsCredentials, PreferencesKey.CatalogueAccessStatus)
        keys.forEach { key ->
            preferences.putString(PreferencesKey.UserScoped("a", key.name), "private-a")
            preferences.putString(PreferencesKey.UserScoped("b", key.name), "private-b")
        }
        registry.deleteProfile("a")
        keys.forEach { key ->
            assertNull(preferences.getStringOrNull(PreferencesKey.UserScoped("a", key.name)))
            assertEquals("private-b", preferences.getStringOrNull(PreferencesKey.UserScoped("b", key.name)))
        }
    }

    @Test fun deleting_a_profile_removes_its_speech_server_and_key_and_leaves_the_others() = runTest {
        val preferences = InMemoryPreferences()
        val registry = UserRegistryImpl(preferences, ProfileWorkRegistryImpl(), lazyOf(ProfileDatabaseDeleter {}))
        registry.createProfile("a", "A", null)
        registry.createProfile("b", "B", null)
        registry.setActiveProfile("b")
        val record = PreferencesKey.SpeechEndpoint.name
        preferences.putString(PreferencesKey.UserScoped("a", record), """{"baseUrl":"https://tts.example.com/v1","key":"sk-secret-a"}""")
        preferences.putString(PreferencesKey.UserScoped("b", record), """{"baseUrl":"https://tts.example.com/v1","key":"sk-secret-b"}""")
        registry.deleteProfile("a")
        assertNull(preferences.getStringOrNull(PreferencesKey.UserScoped("a", record)), "the deleted profile's speech key must not stay in the secret store")
        assertTrue("sk-secret-b" in preferences.getStringOrNull(PreferencesKey.UserScoped("b", record)).orEmpty())
    }

    @Test fun deleting_a_profile_removes_its_ask_service_and_key_and_leaves_the_others() = runTest {
        val preferences = InMemoryPreferences()
        val registry = UserRegistryImpl(preferences, ProfileWorkRegistryImpl(), lazyOf(ProfileDatabaseDeleter {}))
        registry.createProfile("a", "A", null)
        registry.createProfile("b", "B", null)
        registry.setActiveProfile("b")
        val record = PreferencesKey.AskService.name
        preferences.putString(PreferencesKey.UserScoped("a", record), """{"baseUrl":"https://api.example.com/v1","key":"sk-secret-a"}""")
        preferences.putString(PreferencesKey.UserScoped("b", record), """{"baseUrl":"https://api.example.com/v1","key":"sk-secret-b"}""")
        registry.deleteProfile("a")
        assertNull(preferences.getStringOrNull(PreferencesKey.UserScoped("a", record)), "the deleted profile's key must not stay in the secret store")
        assertTrue("sk-secret-b" in preferences.getStringOrNull(PreferencesKey.UserScoped("b", record)).orEmpty())
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun deletingActiveProfileActivatesMostRecentlyUsedRemainingProfileFirst() = runTest {
        val toDelete = UserProfile(id = "delete-target", name = "Disposable", createdAt = 1L, lastActiveAt = 300L)
        val fallback = UserProfile(id = "fallback-target", name = "Remaining", createdAt = 2L, lastActiveAt = 200L)
        val other = UserProfile(id = "older-target", name = "Other", createdAt = 3L, lastActiveAt = 100L, chosenByUser = true)
        val preferences = InMemoryPreferences().apply {
            putObject(PreferencesKey.UserProfiles, listOf(toDelete, fallback, other))
            putString(PreferencesKey.ActiveProfileId, toDelete.id)
        }
        val registry = UserRegistryImpl(preferences, ProfileWorkRegistryImpl(), lazyOf(ProfileDatabaseDeleter {}))
        val observedActiveProfileIds = mutableListOf<String?>()
        val observer = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            registry.observeActiveProfile().collect { profile ->
                observedActiveProfileIds += profile?.id
            }
        }

        registry.deleteProfile(toDelete.id)

        assertEquals(fallback.id, registry.getActiveProfileId())
        assertEquals(fallback.id, preferences.getStringOrNull(PreferencesKey.ActiveProfileId))
        assertEquals(fallback.id, registry.getActiveProfile()?.id)
        assertTrue((registry.getActiveProfile()?.lastActiveAt ?: 0L) > (fallback.lastActiveAt ?: 0L))
        assertNull(registry.getProfile(toDelete.id))
        assertEquals(other, registry.getProfile(other.id))
        assertFalse(null in observedActiveProfileIds)
        assertEquals(fallback.id, observedActiveProfileIds.last())
        observer.cancel()
    }

    @Test
    fun deletingInactiveProfileKeepsCurrentActiveProfile() = runTest {
        val active = UserProfile(id = "active-target", name = "Active", createdAt = 1L, lastActiveAt = 200L, chosenByUser = true)
        val toDelete = UserProfile(id = "delete-target", name = "Disposable", createdAt = 2L, lastActiveAt = 100L)
        val preferences = InMemoryPreferences().apply {
            putObject(PreferencesKey.UserProfiles, listOf(active, toDelete))
            putString(PreferencesKey.ActiveProfileId, active.id)
        }
        val deletedDatabases = mutableListOf<String>()
        lateinit var registry: UserRegistryImpl
        registry = UserRegistryImpl(
            preferences,
            ProfileWorkRegistryImpl(),
            lazyOf(ProfileDatabaseDeleter { id -> deletedDatabases += id; assertNull(registry.getProfile(id)) }),
        )

        registry.deleteProfile(toDelete.id)

        assertEquals(active.id, registry.getActiveProfileId())
        assertEquals(active, registry.getActiveProfile())
        assertNull(registry.getProfile(toDelete.id))
        // The database goes only after the registry removed the profile, and only that profile's.
        assertEquals(listOf(toDelete.id), deletedDatabases)
    }

    @Test
    fun deletingTheOnlyActiveProfileIsRejectedWithoutClearingItsActiveContext() = runTest {
        val active = UserProfile(id = "only-target", name = "Active", createdAt = 1L)
        val preferences = InMemoryPreferences().apply {
            putObject(PreferencesKey.UserProfiles, listOf(active))
            putString(PreferencesKey.ActiveProfileId, active.id)
        }
        val deletedDatabases = mutableListOf<String>()
        val registry = UserRegistryImpl(preferences, ProfileWorkRegistryImpl(), lazyOf(ProfileDatabaseDeleter { id -> deletedDatabases += id }))

        registry.deleteProfile(active.id)
        registry.deleteProfile("not-registered")

        assertEquals(active.id, registry.getActiveProfileId())
        assertEquals(active.id, registry.getProfile(active.id)?.id)
        assertEquals(emptyList(), deletedDatabases)
    }

    @Test
    fun aCancelAfterTheRegistryRemovalStillDeletesTheDatabase() = runTest {
        val preferences = InMemoryPreferences()
        val deleted = mutableListOf<String>()
        lateinit var caller: kotlinx.coroutines.Job
        // The lazy runs just before the delete: cancel the caller there, between removal and delete.
        val deleter = lazy {
            caller.cancel()
            ProfileDatabaseDeleter { id -> yield(); deleted += id }
        }
        val registry = UserRegistryImpl(preferences, ProfileWorkRegistryImpl(), deleter)
        registry.createProfile("a", "A", null)
        registry.createProfile("b", "B", null)
        registry.setActiveProfile("b")

        caller = launch { registry.deleteProfile("a") }
        caller.join()

        assertEquals(listOf("a"), deleted)
        assertNull(registry.getProfile("a"))
    }
}

class UserRegistryChosenByUserTest {
    @Test fun only_a_changed_name_or_avatar_marks_the_profile_as_chosen_by_the_user() = runTest {
        val registry = UserRegistryImpl(InMemoryPreferences(), ProfileWorkRegistryImpl(), lazyOf(ProfileDatabaseDeleter {}))
        val made = registry.createProfile("a", "Default", null)
        assertFalse(registry.getProfile("a")!!.chosenByUser)
        registry.updateProfile(made.copy(lastActiveAt = 5L))
        assertFalse(registry.getProfile("a")!!.chosenByUser, "a timestamp is no choice")
        registry.updateProfile(made.copy(name = "Rok"))
        assertTrue(registry.getProfile("a")!!.chosenByUser)
    }

    @Test fun a_profile_created_with_a_typed_name_counts_as_chosen_at_once_and_the_default_does_not() = runTest {
        val registry = UserRegistryImpl(InMemoryPreferences(), ProfileWorkRegistryImpl(), lazyOf(ProfileDatabaseDeleter {}))
        assertTrue(registry.createProfile("a", "Rok", null).chosenByUser)
        assertTrue(registry.getProfile("a")!!.chosenByUser)
        assertFalse(registry.createProfile("b", "Default", null).chosenByUser)
    }

    @Test fun a_profile_saved_before_the_flag_existed_counts_as_chosen_when_its_name_is_not_the_default() = runTest {
        val preferences = InMemoryPreferences()
        preferences.putObject(
            PreferencesKey.UserProfiles,
            listOf(UserProfile("a", "Rok", null, 0L), UserProfile("b", "Default", null, 0L), UserProfile("c", "Maria", 3, 0L)),
        )
        val registry = UserRegistryImpl(preferences, ProfileWorkRegistryImpl(), lazyOf(ProfileDatabaseDeleter {}))
        assertTrue(registry.getProfile("a")!!.chosenByUser)
        assertFalse(registry.getProfile("b")!!.chosenByUser)
        assertTrue(registry.getProfile("c")!!.chosenByUser)
    }
}
