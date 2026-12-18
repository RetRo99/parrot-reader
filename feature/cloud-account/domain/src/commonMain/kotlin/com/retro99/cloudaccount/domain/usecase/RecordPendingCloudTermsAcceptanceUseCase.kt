package com.retro99.cloudaccount.domain.usecase

import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudTermsAcceptanceRepository
import com.retro99.cloudaccount.domain.PendingCloudTermsAcceptanceRepository
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CancellationException
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

@Factory
class RecordPendingCloudTermsAcceptanceUseCase(
    @Provided private val accountRepository: CloudAccountRepository,
    @Provided private val pendingTermsAcceptanceRepository: PendingCloudTermsAcceptanceRepository,
    @Provided private val termsAcceptanceRepository: CloudTermsAcceptanceRepository,
    @Provided private val userRegistry: UserRegistry,
) {
    suspend operator fun invoke() {
        try {
            val localProfileId = userRegistry.getActiveProfileIdOrDefault()
            val acceptance = pendingTermsAcceptanceRepository.get(localProfileId) ?: return
            val account = (accountRepository.currentAuthState() as? CloudAuthState.SignedIn)?.account ?: return
            if (!acceptance.email.equals(account.email, ignoreCase = true)) return

            accountRepository.withProfileSession(localProfileId) {
                termsAcceptanceRepository.record(acceptance.termsVersion, acceptance.deviceAcceptedAt)
            }
            pendingTermsAcceptanceRepository.clear(localProfileId)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // Keep the local record to retry at the next restored/observed session.
        }
    }
}
