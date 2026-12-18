package com.retro99.cloudaccount.data

import com.retro99.base.network.classifyNetworkFailure
import com.retro99.base.network.isUnreachable
import com.retro99.cloud.implementation.CloudOAuthException
import com.retro99.cloudaccount.domain.CloudAccountException
import com.retro99.cloudaccount.domain.OAuthFailureReason
import io.github.jan.supabase.exceptions.RestException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

internal suspend fun <T> withAuthenticationErrors(block: suspend () -> T): T = try {
    block()
} catch (error: Exception) {
    if (error is CancellationException) throw error
    throw classifyAuthenticationError(error)
}

/**
 * A sign-up. The database refuses a new account (switch closed, daily ceiling) with a 500 whose text supabase-kt
 * does not keep, so a 500 is told as closed only after the server itself says sign-up is closed ([signUpClosed]).
 * Any other failure stays an ordinary one, with Try again.
 */
internal suspend fun <T> withSignUpErrors(signUpClosed: suspend () -> Boolean, block: suspend () -> T): T = try {
    withAuthenticationErrors(block)
} catch (error: RestException) {
    throw signUpRefusal(error.statusCode, error, signUpClosed)
}

internal suspend fun signUpRefusal(statusCode: Int, error: Exception, signUpClosed: suspend () -> Boolean): Exception =
    if (statusCode >= 500 && signUpClosed()) CloudAccountException.SignUpClosed(error) else error

/** A Google sign-in that did not finish. Only a refused new account (the database said no) may be a closed sign-up. */
internal suspend fun googleFailure(reason: CloudOAuthException.Reason, signUpClosed: suspend () -> Boolean): CloudAccountException =
    when (reason) {
        CloudOAuthException.Reason.Cancelled -> CloudAccountException.OAuthCancelled()
        CloudOAuthException.Reason.TimedOut -> CloudAccountException.OAuthFailure(OAuthFailureReason.TimedOut)
        CloudOAuthException.Reason.ProviderFailure -> CloudAccountException.OAuthFailure(OAuthFailureReason.ProviderFailure)
        CloudOAuthException.Reason.NewAccountRefused ->
            if (signUpClosed()) CloudAccountException.SignUpClosed(CloudOAuthException(reason))
            else CloudAccountException.OAuthFailure(OAuthFailureReason.ProviderFailure)
    }

/**
 * Asks whether sign-up is closed, at most [timeout]: only an answer of false is closed; no answer, a failure or
 * a late answer is not, so the ordinary error (with Try again) shows.
 */
internal suspend fun askSignUpClosed(timeout: Duration, ask: suspend () -> Boolean?): Boolean = try {
    isSignUpClosedAnswer(withTimeoutOrNull(timeout) { ask() })
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    false
}

/** The server's answer to get_cloud_signup_open: only an explicit false means closed; no answer is not closed. */
internal fun isSignUpClosedAnswer(open: Boolean?): Boolean = open == false

internal fun classifyAuthenticationError(error: Exception): Exception {
    if (error is RestException) return classifyAuthenticationResponse(error.error, error)
    return if (classifyNetworkFailure(error).isUnreachable) CloudAccountException.NetworkUnavailable(error) else error
}

internal fun classifyAuthenticationResponse(code: String, error: Exception): Exception = when (code) {
    // The dashboard switch "Allow new users to sign up" is off.
    "signup_disabled" -> CloudAccountException.SignUpClosed(error)
    "invalid_credentials" -> CloudAccountException.InvalidCredentials(error)
    "weak_password" -> CloudAccountException.WeakPassword(error)
    "email_exists", "user_already_exists" -> CloudAccountException.EmailAlreadyRegistered(error)
    "same_password" -> CloudAccountException.SamePassword(error)
    else -> error
}

/** The `error_code` of an auth server answer, for requests made without supabase-kt's auth calls. */
internal fun authErrorCode(body: String): String? {
    val json = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject
    return (json?.get("error_code") as? JsonPrimitive)?.content
}
