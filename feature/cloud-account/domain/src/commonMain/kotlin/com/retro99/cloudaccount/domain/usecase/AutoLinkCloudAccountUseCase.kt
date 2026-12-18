package com.retro99.cloudaccount.domain.usecase

import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudPendingChangesRepository
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.CloudProfileLink
import com.retro99.cloudaccount.domain.model.CloudProfileLinkResult
import com.retro99.cloudaccount.domain.shouldEnableSyncOnLink
import com.retro99.user.api.UserRegistry
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/**
 * Connects the active profile to the account its restored session is signed in to, as Connect in
 * Settings would, but only when that is clearly safe (owner, 2026-11-03): the profile has no link
 * at all and no other profile on this device is linked to that account. Anything else is left for
 * Settings. Sync starts only when Connect would start it; with books to add, that choice stays there.
 *
 * Returns the new link, or null when nothing was linked.
 */
@Factory
class AutoLinkCloudAccountUseCase(
    @Provided private val accountRepository: CloudAccountRepository,
    @Provided private val profileLinkRepository: CloudProfileLinkRepository,
    @Provided private val pendingChangesRepository: CloudPendingChangesRepository,
    @Provided private val userRegistry: UserRegistry,
    private val linkCloudAccountUseCase: LinkCloudAccountUseCase,
) {
    suspend operator fun invoke(): CloudProfileLink? {
        val localProfileId = userRegistry.getActiveProfileIdOrDefault()
        if (profileLinkRepository.getForLocalProfile(localProfileId) != null) return null
        val authState = accountRepository.restoreSession(localProfileId)
        val account = (authState as? CloudAuthState.SignedIn)?.account ?: return null
        if (profileLinkRepository.getForCloudAccount(account.id) != null) return null
        // The checks above were for this profile: a switch meanwhile makes linking refuse, and the
        // repository checks both conditions again under its lock.
        val link = (linkCloudAccountUseCase(localProfileId) as? CloudProfileLinkResult.Linked)?.link ?: return null
        val pending = runCatching { pendingChangesRepository.get(link.cloudUserId) }.getOrNull()
        if (pending == null || !shouldEnableSyncOnLink(pending)) return link
        // By id, not the active profile, which may have changed since the link.
        profileLinkRepository.setSyncEnabled(link.localProfileId, enabled = true)
        return profileLinkRepository.getForLocalProfile(link.localProfileId)
    }
}
