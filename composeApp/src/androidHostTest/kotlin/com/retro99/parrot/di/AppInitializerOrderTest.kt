package com.retro99.parrot.di

import com.retro99.analytics.implementation.UsageDataSharingManager
import com.retro99.base.AppInitializer
import com.retro99.parrot.CopyJobsStartup
import com.retro99.server.parrotcloud.ParrotCloudServerRegistrar
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import com.retro99.user.implementation.DefaultUserInitializer
import kotlinx.coroutines.flow.Flow
import org.koin.core.annotation.KoinInternalApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AppInitializerOrderTest {

    /**
     * Every fresh install logged "No active user profile": the read-aloud backup started on the
     * reader settings before the default profile existed (initializers ran in Koin's order).
     */
    @Test
    fun theDefaultProfileIsActiveBeforeAnyOtherInitializerRuns() {
        val registry = FirstLaunchRegistry()
        var seen: String? = "not run"
        val other = object : AppInitializer {
            override fun initialize() {
                seen = registry.getActiveProfileId()
            }
        }

        runInitializers(listOf(other, DefaultUserInitializer(registry)))

        assertEquals(UserRegistry.DEFAULT_USER_ID, seen)
    }

    /** The saved usage data answer is applied to Firebase at start-up only if the manager is an initializer. */
    @OptIn(KoinInternalApi::class)
    @Test
    fun theUsageDataSharingManagerIsAmongTheInitializers() = RealAppGraph().use { graph ->
        // By definition, not getAll: building every initializer needs Android services the host lacks.
        val bound = graph.koin.instanceRegistry.instances.values.map { it.beanDefinition }
            .filter { it.primaryType == UsageDataSharingManager::class }
        assertTrue(bound.isNotEmpty() && bound.all { AppInitializer::class in it.secondaryTypes })
    }

    /** A book rename that died after its commit gets its settings moved at the next start only if the replay is an initializer (QA-BUG-0874). */
    @OptIn(KoinInternalApi::class)
    @Test
    fun theBookSettingsMoveReplayIsAmongTheInitializers() = RealAppGraph().use { graph ->
        val bound = graph.koin.instanceRegistry.instances.values.map { it.beanDefinition }
            .filter { it.primaryType == com.retro99.parrot.BookSettingsMoveStartup::class }
        assertTrue(bound.isNotEmpty() && bound.all { AppInitializer::class in it.secondaryTypes })
    }

    /**
     * Copy recovery needs the profile's database, Parrot Cloud registered as a server and the
     * links, so it starts after every other initializer, whatever order Koin lists them in.
     */
    @Test
    fun copyRecoveryStartsLastAfterTheDefaultProfileAndParrotCloudRegistration() = RealAppGraph().use { graph ->
        val copies = graph.koin.get<CopyJobsStartup>()
        val parrotCloud = graph.koin.get<ParrotCloudServerRegistrar>()
        val other = object : AppInitializer {
            override fun initialize() = Unit
        }
        val defaultUser = DefaultUserInitializer(FirstLaunchRegistry())

        val ordered = orderInitializers(listOf(copies, parrotCloud, other, defaultUser))

        assertEquals(listOf(defaultUser, parrotCloud, other, copies), ordered)
    }
}

/** A first launch: no profiles until one is made. */
private class FirstLaunchRegistry : UserRegistry {
    private var activeId: String? = null
    override fun observeAllProfiles(): Flow<List<UserProfile>> = error("unused")
    override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
    override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile =
        UserProfile(id = checkNotNull(id), name = name, avatarId = avatarId, createdAt = 0L, lastActiveAt = null)
    override suspend fun updateProfile(profile: UserProfile) = error("unused")
    override suspend fun deleteProfile(profileId: String) = error("unused")
    override suspend fun getProfile(profileId: String): UserProfile? = error("unused")
    override fun observeActiveProfile(): Flow<UserProfile?> = error("unused")
    override suspend fun getActiveProfile(): UserProfile? = error("unused")
    override fun getActiveProfileId(): String? = activeId
    override suspend fun setActiveProfile(profileId: String) {
        activeId = profileId
    }
    override suspend fun clearActiveProfile() = error("unused")
    override suspend fun hasProfiles(): Boolean = activeId != null
    override fun isProfileActive(): Boolean = activeId != null
}
