package com.retro99.cloudaccount.domain.usecase

import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.PendingCloudAuthenticationRepository
import com.retro99.cloudaccount.domain.SignOutLibraryPreview
import com.retro99.cloudaccount.domain.SignOutLibraryRepository
import com.retro99.user.api.UserRegistry
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

@Factory
class SignOutCloudAccountUseCase(
    @Provided private val accountRepository: CloudAccountRepository,
    @Provided private val pendingAuthenticationRepository: PendingCloudAuthenticationRepository,
    @Provided private val userRegistry: UserRegistry,
    @Provided private val libraryRepository: SignOutLibraryRepository,
) {
    suspend fun preview(keepEbooks: Boolean = false): SignOutLibraryPreview = libraryRepository.preview(keepEbooks)

    /** [removeSafeCopies]: also delete the downloaded files Parrot Cloud already holds. Off keeps everything. */
    suspend operator fun invoke(removeSafeCopies: Boolean = false, keepEbooks: Boolean = false) {
        // Before the session goes: a failure leaves the user signed in to try again.
        if (removeSafeCopies) libraryRepository.removeCopiesSafeInCloud(keepEbooks)
        val localProfileId = userRegistry.getActiveProfileIdOrDefault()
        accountRepository.withProfileSession(localProfileId) {
            try {
                accountRepository.signOut(localProfileId)
            } finally {
                pendingAuthenticationRepository.clear(localProfileId)
            }
        }
    }
}
