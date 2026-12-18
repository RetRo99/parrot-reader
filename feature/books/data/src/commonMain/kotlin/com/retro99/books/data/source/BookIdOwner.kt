package com.retro99.books.data.source

import com.retro99.base.book.BookFingerprintId
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.model.CloudProfileLink
import com.retro99.user.api.UserRegistry
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Whose library a new book belongs to: the namespace its id is derived in ([BookFingerprintId]). */
internal fun interface BookIdOwner {
    suspend fun namespace(): String
}

@Single(binds = [BookIdOwner::class])
internal class ProfileBookIdOwner(
    @Provided private val userRegistry: UserRegistry,
    @Provided private val cloudProfileLinkRepository: CloudProfileLinkRepository,
) : BookIdOwner {
    override suspend fun namespace(): String {
        val profileId = userRegistry.getActiveProfileIdOrDefault()
        return bookIdNamespace(profileId, cloudProfileLinkRepository.getForLocalProfile(profileId))
    }
}

/**
 * The Parrot Cloud account the profile is linked to, else the profile. The live sign-in state
 * (restoring at cold start, offline, asked for the password again) is not read: it would give
 * one book two ids over time on the same phone.
 */
internal fun bookIdNamespace(localProfileId: String, link: CloudProfileLink?): String =
    BookFingerprintId.ownerNamespace(link?.cloudUserId, localProfileId)
