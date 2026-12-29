package com.retro99.auth.domain.usecase

import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.accountForSignOut
import com.retro99.user.api.ProfileWorkRegistry
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

data class BulkLogoutTarget(val localProfileId: String, val cloudAccountId: String?)

@Factory
class BulkCloudLogout(
    @Provided private val accounts: CloudAccountRepository,
    @Provided private val users: UserRegistry,
    @Provided private val profileWork: ProfileWorkRegistry,
) {
    suspend fun target(): BulkLogoutTarget {
        val profileId = users.getActiveProfileIdOrDefault()
        val auth = accounts.currentAuthState()
        check(auth != CloudAuthState.RestoringSession) { "Cloud session is still restoring" }
        check(users.getActiveProfileIdOrDefault() == profileId) { "Active profile changed during sign-out" }
        return BulkLogoutTarget(profileId, auth.accountForSignOut?.id)
    }

    suspend fun finish(confirmed: BulkLogoutTarget?, clearServers: suspend () -> Unit) {
        val expected = confirmed ?: target()
        val job = currentCoroutineContext().job
        check(profileWork.register(expected.localProfileId, job) { job.cancelAndJoin() }) { "Profile closed before sign-out" }
        try {
            accounts.withProfileSession(expected.localProfileId) {
                check(target() == expected) { "Cloud account changed after sign-out was confirmed" }
                clearServers()

                // The registrar may not yet have created a Cloud server. A registered server
                // already called this same account API, so sign out directly only if needed.
                val current = target()
                if (current.cloudAccountId != null) {
                    check(current == expected) { "Cloud account changed during sign-out" }
                    accounts.signOut(expected.localProfileId)
                }
                check(target() == expected.copy(cloudAccountId = null)) { "Cloud session was not signed out" }
            }
        } finally {
            profileWork.unregister(expected.localProfileId, job)
        }
    }
}
