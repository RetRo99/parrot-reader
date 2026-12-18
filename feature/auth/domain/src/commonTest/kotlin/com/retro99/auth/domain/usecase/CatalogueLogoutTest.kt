package com.retro99.auth.domain.usecase

import com.retro99.database.api.DatabaseCleaner
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.*
import com.retro99.server.implementation.*
import com.retro99.preferences.api.*
import com.retro99.user.api.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** Signing out of everything goes through the real registry: catalogue accounts go, sources stay. */
class CatalogueLogoutTest {
    @Test fun logout_all_removes_accounts_cancels_work_and_keeps_sources() = runTest {
        val preferences = InMemoryPreferences()
        val accountStore = OpdsCredentialStoreImpl(preferences)
        val workCancelled = mutableListOf<String>()
        val work = object : CatalogueWorkController { override suspend fun cancel(profileId: String, sourceId: String) { workCancelled += sourceId } }
        val registry = ServerRegistryImpl(preferences, TestUser(), emptyList(), accountStore, CatalogueAccessStoreImpl(preferences), listOf(work))
        val source = registry.addServerWithId("source", "Books", ServerType.Opds, "https://books.example/opds/")
        accountStore.save("a", source.id, OpdsAccountDetails("patron", ""))
        LogoutUseCase(registry, object : DatabaseCleaner { override suspend fun clearAllData() {} }, com.retro99.preferences.testing.InMemoryPreferences()).logoutAll()
        assertEquals(source, registry.getServer(source.id))
        assertNull(accountStore.get("a", source.id))
        // Twice: before the account details go and after, outside the registry's lock (QA-BUG-0617).
        assertEquals(listOf(source.id, source.id), workCancelled)
    }
}

private class TestUser : UserRegistry {
    private val user = UserProfile("a", "A", createdAt = 0)
    override fun observeAllProfiles() = flowOf(listOf(user))
    override suspend fun getAllProfiles() = listOf(user)
    override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = error("unused")
    override suspend fun updateProfile(profile: UserProfile) = error("unused")
    override suspend fun deleteProfile(profileId: String) = error("unused")
    override suspend fun getProfile(profileId: String) = user.takeIf { it.id == profileId }
    override fun observeActiveProfile(): Flow<UserProfile?> = flowOf(user)
    override suspend fun getActiveProfile() = user
    override fun getActiveProfileId() = user.id
    override suspend fun setActiveProfile(profileId: String) = error("unused")
    override suspend fun clearActiveProfile() = error("unused")
    override suspend fun hasProfiles() = true
    override fun isProfileActive() = true
}
