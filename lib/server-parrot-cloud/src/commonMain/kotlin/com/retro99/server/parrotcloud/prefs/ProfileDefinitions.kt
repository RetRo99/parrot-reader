package com.retro99.server.parrotcloud.prefs

import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.server.api.SyncedDefinitions
import com.retro99.server.api.SyncedText
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * The active profile's name and avatar as one row `profile:self` (QA-BUG-0536). A profile goes out only once its person changed the
 * name or avatar ([com.retro99.user.api.UserProfile.chosenByUser]): a fresh install's default name is never sent over the account's,
 * and holds nothing, so the account's row is taken. A row never removes a profile.
 */
@Single(binds = [SyncedDefinitions::class])
class ProfileDefinitions(
    @Provided private val users: UserRegistry,
    @Provided private val links: CloudProfileLinkRepository,
) : SyncedDefinitions {
    override fun owns(name: String) = name == NAME

    /** The active profile, when it is the one local profile its account resolves to: two profiles linked to one account would otherwise rename each other forever. */
    private suspend fun owner(): UserProfile? {
        val profile = users.getActiveProfile() ?: return null
        val link = links.getForLocalProfile(profile.id) ?: return null
        return profile.takeIf { links.getForCloudAccount(link.cloudUserId)?.localProfileId == it.id }
    }

    override suspend fun current(): Map<String, String> =
        owner()?.takeIf { it.chosenByUser }?.let { mapOf(NAME to encode(it.name, it.avatarId)) }.orEmpty()

    override fun accepts(name: String, value: String): Boolean {
        val def = decode(value) ?: return false
        return name == NAME && def.name.isNotBlank() && SyncedText.fits(def.name, 60) && (def.avatarId == null || def.avatarId in 0..1000)
    }

    override suspend fun apply(name: String, value: String?) {
        val def = value?.let(::decode) ?: return
        val profile = owner() ?: return
        if (profile.name != def.name || profile.avatarId != def.avatarId) users.updateProfile(profile.copy(name = def.name, avatarId = def.avatarId))
    }

    override suspend fun applyIfHeld(name: String, value: String?, held: String?): Boolean {
        if (current()[name] != held) return false
        apply(name, value)
        return true
    }

    private fun encode(name: String, avatarId: Int?) = Json.encodeToString(Row.serializer(), Row(name, avatarId))
    private fun decode(value: String) = runCatching { Json { ignoreUnknownKeys = true }.decodeFromString(Row.serializer(), value) }.getOrNull()

    @Serializable
    private data class Row(val name: String, val avatarId: Int? = null)

    companion object {
        const val NAME = "profile:self"
    }
}
