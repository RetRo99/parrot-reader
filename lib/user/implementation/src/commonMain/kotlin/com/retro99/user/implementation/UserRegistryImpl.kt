package com.retro99.user.implementation

import co.touchlab.kermit.Logger
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import com.retro99.user.api.ProfileDatabaseDeleter
import com.retro99.user.api.ProfileWorkRegistry
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Single
import org.koin.core.annotation.Provided
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private const val DEFAULT_PROFILE_NAME = "Default"

@Single(binds = [UserRegistry::class])
class UserRegistryImpl(
    private val preferences: Preferences,
    // No default value: the generated Koin module would keep it, and a profile switch would
    // then stop work in a registry nothing else registers with.
    @Provided private val profileWork: ProfileWorkRegistry,
    // Lazy: the database manager watches this registry, so it cannot be built before it.
    @Provided private val profileDatabases: Lazy<ProfileDatabaseDeleter>,
) : UserRegistry {

    private val logger = Logger.withTag("UserRegistry")

    private val mutex = Mutex()

    // In-memory cache backed by preferences
    private val _profiles = MutableStateFlow<Map<String, UserProfile>>(emptyMap())
    private val _activeProfileId = MutableStateFlow<String?>(null)

    init {
        loadFromPreferences()
    }

    private fun loadFromPreferences() {
        // Load profiles
        val profiles = preferences.getObject<List<UserProfile>>(PreferencesKey.UserProfiles)
        if (profiles != null) {
            // Saved before the flag existed: a name other than the default one was the person's choice (QA-BUG-0536).
            _profiles.value = profiles.map { if (!it.chosenByUser && it.name != DEFAULT_PROFILE_NAME) it.copy(chosenByUser = true) else it }.associateBy { it.id }
            logger.d { "Loaded ${profiles.size} profiles from preferences" }
        }

        // Load active profile
        val activeId = preferences.getStringOrNull(PreferencesKey.ActiveProfileId)
        activeId?.let { profileWork.activate(it) }
        _activeProfileId.value = activeId
        logger.d { "Loaded active profile state" }
    }

    // ==================== Profile Management ====================

    override fun observeAllProfiles(): Flow<List<UserProfile>> {
        return _profiles.map { it.values.toList().sortedBy { profile -> profile.name } }
    }

    override suspend fun getAllProfiles(): List<UserProfile> {
        return _profiles.value.values.toList()
    }

    @OptIn(ExperimentalUuidApi::class)
    override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = mutex.withLock {
        val profileId = id ?: Uuid.random().toString()
        val profile = UserProfile(
            id = profileId,
            name = name,
            avatarId = avatarId,
            createdAt = Clock.System.now().toEpochMilliseconds(),
            lastActiveAt = null,
            chosenByUser = name != DEFAULT_PROFILE_NAME, // as a load decides it (QA-BUG-0536)
        )

        persistProfiles(_profiles.value + (profile.id to profile))

        logger.d { "Created profile" }
        profile
    }

    override suspend fun updateProfile(profile: UserProfile) = mutex.withLock {
        val old = _profiles.value[profile.id]
        val changed = old != null && (old.name != profile.name || old.avatarId != profile.avatarId)
        persistProfiles(_profiles.value + (profile.id to if (changed) profile.copy(chosenByUser = true) else profile))
        logger.d { "Updated profile" }
    }

    override suspend fun deleteProfile(profileId: String) {
        // Outside the lock: the database waits for running reads, which may ask this registry.
        // A cancel after the removal must not orphan the profile's database file.
        if (removeProfile(profileId)) withContext(NonCancellable) {
            profileDatabases.value.deleteProfileDatabase(profileId)
        }
    }

    /** True once [profileId] is no longer registered. */
    private suspend fun removeProfile(profileId: String): Boolean = mutex.withLock {
        val profile = _profiles.value[profileId]
        if (profile == null) {
            logger.w { "Attempted to delete a profile that is not registered" }
            return@withLock false
        }

        if (_activeProfileId.value == profileId) {
            val fallbackProfile = _profiles.value.values
                .asSequence()
                .filterNot { it.id == profileId }
                .maxWithOrNull(
                    compareBy<UserProfile> { it.lastActiveAt ?: Long.MIN_VALUE }
                        .thenBy { it.createdAt },
                )
            if (fallbackProfile == null) {
                logger.w { "Attempted to delete the only active profile" }
                return@withLock false
            }

            profileWork.cancel(profileId)

            val activatedFallback = fallbackProfile.copy(
                lastActiveAt = Clock.System.now().toEpochMilliseconds(),
            )
            persistProfiles(_profiles.value + (activatedFallback.id to activatedFallback))
            profileWork.activate(activatedFallback.id)
            _activeProfileId.value = activatedFallback.id
            persistActiveProfile()
            logger.d { "Activated a remaining profile before active-profile deletion" }
        }

        // Clear user-scoped preferences
        profileWork.cancel(profileId)
        clearUserPreferences(profileId)

        // Remove profile from registry
        persistProfiles(_profiles.value - profileId)

        logger.d { "Deleted profile" }
        true
    }

    override suspend fun getProfile(profileId: String): UserProfile? {
        return _profiles.value[profileId]
    }

    // ==================== Active Profile ====================

    override fun observeActiveProfile(): Flow<UserProfile?> {
        return combine(_activeProfileId, _profiles) { activeId, profiles ->
            activeId?.let { profiles[it] }
        }
    }

    override suspend fun getActiveProfile(): UserProfile? {
        val activeId = _activeProfileId.value ?: return null
        return _profiles.value[activeId]
    }

    override fun getActiveProfileId(): String? {
        return _activeProfileId.value
    }

    override suspend fun setActiveProfile(profileId: String) = mutex.withLock {
        val profile = _profiles.value[profileId]
        if (profile == null) {
            logger.w { "Attempted to activate a profile that is not registered" }
            return@withLock
        }

        _activeProfileId.value?.takeIf { it != profileId }?.let { profileWork.cancel(it) }
        profileWork.activate(profileId)

        _activeProfileId.value = profileId
        persistActiveProfile()

        // Update lastActiveAt
        val updatedProfile = profile.copy(
            lastActiveAt = Clock.System.now().toEpochMilliseconds()
        )
        persistProfiles(_profiles.value + (profileId to updatedProfile))

        logger.d { "Activated profile" }
    }

    override suspend fun clearActiveProfile() = mutex.withLock {
        _activeProfileId.value?.let { profileWork.cancel(it) }
        _activeProfileId.value = null
        persistActiveProfile()
        logger.d { "Cleared active profile" }
    }

    // ==================== Convenience ====================

    override suspend fun hasProfiles(): Boolean {
        return _profiles.value.isNotEmpty()
    }

    override fun isProfileActive(): Boolean {
        return _activeProfileId.value != null
    }

    // ==================== Persistence ====================

    /** Writes first, so a failed write leaves the in-memory profiles as they are on disk. */
    private fun persistProfiles(profiles: Map<String, UserProfile>) {
        val profilesList = profiles.values.toList()
        preferences.putObject(PreferencesKey.UserProfiles, profilesList)
        _profiles.value = profiles
        logger.d { "Persisted ${profilesList.size} profiles" }
    }

    private fun persistActiveProfile() {
        val activeId = _activeProfileId.value
        if (activeId != null) {
            preferences.putString(PreferencesKey.ActiveProfileId, activeId)
        } else {
            preferences.remove(PreferencesKey.ActiveProfileId)
        }
    }

    /**
     * Clear all user-scoped preferences for a profile.
     * This removes servers, credentials, and other user-specific settings.
     */
    private fun clearUserPreferences(userId: String) {
        // List of keys that are stored per-user
        val userScopedKeys = listOf(
            PreferencesKey.RegisteredServers,
            PreferencesKey.CatalogueSources,
            PreferencesKey.OpdsCredentials,
            PreferencesKey.CatalogueAccessGenerations,
            PreferencesKey.CatalogueAccessStatus,
            PreferencesKey.ServerCredentials,
            PreferencesKey.ReaderSettings,
            PreferencesKey.ReaderCustomFonts,
            PreferencesKey.CurrentlyReading,
            PreferencesKey.CurrentlyReadingCleared,
            PreferencesKey.SkippedLogin,
            PreferencesKey.BubblePosition,
            // A typed-in AI service and its key: a secret that must not outlive its profile.
            PreferencesKey.AskService,
            PreferencesKey.SpeechEndpoint,
        )

        userScopedKeys.forEach { key ->
            preferences.remove(PreferencesKey.UserScoped(userId, key.name))
        }
        logger.d { "Cleared profile-scoped preferences" }
    }
}
