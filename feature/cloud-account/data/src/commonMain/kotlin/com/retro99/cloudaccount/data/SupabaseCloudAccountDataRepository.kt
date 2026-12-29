package com.retro99.cloudaccount.data

import co.touchlab.kermit.Logger
import com.retro99.cloud.implementation.CloudOAuthCallbackRegistry
import com.retro99.cloud.implementation.CloudOAuthException
import com.retro99.cloud.implementation.CloudOAuthUrlLauncher
import com.retro99.cloud.implementation.SupabaseClientProvider
import com.retro99.cloudaccount.domain.CloudAccountException
import com.retro99.cloudaccount.domain.CloudAccountRepository
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.cloudaccount.domain.CloudSignUpStatus
import com.retro99.cloudaccount.domain.InterruptedGoogleSignInNotice
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.CloudRegistrationResult
import io.github.jan.supabase.auth.SignOutScope
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.user.UserSession
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.functions.functions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [CloudAccountRepository::class])
class SupabaseCloudAccountDataRepository(
    @Provided private val clientProvider: SupabaseClientProvider,
    @Provided private val oauthUrlLauncher: CloudOAuthUrlLauncher,
    @Provided private val profileLinkRepository: CloudProfileLinkRepository,
    @Provided private val signUpStatus: CloudSignUpStatus,
) : CloudAccountRepository {
    override fun observeAuthState(): Flow<CloudAuthState> {
        if (!clientProvider.isConfigured) return flowOf(CloudAuthState.SignedOut)
        return clientProvider.observeActiveSessionState()
            .map { status -> status.toCloudAuthState() }
    }

    override suspend fun currentAuthState(): CloudAuthState {
        if (!clientProvider.isConfigured) return CloudAuthState.SignedOut
        return clientProvider.currentSessionState().toCloudAuthState()
    }

    override suspend fun <T> withProfileSession(
        localProfileId: String,
        operation: suspend () -> T,
    ): T = clientProvider.withProfileSession(localProfileId, operation)

    override suspend fun register(
        localProfileId: String,
        email: String,
        password: String,
    ): CloudRegistrationResult {
        requireConfigured()
        val auth = clientProvider.client.auth
        check(auth.currentSessionOrNull() == null) {
            "Cannot register a cloud account while already signed in"
        }
        val response = withSignUpErrors(signUpStatus::isClosed) { auth.signUpWith(Email) {
            this.email = email
            this.password = password
        } }
        val account = response?.toCloudAccount() ?: auth.currentUserOrNull()?.toCloudAccount()
        return if (auth.currentSessionOrNull() != null && account != null) {
            validateAccountForProfile(localProfileId, account, previousSession = null)
            CloudRegistrationResult.SignedIn(account)
        } else {
            CloudRegistrationResult.AwaitingEmailVerification(email)
        }
    }

    override suspend fun signIn(
        localProfileId: String,
        email: String,
        password: String,
    ): CloudAccount {
        requireConfigured()
        val auth = clientProvider.client.auth
        val previousSession = auth.currentSessionOrNull()
        withAuthenticationErrors { auth.signInWith(Email) {
            this.email = email
            this.password = password
        } }
        val account = auth.currentUserOrNull()?.toCloudAccount()
            ?: error("Cloud sign-in did not return an account")
        validateAccountForProfile(localProfileId, account, previousSession)
        return account
    }

    override suspend fun signInWithGoogle(localProfileId: String): CloudAccount {
        requireConfigured()
        val auth = clientProvider.client.auth
        val previousSession = auth.currentSessionOrNull()
        val oauthUrl = auth.getOAuthUrl(
            provider = Google,
            redirectUrl = clientProvider.redirectUrl,
        )
        val code = try {
            CloudOAuthCallbackRegistry.awaitCode {
                oauthUrlLauncher.open(oauthUrl)
            }
        } catch (exception: CloudOAuthException) {
            throw googleFailure(exception.reason, signUpStatus::isClosed)
        }
        return exchangeGoogleCode(localProfileId, code, previousSession)
    }

    private suspend fun exchangeGoogleCode(localProfileId: String, code: String, previousSession: UserSession?): CloudAccount {
        val auth = clientProvider.client.auth
        auth.exchangeCodeForSession(code)
        val account = auth.currentUserOrNull()?.toCloudAccount()
            ?: error("Google sign-in did not return an account")
        validateAccountForProfile(localProfileId, account, previousSession)
        return account
    }

    override suspend fun restoreSession(localProfileId: String): CloudAuthState {
        if (!clientProvider.isConfigured) return CloudAuthState.SignedOut
        completeInterruptedGoogleSignIn(localProfileId)
        return clientProvider.restoreSession(localProfileId).toCloudAuthState()
    }

    /**
     * QA-BUG-3901: a Google redirect that reached a fresh process (the old one died while the user was in the
     * browser) has no waiting sign-in. The PKCE verifier is in persistent settings, so the code can still be exchanged.
     */
    private suspend fun completeInterruptedGoogleSignIn(localProfileId: String) {
        val code = CloudOAuthCallbackRegistry.takeOrphanCode() ?: return
        val log = Logger.withTag("CloudOAuth")
        log.d { "restoreSession: exchanging a code left by a dead process" }
        InterruptedGoogleSignInNotice.exchange(
            code,
            exchange = {
                clientProvider.restoreSession(localProfileId)
                exchangeGoogleCode(localProfileId, it, clientProvider.client.auth.currentSessionOrNull())
                log.d { "restoreSession: orphan code exchanged, signed in" }
            },
            onFailure = { log.d { "restoreSession: orphan code exchange failed: ${it::class.simpleName}, notice kept for the account screen" } },
        )
    }

    override suspend fun signOut(localProfileId: String) {
        if (!clientProvider.isConfigured) return
        val auth = clientProvider.client.auth
        try {
            clientProvider.invalidateCurrentProfileCredentials(localProfileId)
            auth.signOut(SignOutScope.LOCAL)
        } finally {
            withContext(NonCancellable) {
                clientProvider.replaceCurrentProfileSession(localProfileId, null)
            }
        }
    }

    override suspend fun deleteAccount(localProfileId: String) {
        requireConfigured()
        val client = clientProvider.client
        check(client.auth.currentSessionOrNull() != null) {
            "A signed-in cloud account is required for deletion"
        }

        try {
            client.functions("delete-cloud-account")
        } catch (exception: RestException) {
            if (isDeleteReauthenticationRequired(exception.statusCode, exception.error)) {
                throw CloudAccountException.ReauthenticationRequired(exception)
            }
            throw exception
        }

        withContext(NonCancellable) {
            try {
                clientProvider.invalidateCurrentProfileCredentials(localProfileId)
            } finally {
                clientProvider.replaceCurrentProfileSession(localProfileId, null)
            }
        }
    }

    private fun requireConfigured() {
        if (!clientProvider.isConfigured) throw CloudAccountException.NotConfigured()
    }

    private suspend fun validateAccountForProfile(
        localProfileId: String,
        account: CloudAccount,
        previousSession: UserSession?,
    ) {
        val existingLink = profileLinkRepository.getForLocalProfile(localProfileId)
        if (existingLink == null || existingLink.cloudUserId == account.id) return

        clientProvider.replaceCurrentProfileSession(localProfileId, previousSession)
        throw CloudAccountException.ProfileAlreadyLinked()
    }
}

// delete-cloud-account answers 403 with this code when the last sign-in is
// too old; the user must sign in again before deleting.
internal fun isDeleteReauthenticationRequired(statusCode: Int, body: String): Boolean {
    if (statusCode != 403) return false
    val json = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject
    return (json?.get("code") as? JsonPrimitive)?.content == "reauthentication_required"
}
