package com.retro99.cloudaccount.domain.usecase

import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.PendingCloudAuthenticationRepository
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.CloudProfileLinkResult
import com.retro99.cloudaccount.domain.model.PendingCloudAuthentication
import com.retro99.user.api.UserRegistry
import kotlin.time.Clock
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

@Factory
class LinkCloudAccountUseCase(
    @Provided private val accountRepository: CloudAccountRepository,
    @Provided private val profileLinkRepository: CloudProfileLinkRepository,
    @Provided private val pendingAuthenticationRepository: PendingCloudAuthenticationRepository,
    @Provided private val userRegistry: UserRegistry,
) {
    /** [localProfileId]: the profile the caller checked; linking refuses if it is no longer active. */
    suspend operator fun invoke(
        localProfileId: String = userRegistry.getActiveProfileIdOrDefault(),
    ): CloudProfileLinkResult {
        return accountRepository.withProfileSession(localProfileId) {
            check(userRegistry.getActiveProfileIdOrDefault() == localProfileId) {
                "Cloud linking started for an inactive profile"
            }
            val state = accountRepository.currentAuthState()
            val account = (state as? CloudAuthState.SignedIn)?.account
                ?: error("A signed-in cloud account is required")
            // A signed-in session with no marker is what RestoreCloudSessionUseCase repairs on a reload;
            // the dialog is already showing, so repair it here instead of failing until a reload.
            val pendingAuthentication = pendingAuthenticationRepository.get(localProfileId)
                ?: PendingCloudAuthentication(
                    localProfileId = localProfileId,
                    cloudUserId = account.id,
                    email = account.email,
                    createdAt = Clock.System.now().toEpochMilliseconds(),
                )
            check(pendingAuthentication.matches(account)) {
                "Cloud account authentication does not match the active profile"
            }
            val result = profileLinkRepository.link(localProfileId, account.id)
            if (result is CloudProfileLinkResult.Linked) {
                pendingAuthenticationRepository.clear(localProfileId)
            }
            result
        }
    }

    private fun PendingCloudAuthentication.matches(account: CloudAccount): Boolean {
        if (cloudUserId != null) return cloudUserId == account.id
        if (email == null) return true
        return account.email?.equals(email, ignoreCase = true) == true
    }
}
