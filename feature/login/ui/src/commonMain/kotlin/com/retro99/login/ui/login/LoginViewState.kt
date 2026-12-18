package com.retro99.login.ui.login

import com.retro99.base.server.ServerType

data class LoginViewState(
    val isLoading: Boolean = false,
    val isOAuthInProgress: Boolean = false,
    val isSignInEnabled: Boolean = false,
    val isOAuthSignInEnabled: Boolean = false,
    val serverConfigurationUnavailable: Boolean = false,
    val selectedServerType: ServerType = ServerType.Storyteller,
    /** False until the user picks a type or the address check finds it: no card is shown chosen. */
    val isServerTypeChosen: Boolean = false,
    val addressCheck: AddressCheck = AddressCheck.Idle,
    /** Set when a sign-in attempt itself could not reach the server. */
    val unreachableOnSignIn: String? = null,
    val urlError: LoginFieldError? = null,
    val loginError: String? = null,
    val credentialsRejected: Boolean = false,
    /** The sign-in worked but found this server already in Parrot as this entry. */
    val alreadyAddedServerId: String? = null,
    val focusRequest: LoginFocusRequest? = null,
    val usernameError: LoginFieldError? = null,
    val passwordError: LoginFieldError? = null,
    /** Typed in Advanced: sent to the typed address while checking it and signing in, saved with the new server. */
    val headers: List<com.retro99.server.api.ServerHeader> = emptyList(),
    val localAddress: String? = null,
) {
    /** Only after a successful address check that reported browser sign-in support. */
    val isOAuthVisible: Boolean
        get() = (addressCheck as? AddressCheck.Found)?.supportsBrowserSignIn == true
}

/** What the form shows for a server's single sign-on ("Sign in with browser"). */
enum class BrowserSignInRow { None, Button, AppsOnlyNote }

/**
 * Storyteller sends a single sign-on back only to the Parrot app (storyteller://), which a web
 * page cannot receive, so the web says so instead of offering a button that cannot finish.
 */
fun LoginViewState.browserSignInRow(onWeb: Boolean): BrowserSignInRow = when {
    !isOAuthVisible -> BrowserSignInRow.None
    onWeb -> BrowserSignInRow.AppsOnlyNote
    else -> BrowserSignInRow.Button
}

/**
 * Storyteller has no setting that lets web pages from other addresses use it, so a browser without
 * Parrot Connector cannot reach it: said up front, and still there after a failed sign-in.
 */
fun LoginViewState.showsStorytellerConnectorNote(needsConnector: Boolean): Boolean =
    needsConnector && selectedServerType == ServerType.Storyteller && addressCheck !is AddressCheck.Found &&
        // A fresh form defaults to Storyteller with nothing chosen: wait for a pick or an unreachable address.
        (isServerTypeChosen || addressCheck is AddressCheck.Unreachable || unreachableOnSignIn != null)

enum class LoginFieldError {
    InvalidUrl,
    Required,
}

/** What the server address check found. [host] is the address shown to the user. */
sealed interface AddressCheck {
    data object Idle : AddressCheck

    data object Checking : AddressCheck

    /** [switched] is true when the check changed the selected server type. */
    data class Found(
        val serverType: ServerType,
        val host: String,
        val switched: Boolean,
        val supportsBrowserSignIn: Boolean,
        val isInsecure: Boolean = false,
    ) : AddressCheck

    data class Unreachable(val host: String) : AddressCheck

    data object NotSupported : AddressCheck

    /** A failed check is only a warning; it never blocks signing in. */
    val isFailure: Boolean
        get() = this is Unreachable || this is NotSupported
}

enum class LoginField {
    Address,
    Username,
    Password,
}

/** One-shot request to move focus; a new [id] triggers again even for the same [field]. */
data class LoginFocusRequest(
    val field: LoginField,
    val id: Int,
)
