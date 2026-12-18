package com.retro99.cloudaccount.domain.model

sealed interface CloudAuthState {
    data object RestoringSession : CloudAuthState

    data object SignedOut : CloudAuthState

    data class AwaitingEmailVerification(
        val email: String,
    ) : CloudAuthState

    data class SignedIn(
        val account: CloudAccount,
    ) : CloudAuthState

    data class ReauthenticationRequired(
        val account: CloudAccount,
    ) : CloudAuthState

    data class RefreshUnavailable(
        val account: CloudAccount,
    ) : CloudAuthState
}

/** The account whose saved session ends at sign-out, including one that cannot refresh. */
val CloudAuthState.accountForSignOut: CloudAccount?
    get() = when (this) {
        is CloudAuthState.SignedIn -> account
        is CloudAuthState.RefreshUnavailable -> account
        is CloudAuthState.ReauthenticationRequired -> account
        CloudAuthState.RestoringSession, CloudAuthState.SignedOut, is CloudAuthState.AwaitingEmailVerification -> null
    }

/**
 * The address the web account menu shows as signed in, or null when it offers "Sign in":
 * signed out, still restoring, waiting for the email check, or asked for the password again.
 * Offline with a valid account ([CloudAuthState.RefreshUnavailable]) is still signed in.
 */
val CloudAuthState.signedInEmail: String?
    get() = when (this) {
        is CloudAuthState.SignedIn -> account.email
        is CloudAuthState.RefreshUnavailable -> account.email
        else -> null
    }?.trim()?.takeIf { it.isNotEmpty() }

/** The avatar's letter for a signed-in [email]. */
fun accountInitial(email: String): String = email.trim().take(1).uppercase()
