package com.retro99.server.parrotcloud.prefs

import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.model.CloudProfileLink
import com.retro99.cloudaccount.domain.model.UploadAttestationRecord
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProfileDefinitionsTest {
    private class Users(var profile: UserProfile) : UserRegistry {
        override fun observeAllProfiles(): Flow<List<UserProfile>> = flowOf(listOf(profile))
        override suspend fun getAllProfiles() = listOf(profile)
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = TODO()
        // As UserRegistryImpl: a changed name or avatar marks the profile as chosen.
        override suspend fun updateProfile(profile: UserProfile) {
            val changed = profile.name != this.profile.name || profile.avatarId != this.profile.avatarId
            this.profile = if (changed) profile.copy(chosenByUser = true) else profile
        }
        override suspend fun deleteProfile(profileId: String) = TODO()
        override suspend fun getProfile(profileId: String): UserProfile? = profile
        override fun observeActiveProfile(): Flow<UserProfile?> = flowOf(profile)
        override suspend fun getActiveProfile(): UserProfile? = profile
        override fun getActiveProfileId(): String = profile.id
        override suspend fun setActiveProfile(profileId: String) = TODO()
        override suspend fun clearActiveProfile() = TODO()
        override suspend fun hasProfiles() = true
        override fun isProfileActive() = true
    }

    /** [owner] is the one local profile the account resolves to; [active] is linked to it as far as this phone's row goes. */
    private class Links(val active: String, val account: String, val owner: String = active) : CloudProfileLinkRepository {
        override suspend fun getForLocalProfile(localProfileId: String) = CloudProfileLink(localProfileId, account, syncEnabled = true)
        override suspend fun getForCloudAccount(cloudUserId: String) = CloudProfileLink(owner, cloudUserId, syncEnabled = true)
        override fun observeForLocalProfile(localProfileId: String): Flow<CloudProfileLink?> = TODO()
        override suspend fun link(localProfileId: String, cloudUserId: String) = TODO()
        override suspend fun setSyncEnabled(localProfileId: String, enabled: Boolean) = TODO()
        override suspend fun setAutoBackupEnabled(localProfileId: String, enabled: Boolean) = TODO()
        override suspend fun setUploadAttestation(localProfileId: String, cloudUserId: String, attestation: UploadAttestationRecord) = TODO()
        override suspend fun deactivate(localProfileId: String) = TODO()
        override suspend fun unlink(localProfileId: String) = TODO()
    }

    private fun profile(name: String, chosen: Boolean) = UserProfile("p", name, 1, 0L, chosenByUser = chosen)

    @Test
    fun aFreshProfilesDefaultNameIsNeverSentAndTheAccountsNameIsTaken() = runTest {
        val users = Users(profile("Default", chosen = false))
        val defs = ProfileDefinitions(users, Links("p", "acct"))
        assertEquals(emptyMap(), defs.current())
        val row = """{"name":"Maria","avatarId":4}"""
        assertTrue(defs.accepts(ProfileDefinitions.NAME, row))
        defs.apply(ProfileDefinitions.NAME, row)
        assertEquals("Maria", users.profile.name)
        assertEquals(4, users.profile.avatarId)
    }

    @Test
    fun aNameTheUserChoseGoesOutAndANameThePhoneChangedMeanwhileIsKept() = runTest {
        val users = Users(profile("Rok", chosen = true))
        val defs = ProfileDefinitions(users, Links("p", "acct"))
        val held = defs.current()[ProfileDefinitions.NAME]
        assertEquals("""{"name":"Rok","avatarId":1}""", held)
        users.profile = users.profile.copy(name = "Rok R")
        assertFalse(defs.applyIfHeld(ProfileDefinitions.NAME, """{"name":"Maria"}""", held))
        assertEquals("Rok R", users.profile.name)
        assertFalse(defs.accepts(ProfileDefinitions.NAME, """{"name":"  "}"""))
    }

    @Test
    fun aNamePulledFromTheAccountIsNotPushedBackAsAChange() = runTest {
        val users = Users(profile("Default", chosen = false))
        val defs = ProfileDefinitions(users, Links("p", "acct"))
        val row = """{"name":"Maria","avatarId":4}"""
        defs.apply(ProfileDefinitions.NAME, row)
        // What this phone would push now is the very row it took, so the reconcile sees no difference.
        assertEquals(row, defs.current()[ProfileDefinitions.NAME])
        defs.apply(ProfileDefinitions.NAME, row)
        assertEquals(row, defs.current()[ProfileDefinitions.NAME])
    }

    @Test
    fun whenTwoProfilesAreLinkedToOneAccountOnlyTheOneItResolvesToSyncsTheName() = runTest {
        val users = Users(profile("Rok", chosen = true))
        val other = ProfileDefinitions(users, Links("p", "acct", owner = "q"))
        assertEquals(emptyMap(), other.current())
        other.apply(ProfileDefinitions.NAME, """{"name":"Maria"}""")
        assertEquals("Rok", users.profile.name)
        val owner = ProfileDefinitions(users, Links("p", "acct", owner = "p"))
        assertEquals(1, owner.current().size)
    }
}
