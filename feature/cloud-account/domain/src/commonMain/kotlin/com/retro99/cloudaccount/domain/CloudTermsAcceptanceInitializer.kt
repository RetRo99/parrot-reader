package com.retro99.cloudaccount.domain

import com.retro99.base.AppInitializer
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.usecase.ObserveCloudAuthStateUseCase
import com.retro99.cloudaccount.domain.usecase.RecordPendingCloudTermsAcceptanceUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import org.koin.core.annotation.Single

/**
 * Sends the terms acceptance a sign-up left on the device as soon as a signed-in session exists:
 * right after sign-up, after the email is confirmed, or at app start with a restored session,
 * whether or not the Parrot Cloud screen is open.
 */
@Single(binds = [AppInitializer::class])
class CloudTermsAcceptanceInitializer(
    private val observeCloudAuthStateUseCase: ObserveCloudAuthStateUseCase,
    private val recordPendingCloudTermsAcceptanceUseCase: RecordPendingCloudTermsAcceptanceUseCase,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : AppInitializer {

    override fun initialize() {
        observeCloudAuthStateUseCase()
            .filterIsInstance<CloudAuthState.SignedIn>()
            .onEach { recordPendingCloudTermsAcceptanceUseCase() }
            // The acceptance stays on the device; the next app start tries again.
            .catch { }
            .launchIn(scope)
    }
}
