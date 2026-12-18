package com.retro99.cloudaccount.domain.usecase

import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CLOUD_TERMS_ACCEPTANCE_VERSION
import com.retro99.cloudaccount.domain.PendingCloudAuthenticationRepository
import com.retro99.cloudaccount.domain.PendingCloudTermsAcceptanceRepository
import com.retro99.cloudaccount.domain.model.CloudRegistrationResult
import com.retro99.cloudaccount.domain.model.PendingCloudAuthentication
import com.retro99.cloudaccount.domain.model.PendingCloudTermsAcceptance
import com.retro99.user.api.UserRegistry
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

@Factory
class RegisterCloudAccountUseCase(
    @Provided private val accountRepository: CloudAccountRepository,
    @Provided private val pendingAuthenticationRepository: PendingCloudAuthenticationRepository,
    @Provided private val pendingTermsAcceptanceRepository: PendingCloudTermsAcceptanceRepository,
    @Provided private val userRegistry: UserRegistry,
) {
    suspend operator fun invoke(
        email: String,
        password: String,
        tosAccepted: Boolean,
        termsAcceptedAt: String? = null,
    ): CloudRegistrationResult {
        require(tosAccepted) { "Terms of Service acceptance is required to create an account" }
        val localProfileId = userRegistry.getActiveProfileIdOrDefault()
        return accountRepository.withProfileSession(localProfileId) {
            // Kept before the account exists, so whoever sees the new session first can send it.
            val earlierAcceptance = runCatching { pendingTermsAcceptanceRepository.get(localProfileId) }.getOrNull()
            runCatching {
                pendingTermsAcceptanceRepository.save(
                    PendingCloudTermsAcceptance(
                        localProfileId = localProfileId,
                        email = email,
                        termsVersion = CLOUD_TERMS_ACCEPTANCE_VERSION,
                        deviceAcceptedAt = termsAcceptedAt ?: Clock.System.now().toString(),
                    ),
                )
            }
            val result = try {
                accountRepository.register(localProfileId, email, password).also {
                    check(userRegistry.getActiveProfileIdOrDefault() == localProfileId) {
                        "Cloud registration completed for an inactive profile"
                    }
                }
            } catch (error: Exception) {
                if (error !is CancellationException) {
                    runCatching {
                        earlierAcceptance?.let { pendingTermsAcceptanceRepository.save(it) }
                            ?: pendingTermsAcceptanceRepository.clear(localProfileId)
                    }
                }
                throw error
            }
            persistPendingCloudAuthentication(
                accountRepository = accountRepository,
                pendingAuthenticationRepository = pendingAuthenticationRepository,
                authentication = PendingCloudAuthentication(
                    localProfileId = localProfileId,
                    cloudUserId = (result as? CloudRegistrationResult.SignedIn)?.account?.id,
                    email = email,
                    createdAt = Clock.System.now().toEpochMilliseconds(),
                )
            )
            result
        }
    }
}
